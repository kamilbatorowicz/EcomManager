package pl.ecommanager.forecast.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.model.SalesOfferStatus;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.service.SalesOfferNotFoundException;
import pl.ecommanager.forecast.persistence.SalesDaily;
import pl.ecommanager.forecast.persistence.SalesDailyRepository;
import pl.ecommanager.integrations.channel.SaleLine;
import pl.ecommanager.integrations.channel.SalesChannel;

/** Historia sprzedaży: dane testowe z generatora oraz import zamówień z kanału sprzedaży. */
@Service
public class SalesHistoryService {
    public record GenerateResult(int offers, int rows, int skipped) {
    }

    public record ImportResult(int lines, int offers, int rows, int unknownOffers) {
    }

    private static final int MAX_IMPORT_DAYS = 90;

    private final SalesOfferRepository salesOffers;
    private final SalesDailyRepository daily;
    private final SalesChannel channel;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final boolean generatorEnabled;

    public SalesHistoryService(SalesOfferRepository salesOffers, SalesDailyRepository daily, SalesChannel channel,
            TransactionTemplate tx, Clock clock,
            @Value("${forecast.generator-enabled:true}") boolean generatorEnabled) {
        this.salesOffers = salesOffers;
        this.daily = daily;
        this.channel = channel;
        this.tx = tx;
        this.clock = clock;
        this.generatorEnabled = generatorEnabled;
    }

    public boolean generatorEnabled() {
        return generatorEnabled;
    }

    private LocalDate yesterday() {
        return LocalDate.now(clock).minusDays(1);
    }

    /**
     * Generuje dane testowe dla jednej oferty (albo wszystkich, gdy {@code salesOfferId} jest puste). Dni, które
     * mają już prawdziwy import, zostają nietknięte.
     */
    public GenerateResult generate(Long salesOfferId, int days, double baseUnitsPerDay, double trendPercent,
            long seed) {
        if (!generatorEnabled) {
            throw new IllegalStateException("Generator danych testowych jest wyłączony.");
        }
        List<SalesOffer> targets = salesOfferId == null
                ? salesOffers.findAll().stream().filter(o -> o.getStatus() != SalesOfferStatus.CLOSED).toList()
                : List.of(salesOffers.findById(salesOfferId)
                        .orElseThrow(() -> new SalesOfferNotFoundException(salesOfferId)));
        LocalDate last = yesterday();
        return tx.execute(status -> {
            int rows = 0;
            int skipped = 0;
            for (SalesOffer offer : targets) {
                int[] series = SalesDataGenerator.generate(last, days, baseUnitsPerDay, trendPercent,
                        seed + offer.getId());
                for (int i = 0; i < series.length; i++) {
                    LocalDate day = last.minusDays(series.length - 1L - i);
                    if (store(offer.getId(), day, series[i], SalesDaily.GENERATED)) {
                        rows++;
                    } else {
                        skipped++;
                    }
                }
            }
            return new GenerateResult(targets.size(), rows, skipped);
        });
    }

    /**
     * Importuje sprzedaż z zamówień z ostatnich {@code days} dni (do wczoraj włącznie). Dla każdej oferty własnej
     * dni bez zamówień zapisują się jako zero, bo import obejmuje cały zakres. Prawdziwe dane zastępują wygenerowane.
     */
    public ImportResult importSales(int days) {
        if (days < 1 || days > MAX_IMPORT_DAYS) {
            throw new IllegalArgumentException("Zakres importu musi mieścić się od 1 do " + MAX_IMPORT_DAYS + " dni.");
        }
        LocalDate last = yesterday();
        LocalDate from = last.minusDays(days - 1L);
        List<SaleLine> lines = channel.listSales(from);
        Map<String, Map<LocalDate, Integer>> byOffer = new HashMap<>();
        for (SaleLine line : lines) {
            if (line.day().isBefore(from) || line.day().isAfter(last)) {
                continue;
            }
            byOffer.computeIfAbsent(line.externalId(), k -> new HashMap<>()).merge(line.day(), line.quantity(),
                    Integer::sum);
        }
        return tx.execute(status -> {
            int rows = 0;
            int offers = 0;
            List<SalesOffer> own = salesOffers.findAll().stream()
                    .filter(o -> o.getChannel() == channel.platform()).toList();
            for (SalesOffer offer : own) {
                Map<LocalDate, Integer> sold = byOffer.getOrDefault(offer.getExternalId(), Map.of());
                for (LocalDate day = from; !day.isAfter(last); day = day.plusDays(1)) {
                    storeImported(offer.getId(), day, sold.getOrDefault(day, 0));
                    rows++;
                }
                offers++;
            }
            long known = own.stream().map(SalesOffer::getExternalId).filter(byOffer::containsKey).count();
            return new ImportResult(lines.size(), offers, rows, byOffer.size() - (int) known);
        });
    }

    /** Zapisuje wygenerowany dzień, o ile nie ma tam prawdziwego importu. Zwraca, czy zapisano. */
    private boolean store(Long offerId, LocalDate day, int units, String source) {
        SalesDaily row = daily.findBySalesOfferIdAndDay(offerId, day).orElse(null);
        if (row != null && SalesDaily.IMPORT.equals(row.getSource())) {
            return false;
        }
        if (row == null) {
            row = new SalesDaily();
            row.setSalesOfferId(offerId);
            row.setDay(day);
        }
        row.setUnits(units);
        row.setSource(source);
        daily.save(row);
        return true;
    }

    private void storeImported(Long offerId, LocalDate day, int units) {
        SalesDaily row = daily.findBySalesOfferIdAndDay(offerId, day).orElseGet(() -> {
            SalesDaily created = new SalesDaily();
            created.setSalesOfferId(offerId);
            created.setDay(day);
            return created;
        });
        row.setUnits(units);
        row.setSource(SalesDaily.IMPORT);
        daily.save(row);
    }
}
