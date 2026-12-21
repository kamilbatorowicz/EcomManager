package pl.ecommanager.fx.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.fx.client.FxException;
import pl.ecommanager.fx.client.NbpClient;
import pl.ecommanager.fx.persistence.FxRate;
import pl.ecommanager.fx.persistence.FxRateRepository;

/** Kursy walut NBP: odświeżanie do bazy i odczyt kursu do przeliczeń (bez wywołań sieciowych przy odczycie). */
@Service
public class FxService {
    private static final ZoneId POLAND = ZoneId.of("Europe/Warsaw");

    public record Quote(String currency, BigDecimal rate, LocalDate effectiveDate) {
    }

    public record RateView(String currency, BigDecimal rate, LocalDate effectiveDate, Instant fetchedAt,
            boolean stale) {
    }

    public record RefreshResult(List<RateView> rates, List<String> errors) {
    }

    private final NbpClient nbp;
    private final FxRateRepository rates;
    private final TransactionTemplate tx;
    private final List<String> currencies;
    private final int maxAgeDays;

    public FxService(NbpClient nbp, FxRateRepository rates, TransactionTemplate tx,
            @Value("${fx.currencies:EUR,USD,GBP,CZK}") List<String> currencies,
            @Value("${fx.max-age-days:4}") int maxAgeDays) {
        this.nbp = nbp;
        this.rates = rates;
        this.tx = tx;
        this.currencies = currencies.stream().map(c -> c.trim().toUpperCase(Locale.ROOT)).filter(c -> !c.isEmpty())
                .toList();
        this.maxAgeDays = maxAgeDays;
    }

    /** Pobiera kursy skonfigurowanych walut; błąd jednej waluty nie przerywa pozostałych. */
    public RefreshResult refresh() {
        List<RateView> stored = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (String currency : currencies) {
            try {
                NbpClient.Rate rate = nbp.latestMid(currency);
                stored.add(view(tx.execute(status -> upsert(rate))));
            } catch (FxException e) {
                errors.add(e.getMessage());
            }
        }
        return new RefreshResult(stored, errors);
    }

    /** Ostatni zapisany kurs każdej skonfigurowanej waluty. */
    public List<RateView> list() {
        return currencies.stream().map(c -> rates.findFirstByCurrencyOrderByEffectiveDateDesc(c))
                .flatMap(java.util.Optional::stream).map(this::view).toList();
    }

    /** Kurs do przeliczenia; IllegalStateException, gdy brakuje kursu albo jest starszy niż dopuszczalny wiek. */
    public Quote quote(String currency) {
        String code = currency.toUpperCase(Locale.ROOT);
        if (!currencies.contains(code)) {
            throw new IllegalStateException("Waluta " + code + " nie jest obsługiwana (obsługiwane: "
                    + String.join(", ", currencies) + ").");
        }
        FxRate latest = rates.findFirstByCurrencyOrderByEffectiveDateDesc(code).orElseThrow(
                () -> new IllegalStateException("Brak kursu " + code + " z NBP. Odśwież kursy."));
        if (isStale(latest)) {
            throw new IllegalStateException("Kurs " + code + " z NBP jest za stary (z dnia "
                    + latest.getEffectiveDate() + "). Odśwież kursy.");
        }
        return new Quote(code, latest.getRate(), latest.getEffectiveDate());
    }

    private FxRate upsert(NbpClient.Rate rate) {
        FxRate row = rates.findByCurrencyAndEffectiveDate(rate.code(), rate.effectiveDate()).orElseGet(() -> {
            FxRate created = new FxRate();
            created.setCurrency(rate.code());
            created.setEffectiveDate(rate.effectiveDate());
            return created;
        });
        row.setRate(rate.mid());
        row.setFetchedAt(Instant.now());
        return rates.save(row);
    }

    private boolean isStale(FxRate rate) {
        return rate.getEffectiveDate().isBefore(LocalDate.now(POLAND).minusDays(maxAgeDays));
    }

    private RateView view(FxRate r) {
        return new RateView(r.getCurrency(), r.getRate(), r.getEffectiveDate(), r.getFetchedAt(), isStale(r));
    }
}
