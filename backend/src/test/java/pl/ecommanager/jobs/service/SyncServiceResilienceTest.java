package pl.ecommanager.jobs.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.catalog.service.BundleService;
import pl.ecommanager.catalog.service.RefreshOutcome;
import pl.ecommanager.catalog.service.StockPushService;
import pl.ecommanager.catalog.service.SupplierOfferService;
import pl.ecommanager.jobs.model.ExecutionStatus;
import pl.ecommanager.jobs.persistence.SyncExecution;
import pl.ecommanager.jobs.persistence.SyncExecutionRepository;
import pl.ecommanager.notifications.service.StockAlertService;
import pl.ecommanager.orders.service.OrderService;
import pl.ecommanager.pricing.service.PricePushService;

/** Odporność przebiegu synchronizacji: blokada równoległych uruchomień i błędy pojedynczych ofert. */
class SyncServiceResilienceTest {
    private final SupplierOfferService supplierOffers = mock(SupplierOfferService.class);
    private final SalesOfferRepository salesOffers = mock(SalesOfferRepository.class);
    private final PricePushService prices = mock(PricePushService.class);
    private final StockPushService stock = mock(StockPushService.class);
    private final BundleService bundles = mock(BundleService.class);
    private final OrderService orders = mock(OrderService.class);
    private final StockAlertService alerts = mock(StockAlertService.class);
    private final SyncExecutionRepository executions = mock(SyncExecutionRepository.class);
    private final SyncSettings settings = new SyncSettings(false, true, 30);
    private final SyncService service = new SyncService(supplierOffers, salesOffers, prices, stock, bundles,
            orders, alerts, executions, settings);
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        pool = Executors.newSingleThreadExecutor();
        when(executions.save(any(SyncExecution.class))).thenAnswer(call -> call.getArgument(0));
        when(bundles.bundleIds()).thenReturn(List.of());
        when(alerts.evaluate()).thenReturn(new StockAlertService.Result(false, null, 0, 0, null));
        when(orders.importOrders()).thenReturn(new OrderService.ImportResult(0, 0, 0, 0, java.util.List.of()));
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    private static SupplierOffer offer(long id) {
        SupplierOffer offer = new SupplierOffer();
        offer.setId(id);
        return offer;
    }

    private SupplierOfferService.Refresh refreshed(long id, RefreshOutcome outcome) {
        return new SupplierOfferService.Refresh(offer(id), outcome, null);
    }

    @Test
    void secondRunIsSkippedWhileFirstIsStillRunning() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(supplierOffers.list()).thenReturn(List.of(offer(1)));
        when(supplierOffers.refresh(1L)).thenAnswer(call -> {
            started.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return refreshed(1, RefreshOutcome.UNCHANGED);
        });

        Future<SyncService.Result> first = pool.submit(() -> service.run(false));
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(service.isRunning()).isTrue();
        SyncService.Result second = service.run(false);
        assertThat(second.skipped()).isTrue();
        assertThat(second.message()).contains("już trwa");

        release.countDown();
        SyncService.Result firstResult = first.get(5, TimeUnit.SECONDS);
        assertThat(firstResult.skipped()).isFalse();
        assertThat(firstResult.refreshed()).isEqualTo(1);
        assertThat(service.isRunning()).isFalse();
        // pominięty przebieg nie zostawia własnego wpisu w historii
        verify(executions, org.mockito.Mockito.times(2)).save(any(SyncExecution.class));
    }

    @Test
    void lockIsReleasedAfterRunFails() {
        when(supplierOffers.list()).thenThrow(new IllegalStateException("baza niedostępna"));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> service.run(false));
        assertThat(service.isRunning()).isFalse();

        org.mockito.Mockito.doReturn(List.of()).when(supplierOffers).list();
        assertThat(service.run(false).skipped()).isFalse();
    }

    @Test
    void orderImportFailureIsReportedButSuppliersAreStillRefreshed() {
        when(orders.importOrders()).thenThrow(new IllegalStateException("brak zakresu orders:read"));
        when(supplierOffers.list()).thenReturn(List.of(offer(1)));
        when(supplierOffers.refresh(1L)).thenReturn(refreshed(1, RefreshOutcome.UNCHANGED));

        SyncService.Result result = service.run(false);

        assertThat(result.refreshed()).isEqualTo(1);
        assertThat(result.errors()).isEqualTo(1);
        assertThat(result.message()).contains("zamówienia: brak zakresu orders:read");
    }

    @Test
    void suppliersWithRecentOrdersAreRecalculatedEvenWhenTheirOfferDidNotChange() {
        when(orders.recentSupplierIds()).thenReturn(java.util.Set.of(1L));
        when(supplierOffers.list()).thenReturn(List.of(offer(1)));
        when(supplierOffers.refresh(1L)).thenReturn(refreshed(1, RefreshOutcome.UNCHANGED));
        var sales = new pl.ecommanager.catalog.persistence.SalesOffer();
        sales.setId(10L);
        sales.setStatus(pl.ecommanager.catalog.model.SalesOfferStatus.ACTIVE);
        when(salesOffers.findBySupplierOfferId(1L)).thenReturn(List.of(sales));

        service.run(true);

        verify(stock).pushQuantityIfChanged(10L);
    }

    @Test
    void failureOfOneOfferDoesNotStopTheRun() {
        when(supplierOffers.list()).thenReturn(List.of(offer(1), offer(2), offer(3)));
        when(supplierOffers.refresh(1L)).thenReturn(refreshed(1, RefreshOutcome.UNCHANGED));
        when(supplierOffers.refresh(2L)).thenThrow(new IllegalStateException("źródło zwróciło błąd"));
        when(supplierOffers.refresh(3L)).thenReturn(refreshed(3, RefreshOutcome.UNCHANGED));

        SyncService.Result result = service.run(false);

        assertThat(result.refreshed()).isEqualTo(2);
        assertThat(result.errors()).isEqualTo(1);
        assertThat(result.message()).contains("oferta źródłowa #2").contains("źródło zwróciło błąd");
        verify(supplierOffers).refresh(3L);

        ArgumentCaptor<SyncExecution> saved = ArgumentCaptor.forClass(SyncExecution.class);
        verify(executions, org.mockito.Mockito.atLeast(2)).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(ExecutionStatus.FAILED);
    }

    @Test
    void unreachableSourceChangesNothingOnAllegro() {
        when(supplierOffers.list()).thenReturn(List.of(offer(1)));
        when(supplierOffers.refresh(1L)).thenThrow(new IllegalStateException("429 Too Many Requests"));

        SyncService.Result result = service.run(true);

        assertThat(result.errors()).isEqualTo(1);
        assertThat(result.pricesSent()).isZero();
        assertThat(result.stocksSent()).isZero();
        verifyNoInteractions(prices);
        verify(stock, never()).pushQuantityIfChanged(any());
        verify(salesOffers, never()).findBySupplierOfferId(any());
    }
    @Test
    void notificationFailureIsReportedButDoesNotBreakTheRun() {
        when(supplierOffers.list()).thenReturn(List.of());
        when(alerts.evaluate()).thenReturn(new StockAlertService.Result(true, null, 1, 0, "Authentication failed"));

        SyncService.Result result = service.run(true);

        assertThat(result.errors()).isEqualTo(1);
        assertThat(result.message()).contains("powiadomienia: Authentication failed");
    }

    @Test
    void unexpectedNotificationErrorIsReportedButDoesNotBreakTheRun() {
        when(supplierOffers.list()).thenReturn(List.of());
        when(alerts.evaluate()).thenThrow(new IllegalStateException("baza niedostępna"));

        SyncService.Result result = service.run(true);

        assertThat(result.errors()).isEqualTo(1);
        assertThat(result.message()).contains("powiadomienia: baza niedostępna");
    }
}
