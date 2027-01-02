package pl.ecommanager.jobs.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import pl.ecommanager.catalog.model.SalesOfferStatus;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.catalog.service.BundleService;
import pl.ecommanager.catalog.service.RefreshOutcome;
import pl.ecommanager.catalog.service.StockPushService;
import pl.ecommanager.catalog.service.SupplierOfferService;
import pl.ecommanager.integrations.channel.SalesChannelException;
import pl.ecommanager.notifications.service.StockAlertService;
import pl.ecommanager.orders.service.OrderService;
import pl.ecommanager.jobs.model.ExecutionStatus;
import pl.ecommanager.jobs.model.JobType;
import pl.ecommanager.jobs.persistence.SyncExecution;
import pl.ecommanager.jobs.persistence.SyncExecutionRepository;
import pl.ecommanager.pricing.service.PricePushService;

/**
 * Pełny przebieg synchronizacji: odświeża wszystkie oferty źródłowe, a przy włączonej wysyłce przekazuje do kanału
 * sprzedaży ceny i stany tych powiązań, których dostawca się zmienił. Błąd jednej oferty nie przerywa przebiegu.
 */
@Service
public class SyncService {
    public record Result(boolean skipped, int refreshed, int changed, int unavailable, int errors, int pricesSent,
            int stocksSent, int pushSkipped, int bundlesEnded, int bundlesResumed, String message) {
        static Result skipped(String message) {
            return new Result(true, 0, 0, 0, 0, 0, 0, 0, 0, 0, message);
        }
    }

    private final SupplierOfferService supplierOffers;
    private final SalesOfferRepository salesOffers;
    private final PricePushService prices;
    private final StockPushService stock;
    private final BundleService bundles;
    private final OrderService orders;
    private final StockAlertService alerts;
    private final SyncExecutionRepository executions;
    private final SyncSettings settings;
    private final AtomicBoolean running = new AtomicBoolean();

    public SyncService(SupplierOfferService supplierOffers, SalesOfferRepository salesOffers, PricePushService prices,
            StockPushService stock, BundleService bundles, OrderService orders, StockAlertService alerts,
            SyncExecutionRepository executions, SyncSettings settings) {
        this.bundles = bundles;
        this.orders = orders;
        this.alerts = alerts;
        this.supplierOffers = supplierOffers;
        this.salesOffers = salesOffers;
        this.prices = prices;
        this.stock = stock;
        this.executions = executions;
        this.settings = settings;
    }

    public boolean isRunning() {
        return running.get();
    }

    /** push: null oznacza użycie ustawienia autoPush. */
    public Result run(Boolean push) {
        if (!running.compareAndSet(false, true)) {
            return Result.skipped("Synchronizacja już trwa.");
        }
        boolean doPush = push != null ? push : settings.autoPush();
        Instant started = Instant.now();
        SyncExecution exec = new SyncExecution();
        exec.setJobType(JobType.SYNC_RUN);
        exec.setStatus(ExecutionStatus.RUNNING);
        exec.setStartedAt(started);
        exec = executions.save(exec);
        try {
            Result result = execute(doPush);
            finish(exec, result.errors() > 0 ? ExecutionStatus.FAILED : ExecutionStatus.SUCCESS, result.message());
            return result;
        } catch (RuntimeException e) {
            finish(exec, ExecutionStatus.FAILED, "Przebieg przerwany: " + e.getMessage());
            throw e;
        } finally {
            settings.markRun(Instant.now());
            running.set(false);
        }
    }

    public List<SyncExecution> recent() {
        return executions.findByJobTypeOrderByIdDesc(JobType.SYNC_RUN, PageRequest.of(0, 20));
    }

    private Result execute(boolean doPush) {
        int refreshed = 0;
        int changed = 0;
        int unavailable = 0;
        int errors = 0;
        int pricesSent = 0;
        int stocksSent = 0;
        int pushSkipped = 0;
        int bundlesEnded = 0;
        int bundlesResumed = 0;
        int ordersImported = 0;
        int notificationsSent = 0;
        List<String> problems = new ArrayList<>();
        Set<Long> toPush = new LinkedHashSet<>();

        // Najpierw sprzedaże: rezerwacje wpływają na stan, który wysyłamy do ofert.
        try {
            var imported = orders.importOrders();
            ordersImported = imported.added();
            for (String problem : imported.problems()) {
                errors++;
                problems.add("zamówienia: " + problem);
            }
            // Rezerwacja zmienia stan także u dostawców, którzy sami się nie zmienili (nowe zamówienie, wygaśnięcie).
            toPush.addAll(orders.recentSupplierIds());
        } catch (RuntimeException e) {
            errors++;
            problems.add("zamówienia: " + e.getMessage());
        }

        List<SupplierOffer> all = supplierOffers.list();
        Set<Long> refreshFailed = new LinkedHashSet<>();
        for (SupplierOffer offer : all) {
            try {
                var refresh = supplierOffers.refresh(offer.getId());
                refreshed++;
                if (refresh.outcome() == RefreshOutcome.CHANGED) {
                    changed++;
                    toPush.add(offer.getId());
                } else if (refresh.outcome() == RefreshOutcome.UNAVAILABLE) {
                    unavailable++;
                    toPush.add(offer.getId());
                }
            } catch (RuntimeException e) {
                refreshFailed.add(offer.getId());
                errors++;
                problems.add("oferta źródłowa #" + offer.getId() + ": " + e.getMessage());
            }
        }

        if (doPush) {
            // Sprawdzamy wszystkie źródła, nie tylko zmienione: wysyłka jest idempotentna (porównuje z ostatnią
            // wartością, która dotarła na Allegro), więc nieudana wysyłka (429, 503, zerwane połączenie) jest
            // ponawiana w kolejnym przebiegu, nawet gdy dostawca nic nie zmienił.
            Set<Long> changedNow = new LinkedHashSet<>(toPush);
            for (SupplierOffer offer : all) {
                toPush.add(offer.getId());
            }
            // Źródło, którego nie udało się odczytać w tym przebiegu, zostawiamy w spokoju: nic nie wysyłamy.
            toPush.removeAll(refreshFailed);
            for (Long supplierId : toPush) {
                for (var sales : salesOffers.findBySupplierOfferId(supplierId)) {
                    // Ofertę zakończoną ręcznie zostawiamy w spokoju: wysyłka do zakończonej oferty kończy się błędem.
                    if (sales.getStatus() == SalesOfferStatus.CLOSED) {
                        continue;
                    }
                    try {
                        if (prices.pushPriceIfChanged(sales.getId()).isPresent()) {
                            pricesSent++;
                        }
                    } catch (IllegalStateException e) {
                        // wstrzymana (brak kursu, stare dane): liczymy tylko przy zmianie, nie w każdym przebiegu
                        pushSkipped += changedNow.contains(supplierId) ? 1 : 0;
                    } catch (SalesChannelException e) {
                        errors++;
                        problems.add("cena oferty #" + sales.getId() + ": " + e.getMessage());
                    }
                    try {
                        if (stock.pushQuantityIfChanged(sales.getId()).isPresent()) {
                            stocksSent++;
                        }
                    } catch (IllegalStateException e) {
                        pushSkipped += changedNow.contains(supplierId) ? 1 : 0;
                    } catch (SalesChannelException e) {
                        errors++;
                        problems.add("stan oferty #" + sales.getId() + ": " + e.getMessage());
                    }
                }
            }
        }

        if (doPush) {
            // Zestawy obsługujemy w każdym przebiegu, bo wznowienie wymaga kilku kolejnych sprawdzeń.
            for (Long bundleId : bundles.bundleIds()) {
                try {
                    var outcome = bundles.sync(bundleId);
                    bundlesEnded += outcome.ended() ? 1 : 0;
                    bundlesResumed += outcome.resumed() ? 1 : 0;
                    pricesSent += outcome.priceSent() ? 1 : 0;
                    stocksSent += outcome.stockSent() ? 1 : 0;
                    pushSkipped += outcome.held() ? 1 : 0;
                } catch (IllegalStateException e) {
                    pushSkipped++;
                } catch (SalesChannelException e) {
                    errors++;
                    problems.add("zestaw #" + bundleId + ": " + e.getMessage());
                }
            }
        }

        // Powiadomienia na końcu: stany i rezerwacje są już aktualne. Błąd poczty nie psuje synchronizacji.
        try {
            var alertResult = alerts.evaluate();
            if (alertResult.error() != null) {
                errors++;
                problems.add("powiadomienia: " + alertResult.error());
            } else if (alertResult.sent() > 0) {
                notificationsSent = alertResult.sent();
            }
        } catch (RuntimeException e) {
            errors++;
            problems.add("powiadomienia: " + e.getMessage());
        }

        StringBuilder message = new StringBuilder(ordersImported > 0 ? "Nowe zamówienia: " + ordersImported + "; " : "")
                .append("Odświeżono ").append(refreshed).append(" ofert (zmiany: ")
                .append(changed).append(", niedostępne: ").append(unavailable).append(", błędy: ").append(errors)
                .append(")");
        if (doPush) {
            message.append("; wysłano ceny: ").append(pricesSent).append(", stany: ").append(stocksSent);
            if (pushSkipped > 0) {
                message.append(", wstrzymane: ").append(pushSkipped);
            }
            if (bundlesEnded > 0 || bundlesResumed > 0) {
                message.append("; zestawy zakończone: ").append(bundlesEnded).append(", wznowione: ")
                        .append(bundlesResumed);
            }
        } else {
            message.append("; bez wysyłki na Allegro");
        }
        if (notificationsSent > 0) {
            message.append("; powiadomienia e-mail: ").append(notificationsSent);
        }
        if (!problems.isEmpty()) {
            message.append(". ").append(String.join("; ", problems));
        }
        return new Result(false, refreshed, changed, unavailable, errors, pricesSent, stocksSent, pushSkipped,
                bundlesEnded, bundlesResumed, message.length() > 500 ? message.substring(0, 500) : message.toString());
    }

    private void finish(SyncExecution exec, ExecutionStatus status, String message) {
        exec.setStatus(status);
        exec.setFinishedAt(Instant.now());
        exec.setMessage(message != null && message.length() > 500 ? message.substring(0, 500) : message);
        executions.save(exec);
    }
}
