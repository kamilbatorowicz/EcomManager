package pl.ecommanager.forecast.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import pl.ecommanager.catalog.model.ObservationStatus;
import pl.ecommanager.catalog.model.SalesOfferStatus;
import pl.ecommanager.catalog.persistence.OfferObservation;
import pl.ecommanager.catalog.persistence.OfferObservationRepository;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.service.SalesOfferNotFoundException;
import pl.ecommanager.catalog.service.SalesOfferParts;
import pl.ecommanager.forecast.persistence.SalesDaily;
import pl.ecommanager.forecast.persistence.SalesDailyRepository;

/**
 * Prognoza sprzedaży i ryzyka braków dla ofert własnych: dzienna sprzedaż z WMA, zapas z ostatniego odczytu
 * dostawcy (dla zestawu: ile kompletów da się złożyć), dni do wyczerpania i poziom ryzyka.
 */
@Service
public class ForecastService {
    public enum Risk { OUT, HIGH, MEDIUM, LOW, UNKNOWN }

    public enum Status { OK, NO_HISTORY, NO_STOCK }

    public record Settings(int windowDays, int riskDays, int minReliableDays) {
    }

    public record Forecast(Long salesOfferId, String title, String externalId, boolean bundle, Status status,
            String message, int historyDays, LocalDate lastDay, Double dailyRate, Integer stock, boolean estimated,
            Double daysToStockout, Risk risk, boolean reliable, List<Integer> recent) {
    }

    public record BacktestResult(int historyDays, int windowDays, WmaForecaster.Backtest backtest,
            double improvementPercent) {
    }

    private static final int RECENT_DAYS = 30;
    private static final int BACKTEST_DAYS = 180;

    private final SalesOfferRepository salesOffers;
    private final SalesDailyRepository daily;
    private final SalesOfferParts parts;
    private final OfferObservationRepository observations;
    private final Clock clock;
    private final Settings settings;

    public ForecastService(SalesOfferRepository salesOffers, SalesDailyRepository daily, SalesOfferParts parts,
            OfferObservationRepository observations, Clock clock,
            @Value("${forecast.window-days:14}") int windowDays, @Value("${forecast.risk-days:7}") int riskDays,
            @Value("${forecast.min-reliable-days:7}") int minReliableDays) {
        this.salesOffers = salesOffers;
        this.daily = daily;
        this.parts = parts;
        this.observations = observations;
        this.clock = clock;
        if (windowDays < 1 || riskDays < 1 || minReliableDays < 1) {
            throw new IllegalArgumentException("Ustawienia prognozy muszą być dodatnie.");
        }
        this.settings = new Settings(windowDays, riskDays, minReliableDays);
    }

    public Settings settings() {
        return settings;
    }

    public List<Forecast> forecastAll() {
        return salesOffers.findAll().stream().filter(o -> o.getStatus() != SalesOfferStatus.CLOSED)
                .map(this::forecast).toList();
    }

    /** Seria dzienna od pierwszego do ostatniego zapisanego dnia; dni bez wpisu w środku liczą się jako zero. */
    private int[] series(Long salesOfferId, LocalDate[] range) {
        List<SalesDaily> rows = daily.findBySalesOfferIdAndDayGreaterThanEqualOrderByDayAsc(salesOfferId,
                LocalDate.now(clock).minusDays(BACKTEST_DAYS));
        if (rows.isEmpty()) {
            return new int[0];
        }
        LocalDate first = rows.get(0).getDay();
        LocalDate last = rows.get(rows.size() - 1).getDay();
        Map<LocalDate, Integer> byDay = rows.stream().collect(Collectors.toMap(SalesDaily::getDay,
                SalesDaily::getUnits, Integer::sum));
        int length = (int) (last.toEpochDay() - first.toEpochDay()) + 1;
        int[] result = new int[length];
        for (int i = 0; i < length; i++) {
            result[i] = byDay.getOrDefault(first.plusDays(i), 0);
        }
        range[0] = first;
        range[1] = last;
        return result;
    }

    public Forecast forecast(SalesOffer offer) {
        LocalDate[] range = new LocalDate[2];
        int[] series = series(offer.getId(), range);
        boolean bundle = parts.isBundle(offer.getId());
        StockInfo stock = stockOf(offer);
        List<Integer> recent = new ArrayList<>();
        for (int i = Math.max(0, series.length - RECENT_DAYS); i < series.length; i++) {
            recent.add(series[i]);
        }
        if (series.length == 0) {
            return new Forecast(offer.getId(), offer.getTitle(), offer.getExternalId(), bundle, Status.NO_HISTORY,
                    "Brak historii sprzedaży. Pobierz zamówienia z Allegro albo wygeneruj dane testowe.", 0, null,
                    null, stock.quantity(), stock.estimated(), null, Risk.UNKNOWN, false, recent);
        }
        double rate = WmaForecaster.wma(series, settings.windowDays()).orElse(0);
        boolean reliable = series.length >= settings.minReliableDays();
        if (stock.quantity() == null) {
            return new Forecast(offer.getId(), offer.getTitle(), offer.getExternalId(), bundle, Status.NO_STOCK,
                    stock.message(), series.length, range[1], round(rate), null, stock.estimated(), null,
                    Risk.UNKNOWN, reliable, recent);
        }
        OptionalDouble days = WmaForecaster.daysToStockout(stock.quantity(), rate);
        Risk risk = riskOf(stock.quantity(), rate, days);
        String message = rate == 0 && stock.quantity() > 0
                ? "Brak sprzedaży w ostatnich dniach, więc zapas się nie wyczerpie."
                : (reliable ? null : "Krótka historia (" + series.length + " dni), prognoza jest orientacyjna.");
        return new Forecast(offer.getId(), offer.getTitle(), offer.getExternalId(), bundle, Status.OK, message,
                series.length, range[1], round(rate), stock.quantity(), stock.estimated(),
                days.isPresent() ? round(days.getAsDouble()) : null, risk, reliable, recent);
    }

    private Risk riskOf(int stock, double rate, OptionalDouble days) {
        if (stock <= 0) {
            return Risk.OUT;
        }
        if (days.isEmpty()) {
            return Risk.LOW;
        }
        if (days.getAsDouble() <= settings.riskDays()) {
            return Risk.HIGH;
        }
        return days.getAsDouble() <= settings.riskDays() * 2.0 ? Risk.MEDIUM : Risk.LOW;
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    private record StockInfo(Integer quantity, boolean estimated, String message) {
    }

    /**
     * Zapas, z którego sprzedajemy: dla oferty powiązanej to stan u dostawcy (dla zestawu najmniejsza liczba
     * kompletów), więc wynik jest szacunkowy. Gdy dostawca nie podaje liczby sztuk, zapasu nie zgadujemy.
     */
    private StockInfo stockOf(SalesOffer offer) {
        List<SalesOfferParts.Part> sources = parts.of(offer);
        if (sources.isEmpty()) {
            return new StockInfo(offer.getLastQuantity(), false,
                    offer.getLastQuantity() == null ? "Brak informacji o stanie oferty." : null);
        }
        int result = Integer.MAX_VALUE;
        for (SalesOfferParts.Part part : sources) {
            OfferObservation last = observations
                    .findFirstBySupplierOfferIdOrderByObservedAtDesc(part.supplier().getId()).orElse(null);
            if (last == null) {
                return new StockInfo(null, true, "Brak odczytu oferty źródłowej. Odśwież ofertę źródłową.");
            }
            int available;
            if (last.getStatus() == ObservationStatus.NOT_FOUND || last.getStatus() == ObservationStatus.UNAVAILABLE
                    || Boolean.FALSE.equals(last.getAvailable())) {
                available = 0;
            } else if (last.getStatus() != ObservationStatus.OK) {
                return new StockInfo(null, true, "Ostatni odczyt oferty źródłowej zakończył się błędem.");
            } else if (last.getQuantity() == null) {
                return new StockInfo(null, true,
                        "Dostawca nie podaje liczby sztuk, więc nie da się policzyć dni do wyczerpania.");
            } else {
                available = Math.max(0, last.getQuantity());
            }
            result = Math.min(result, available / part.quantity());
        }
        return new StockInfo(result, true, null);
    }

    public BacktestResult backtest(Long salesOfferId) {
        salesOffers.findById(salesOfferId).orElseThrow(() -> new SalesOfferNotFoundException(salesOfferId));
        int[] series = series(salesOfferId, new LocalDate[2]);
        var backtest = WmaForecaster.backtest(series, settings.windowDays());
        return new BacktestResult(series.length, settings.windowDays(), backtest, backtest.improvementPercent());
    }
}
