package pl.ecommanager.forecast.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import pl.ecommanager.catalog.model.ObservationStatus;
import pl.ecommanager.catalog.model.SalesOfferStatus;
import pl.ecommanager.catalog.persistence.OfferObservation;
import pl.ecommanager.catalog.persistence.OfferObservationRepository;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.catalog.persistence.SupplierOfferRepository;
import pl.ecommanager.catalog.service.SalesOfferParts;
import pl.ecommanager.catalog.service.SupplierOfferNotFoundException;
import pl.ecommanager.forecast.persistence.SalesDaily;
import pl.ecommanager.forecast.persistence.SalesDailyRepository;
import pl.ecommanager.orders.service.OrderService;
import pl.ecommanager.settings.service.AppSettings;

/**
 * Prognoza zapasu u dostawcy (dropshipping: kupujemy u źródła, więc to jego zapas się kończy). Dla każdej oferty
 * źródłowej liczy dwa tempa zużycia: faktyczny spadek stanu z odczytów (wszyscy kupujący) oraz sprzedaż z powiązanych
 * ofert własnych (zestaw liczy się razy ilość składnika). O ryzyku decyduje szybsze z nich.
 */
@Service
public class ForecastService {
    public enum Risk { OUT, HIGH, MEDIUM, LOW, UNKNOWN }

    public enum Status { OK, NO_HISTORY, NO_STOCK }

    /** Które tempo zużycia decyduje o prognozie: nasza sprzedaż czy spadek stanu u dostawcy. */
    public enum Driver { SALES, SUPPLIER }

    public record Settings(int windowDays, int riskDays, int minReliableDays) {
    }

    /** Klucz ustawienia progu wysokiego ryzyka (dni), zmienianego z panelu. */
    public static final String RISK_DAYS_KEY = "forecast.risk-days";

    /** Oferta własna zasilana przez to źródło; {@code unitsPerDay} to jej sprzedaż w sztukach źródła. */
    public record LinkedOffer(Long salesOfferId, String title, String externalId, boolean bundle, int quantityPerSale,
            Double dailyRate, Double unitsPerDay) {
    }

    public record StockPoint(LocalDate day, int quantity) {
    }

    public record SourceForecast(Long supplierOfferId, String title, String externalId, Status status, String message,
            Integer stock, Integer reserved, Instant stockObservedAt, Double ownRate, Double supplierRate, Double supplierObservedDays,
            Driver driver, Double daysToStockout, Risk risk, boolean reliable, int salesHistoryDays,
            List<StockPoint> stockHistory, List<LinkedOffer> linked) {
    }

    public record BacktestResult(int historyDays, int windowDays, WmaForecaster.Backtest backtest,
            double improvementPercent) {
    }

    private static final int STOCK_HISTORY_DAYS = 30;
    private static final int BACKTEST_DAYS = 180;

    private record Link(SalesOffer offer, int quantity, boolean bundle) {
    }

    private final SupplierOfferRepository suppliers;
    private final SalesOfferRepository salesOffers;
    private final SalesDailyRepository daily;
    private final SalesOfferParts parts;
    private final OfferObservationRepository observations;
    private final Clock clock;
    private final OrderService orders;
    private final Settings settings;
    private final AppSettings appSettings;

    public ForecastService(SupplierOfferRepository suppliers, SalesOfferRepository salesOffers,
            SalesDailyRepository daily, SalesOfferParts parts, OfferObservationRepository observations, Clock clock,
            OrderService orders, AppSettings appSettings, @Value("${forecast.window-days:14}") int windowDays, @Value("${forecast.risk-days:7}") int riskDays,
            @Value("${forecast.min-reliable-days:7}") int minReliableDays) {
        this.suppliers = suppliers;
        this.salesOffers = salesOffers;
        this.daily = daily;
        this.parts = parts;
        this.observations = observations;
        this.clock = clock;
        this.orders = orders;
        this.appSettings = appSettings;
        if (windowDays < 1 || riskDays < 1 || minReliableDays < 1) {
            throw new IllegalArgumentException("Ustawienia prognozy muszą być dodatnie.");
        }
        this.settings = new Settings(windowDays, riskDays, minReliableDays);
    }

    /** Ustawienia prognozy; próg ryzyka z panelu ma pierwszeństwo przed wartością z konfiguracji. */
    public Settings settings() {
        return new Settings(settings.windowDays(), riskDays(), settings.minReliableDays());
    }

    private int riskDays() {
        int days = appSettings.getInt(RISK_DAYS_KEY).orElse(settings.riskDays());
        return days < 1 ? settings.riskDays() : days;
    }

    public List<SourceForecast> forecastAll() {
        Map<Long, List<Link>> links = linksBySupplier();
        Map<Long, Integer> reserved = orders.reservedBySupplier();
        return suppliers.findAll().stream()
                .map(s -> forecast(s, links.getOrDefault(s.getId(), List.of()), reserved.getOrDefault(s.getId(), 0)))
                .sorted(Comparator.comparingInt((SourceForecast f) -> f.risk().ordinal())
                        .thenComparing(f -> f.daysToStockout() == null ? Double.MAX_VALUE : f.daysToStockout()))
                .toList();
    }

    private Map<Long, List<Link>> linksBySupplier() {
        Map<Long, List<Link>> result = new HashMap<>();
        for (SalesOffer offer : salesOffers.findAll()) {
            if (offer.getStatus() == SalesOfferStatus.CLOSED) {
                continue;
            }
            boolean bundle = parts.isBundle(offer.getId());
            for (SalesOfferParts.Part part : parts.of(offer)) {
                result.computeIfAbsent(part.supplier().getId(), k -> new ArrayList<>())
                        .add(new Link(offer, part.quantity(), bundle));
            }
        }
        return result;
    }

    /** Dzienna sprzedaż w sztukach źródła od pierwszego do ostatniego zapisanego dnia; luki w środku to zera. */
    private int[] series(List<Link> links) {
        LocalDate from = LocalDate.now(clock).minusDays(BACKTEST_DAYS);
        TreeMap<LocalDate, Integer> byDay = new TreeMap<>();
        for (Link link : links) {
            for (SalesDaily row : daily.findBySalesOfferIdAndDayGreaterThanEqualOrderByDayAsc(link.offer().getId(),
                    from)) {
                byDay.merge(row.getDay(), row.getUnits() * link.quantity(), Integer::sum);
            }
        }
        if (byDay.isEmpty()) {
            return new int[0];
        }
        LocalDate first = byDay.firstKey();
        LocalDate last = byDay.lastKey();
        int[] result = new int[(int) (last.toEpochDay() - first.toEpochDay()) + 1];
        for (int i = 0; i < result.length; i++) {
            result[i] = byDay.getOrDefault(first.plusDays(i), 0);
        }
        return result;
    }

    private LinkedOffer linkedOffer(Link link) {
        int[] own = series(List.of(new Link(link.offer(), 1, link.bundle())));
        Double rate = own.length == 0 ? null : round(WmaForecaster.wma(own, settings.windowDays()).orElse(0));
        return new LinkedOffer(link.offer().getId(), link.offer().getTitle(), link.offer().getExternalId(),
                link.bundle(), link.quantity(), rate, rate == null ? null : round(rate * link.quantity()));
    }

    private SourceForecast forecast(SupplierOffer supplier, List<Link> links, int reserved) {
        List<LinkedOffer> linked = links.stream().map(this::linkedOffer).toList();
        int[] series = series(links);
        StockInfo stock = stockOf(supplier);

        Instant historyFrom = LocalDate.now(clock).minusDays(STOCK_HISTORY_DAYS).atStartOfDay(clock.getZone())
                .toInstant();
        List<OfferObservation> recent = observations
                .findBySupplierOfferIdAndObservedAtGreaterThanEqualOrderByObservedAtAscIdAsc(supplier.getId(),
                        historyFrom);
        List<StockPoint> history = stockHistory(recent);
        Instant windowFrom = LocalDate.now(clock).minusDays(settings.windowDays()).atStartOfDay(clock.getZone())
                .toInstant();
        var depletion = SupplierDepletion.rate(recent.stream()
                .filter(o -> !o.getObservedAt().isBefore(windowFrom) && o.getStatus() == ObservationStatus.OK
                        && o.getQuantity() != null)
                .map(o -> new SupplierDepletion.Reading(o.getObservedAt(), o.getQuantity())).toList()).orElse(null);

        double ownRate = series.length == 0 ? 0 : WmaForecaster.wma(series, settings.windowDays()).orElse(0);
        double supplierPerDay = depletion == null ? 0 : depletion.perDay();
        Double ownRounded = series.length == 0 ? null : round(ownRate);
        Double supplierRounded = depletion == null ? null : round(supplierPerDay);
        Double observedDays = depletion == null ? null : round(depletion.observedDays());
        boolean noData = series.length == 0 && supplierPerDay == 0;

        if (stock.quantity() == null) {
            return new SourceForecast(supplier.getId(), supplier.getTitle(), supplier.getExternalId(), Status.NO_STOCK,
                    stock.message(), null, null, stock.observedAt(), ownRounded, supplierRounded, observedDays, null, null,
                    Risk.UNKNOWN, false, series.length, history, linked);
        }
        // Sprzedane, a jeszcze niekupione sztuki nie są już do sprzedania, więc liczymy od zapasu pomniejszonego o nie.
        int available = Math.max(0, stock.quantity() - reserved);
        if (available <= 0) {
            String why = stock.quantity() > 0
                    ? "Cały zapas jest zarezerwowany przez sprzedaże, których nie kupiłeś jeszcze u źródła."
                    : "Dostawca nie ma towaru.";
            return result(supplier, stock, reserved, Status.OK, why, ownRounded, supplierRounded,
                    observedDays, null, 0.0, Risk.OUT, true, series.length, history, linked);
        }
        if (noData) {
            return result(supplier, stock, reserved, Status.NO_HISTORY,
                    "Za mało danych. Potrzebne są co najmniej dwa odczyty stanu dostawcy albo historia sprzedaży.",
                    ownRounded, supplierRounded, observedDays, null, null, Risk.UNKNOWN, false, series.length,
                    history, linked);
        }
        Driver driver = supplierPerDay > ownRate ? Driver.SUPPLIER : Driver.SALES;
        double rate = Math.max(ownRate, supplierPerDay);
        boolean reliable = (depletion != null && depletion.observedDays() >= settings.minReliableDays())
                || series.length >= settings.minReliableDays();
        OptionalDouble days = WmaForecaster.daysToStockout(available, rate);
        Risk risk = riskOf(days);

        String message;
        if (rate == 0) {
            message = "Brak sprzedaży i spadku stanu w ostatnich dniach, więc zapas się nie wyczerpie.";
        } else if (driver == Driver.SUPPLIER) {
            message = reliable
                    ? "Zapas u dostawcy spada szybciej, niż wynika z Twojej sprzedaży."
                    : "Tempo z odczytów dostawcy, krótka obserwacja (" + Math.round(depletion.observedDays())
                            + " d), prognoza jest orientacyjna.";
        } else {
            message = reliable ? null : "Krótka historia (" + series.length + " dni), prognoza jest orientacyjna.";
        }
        return result(supplier, stock, reserved, Status.OK, message, ownRounded, supplierRounded, observedDays,
                rate > 0 ? driver : null, days.isPresent() ? round(days.getAsDouble()) : null, risk, reliable,
                series.length, history, linked);
    }

    private SourceForecast result(SupplierOffer supplier, StockInfo stock, int reserved, Status status,
            String message,
            Double ownRate, Double supplierRate, Double observedDays, Driver driver, Double days, Risk risk,
            boolean reliable, int historyDays, List<StockPoint> history, List<LinkedOffer> linked) {
        return new SourceForecast(supplier.getId(), supplier.getTitle(), supplier.getExternalId(), status, message,
                stock.quantity(), reserved, stock.observedAt(), ownRate, supplierRate, observedDays, driver, days,
                risk, reliable, historyDays, history, linked);
    }

    /** Ostatni odczyt z każdego dnia (w strefie prognoz), tylko odczyty z liczbą sztuk. */
    private List<StockPoint> stockHistory(List<OfferObservation> readings) {
        Map<LocalDate, Integer> byDay = new TreeMap<>();
        for (OfferObservation o : readings) {
            if (o.getStatus() == ObservationStatus.OK && o.getQuantity() != null) {
                byDay.put(o.getObservedAt().atZone(clock.getZone()).toLocalDate(), o.getQuantity());
            }
        }
        return byDay.entrySet().stream().map(e -> new StockPoint(e.getKey(), e.getValue())).toList();
    }

    private Risk riskOf(OptionalDouble days) {
        if (days.isEmpty()) {
            return Risk.LOW;
        }
        int riskDays = riskDays();
        if (days.getAsDouble() <= riskDays) {
            return Risk.HIGH;
        }
        return days.getAsDouble() <= riskDays * 2.0 ? Risk.MEDIUM : Risk.LOW;
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    private record StockInfo(Integer quantity, Instant observedAt, String message) {
    }

    /** Zapas z ostatniego odczytu oferty źródłowej. Gdy dostawca nie podaje liczby sztuk, zapasu nie zgadujemy. */
    private StockInfo stockOf(SupplierOffer supplier) {
        OfferObservation last = observations.findFirstBySupplierOfferIdOrderByObservedAtDesc(supplier.getId())
                .orElse(null);
        if (last == null) {
            return new StockInfo(null, null, "Brak odczytu oferty źródłowej. Odśwież ofertę źródłową.");
        }
        Instant at = last.getObservedAt();
        if (last.getStatus() == ObservationStatus.NOT_FOUND || last.getStatus() == ObservationStatus.UNAVAILABLE
                || Boolean.FALSE.equals(last.getAvailable())) {
            return new StockInfo(0, at, null);
        }
        if (last.getStatus() != ObservationStatus.OK) {
            return new StockInfo(null, at, "Ostatni odczyt oferty źródłowej zakończył się błędem.");
        }
        if (last.getQuantity() == null) {
            return new StockInfo(null, at,
                    "Dostawca nie podaje liczby sztuk, więc nie da się policzyć dni do wyczerpania.");
        }
        return new StockInfo(Math.max(0, last.getQuantity()), at, null);
    }

    /** Trafność WMA dla sprzedaży zasilającej to źródło (suma powiązanych ofert, w sztukach źródła). */
    public BacktestResult backtest(Long supplierOfferId) {
        suppliers.findById(supplierOfferId).orElseThrow(() -> new SupplierOfferNotFoundException(supplierOfferId));
        int[] series = series(linksBySupplier().getOrDefault(supplierOfferId, List.of()));
        var backtest = WmaForecaster.backtest(series, settings.windowDays());
        return new BacktestResult(series.length, settings.windowDays(), backtest, backtest.improvementPercent());
    }
}
