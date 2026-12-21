package pl.ecommanager.pricing.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.model.ObservationStatus;
import pl.ecommanager.catalog.persistence.OfferObservation;
import pl.ecommanager.catalog.persistence.OfferObservationRepository;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.catalog.service.SalesOfferNotFoundException;
import pl.ecommanager.catalog.service.SalesOfferParts;
import pl.ecommanager.fx.service.FxService;
import pl.ecommanager.pricing.model.PriceBasis;
import pl.ecommanager.pricing.model.Rounding;
import pl.ecommanager.pricing.persistence.PriceDefaults;
import pl.ecommanager.pricing.persistence.PriceDefaultsRepository;
import pl.ecommanager.pricing.persistence.PriceRule;
import pl.ecommanager.pricing.persistence.PriceRuleRepository;

/**
 * Ustawienia cen: globalne wartości domyślne i nadpisania dla powiązań, oraz wyliczenie ceny na podstawie
 * ostatniej ceny dostawcy. Nic nie jest wysyłane do kanału sprzedaży.
 */
@Service
public class PriceRuleService {
    /** overrides jest null, gdy powiązanie używa samych ustawień domyślnych. */
    public record Overview(PriceSettings overrides, PriceSettings defaults, PriceSettings effective,
            PriceCalculation calculation, String calculationError, BigDecimal currentPrice,
            Instant purchaseObservedAt, FxInfo fx) {
    }

    /** Przeliczenie ceny dostawcy z obcej waluty na złote: kurs NBP, jego data i cena oryginalna. */
    public record FxInfo(String currency, BigDecimal rate, LocalDate effectiveDate, BigDecimal originalPrice) {
    }

    /** Wyliczenie przykładowe dla ustawień globalnych; calculation jest null, gdy brakuje marży lub prowizji. */
    public record SamplePreview(PriceCalculation calculation, String calculationError) {
    }

    /** Wiersz listy cen powiązań. */
    public record Row(Long salesOfferId, String channel, String externalId, String title, Long supplierOfferId, String supplierTitle,
            String currency, BigDecimal currentPrice, BigDecimal purchasePrice, PriceCalculation calculation,
            boolean customized, String calculationError, FxInfo fx) {
    }

    private final PriceRuleRepository rules;
    private final PriceDefaultsRepository defaultsRepository;
    private final SalesOfferRepository salesOffers;
    private final OfferObservationRepository observations;
    private final PriceCalculator calculator;
    private final FxService fx;
    private final TransactionTemplate tx;
    private final SalesOfferParts parts;

    public PriceRuleService(PriceRuleRepository rules, PriceDefaultsRepository defaultsRepository,
            SalesOfferRepository salesOffers, OfferObservationRepository observations, PriceCalculator calculator,
            FxService fx, TransactionTemplate tx, SalesOfferParts parts) {
        this.parts = parts;
        this.fx = fx;
        this.rules = rules;
        this.defaultsRepository = defaultsRepository;
        this.salesOffers = salesOffers;
        this.observations = observations;
        this.calculator = calculator;
        this.tx = tx;
    }

    // ---- ustawienia domyślne ----

    public PriceSettings defaults() {
        return tx.execute(status -> toSettings(loadDefaults()));
    }

    public PriceSettings saveDefaults(PriceSettings input) {
        return tx.execute(status -> {
            validateValues(input);
            PriceDefaults d = loadDefaults();
            d.setAdditionalCosts(input.additionalCosts() == null ? BigDecimal.ZERO : input.additionalCosts());
            d.setMarginRate(input.marginRate());
            d.setCommissionRate(input.commissionRate());
            d.setFloorPrice(input.floorPrice());
            d.setRounding(input.rounding() == null ? Rounding.NONE : input.rounding());
            d.setPriceBasis(input.priceBasis() == null ? PriceBasis.GROSS : input.priceBasis());
            d.setUpdatedAt(Instant.now());
            return toSettings(defaultsRepository.save(d));
        });
    }

    /** Podgląd ustawień globalnych na przykładowej cenie zakupu, bez zapisu. */
    public SamplePreview previewDefaults(PriceSettings input, BigDecimal purchasePrice) {
        validateValues(input);
        if (input.marginRate() == null || input.commissionRate() == null) {
            return new SamplePreview(null, "Uzupełnij marżę i prowizję, aby zobaczyć wyliczenie.");
        }
        if (purchasePrice == null || purchasePrice.signum() <= 0) {
            return new SamplePreview(null, "Podaj dodatnią przykładową cenę zakupu.");
        }
        return new SamplePreview(calculator.calculate(new PriceCalculator.Input(purchasePrice,
                input.additionalCosts(), input.marginRate(), input.commissionRate(), input.floorPrice(),
                input.rounding(), input.priceBasis())), null);
    }

    // ---- powiązanie ----

    public Overview overview(Long salesOfferId) {
        return tx.execute(status -> {
            SalesOffer offer = offer(salesOfferId);
            PriceSettings overrides = rules.findBySalesOfferId(salesOfferId).map(this::toSettings).orElse(null);
            return compute(offer, toSettings(loadDefaults()), overrides);
        });
    }

    /** Podgląd wyliczenia dla podanych nadpisań, bez zapisu. */
    public Overview preview(Long salesOfferId, PriceSettings overrides) {
        return tx.execute(status -> {
            SalesOffer offer = offer(salesOfferId);
            validateValues(overrides);
            return compute(offer, toSettings(loadDefaults()), overrides);
        });
    }

    /** Zapisuje nadpisania; pusta reguła (bez żadnej wartości) oznacza powrót do ustawień domyślnych. */
    public Overview save(Long salesOfferId, PriceSettings overrides) {
        return tx.execute(status -> {
            SalesOffer offer = offer(salesOfferId);
            validateValues(overrides);
            PriceSettings defaults = toSettings(loadDefaults());
            validateValues(PriceSettings.merge(defaults, overrides));
            if (!overrides.hasAnyValue()) {
                rules.findBySalesOfferId(salesOfferId).ifPresent(rules::delete);
                return compute(offer, defaults, null);
            }
            PriceRule rule = rules.findBySalesOfferId(salesOfferId).orElseGet(() -> {
                PriceRule created = new PriceRule();
                created.setSalesOffer(offer);
                return created;
            });
            rule.setAdditionalCosts(overrides.additionalCosts());
            rule.setMarginRate(overrides.marginRate());
            rule.setCommissionRate(overrides.commissionRate());
            rule.setFloorPrice(overrides.floorPrice());
            rule.setRounding(overrides.rounding());
            rule.setPriceBasis(overrides.priceBasis());
            rule.setUpdatedAt(Instant.now());
            rules.save(rule);
            return compute(offer, defaults, overrides);
        });
    }

    /** Usuwa nadpisania: powiązanie wraca do ustawień domyślnych. */
    public Overview reset(Long salesOfferId) {
        return save(salesOfferId, new PriceSettings(null, null, null, null, null, null));
    }

    /** Lista wszystkich powiązań z wyliczoną ceną (dla widoku tabeli). */
    public List<Row> rows() {
        return tx.execute(status -> {
            PriceSettings defaults = toSettings(loadDefaults());
            return salesOffers.findAll().stream().sorted(Comparator.comparing(SalesOffer::getId)).map(offer -> {
                PriceSettings overrides = rules.findBySalesOfferId(offer.getId()).map(this::toSettings).orElse(null);
                Overview o = compute(offer, defaults, overrides);
                var supplier = offer.getSupplierOffer();
                BigDecimal purchase = o.calculation() != null ? o.calculation().purchasePrice() : null;
                return new Row(offer.getId(), offer.getChannel() == null ? null : offer.getChannel().name(), offer.getExternalId(), offer.getTitle(),
                        supplier == null ? null : supplier.getId(),
                        supplier != null ? supplier.getTitle() : bundleLabel(offer),
                        offer.getCurrency(), offer.getLastPrice(), purchase, o.calculation(),
                        overrides != null && overrides.hasAnyValue(), o.calculationError(), o.fx());
            }).toList();
        });
    }

    /** Opis składu zestawu do listy; zwykłe powiązanie nie ma opisu (null). */
    private String bundleLabel(SalesOffer offer) {
        List<SalesOfferParts.Part> sources = parts.of(offer);
        if (sources.size() < 2) {
            return null;
        }
        return "Zestaw: " + sources.stream().map(p -> (p.supplier().getTitle() == null
                ? "oferta #" + p.supplier().getId() : p.supplier().getTitle()) + " × " + p.quantity())
                .collect(java.util.stream.Collectors.joining(" + "));
    }

    // ---- wyliczenie ----

    private Overview compute(SalesOffer offer, PriceSettings defaults, PriceSettings overrides) {
        PriceSettings effective = PriceSettings.merge(defaults, overrides);
        BigDecimal current = offer.getLastPrice();
        if (effective.marginRate() == null || effective.commissionRate() == null) {
            return new Overview(overrides, defaults, effective, null,
                    "Ustaw marżę i prowizję: globalnie albo dla tego produktu.", current, null, null);
        }
        // Koszt zakupu to suma (cena składnika x ilość); zwykłe powiązanie ma jeden składnik o ilości 1.
        List<SalesOfferParts.Part> sources = parts.of(offer);
        BigDecimal purchasePrice = BigDecimal.ZERO;
        Instant observedAt = null;
        FxInfo conversion = null;
        for (SalesOfferParts.Part part : sources) {
            OfferObservation purchase = latestPrice(part.supplier());
            if (purchase == null) {
                return new Overview(overrides, defaults, effective, null, sources.size() == 1
                        ? "Brak aktualnej ceny dostawcy. Odśwież ofertę źródłową."
                        : "Brak aktualnej ceny składnika „" + part.supplier().getTitle()
                                + "”. Odśwież ofertę źródłową.", current, null, null);
            }
            if (observedAt == null || purchase.getObservedAt().isBefore(observedAt)) {
                observedAt = purchase.getObservedAt();
            }
            BigDecimal unit = purchase.getPrice();
            String from = purchase.getCurrency();
            if (from != null && !from.equals(offer.getCurrency())) {
                if (!"PLN".equals(offer.getCurrency())) {
                    return new Overview(overrides, defaults, effective, null, "Waluta dostawcy (" + from
                            + ") różni się od waluty oferty (" + offer.getCurrency()
                            + "). Przeliczamy tylko obce waluty na złote.", current, observedAt, null);
                }
                try {
                    FxService.Quote quote = fx.quote(from);
                    if (sources.size() == 1) {
                        conversion = new FxInfo(quote.currency(), quote.rate(), quote.effectiveDate(),
                                purchase.getPrice());
                    }
                    unit = purchase.getPrice().multiply(quote.rate()).setScale(2, RoundingMode.HALF_UP);
                } catch (IllegalStateException e) {
                    return new Overview(overrides, defaults, effective, null, e.getMessage(), current, observedAt,
                            null);
                }
            }
            purchasePrice = purchasePrice.add(unit.multiply(BigDecimal.valueOf(part.quantity())));
        }
        if (sources.isEmpty()) {
            return new Overview(overrides, defaults, effective, null,
                    "Brak aktualnej ceny dostawcy. Odśwież ofertę źródłową.", current, null, null);
        }
        try {
            PriceCalculation calculation = calculator.calculate(new PriceCalculator.Input(purchasePrice,
                    effective.additionalCosts(), effective.marginRate(), effective.commissionRate(),
                    effective.floorPrice(), effective.rounding(), effective.priceBasis(), offer.getBundleDiscountRate()));
            return new Overview(overrides, defaults, effective, calculation, null, current, observedAt, conversion);
        } catch (IllegalArgumentException e) {
            return new Overview(overrides, defaults, effective, null, e.getMessage(), current, observedAt,
                    conversion);
        }
    }

    /** Ostatnia obserwacja z ceną; nowsza obserwacja bez ceny (np. oferta usunięta) unieważnia wcześniejszą. */
    private OfferObservation latestPrice(SupplierOffer supplier) {
        return observations.findFirstBySupplierOfferIdOrderByObservedAtDesc(supplier.getId())
                .filter(o -> o.getStatus() == ObservationStatus.OK && o.getPrice() != null).orElse(null);
    }

    /** Sprawdza wartości, które są ustawione (puste są pomijane); marża + prowizja muszą dawać mniej niż 100%. */
    private void validateValues(PriceSettings s) {
        BigDecimal one = BigDecimal.ONE;
        BigDecimal margin = s.marginRate() == null ? BigDecimal.ZERO : s.marginRate();
        BigDecimal commission = s.commissionRate() == null ? BigDecimal.ZERO : s.commissionRate();
        // Symboliczna cena zakupu: waliduje stawki, koszty i cenę minimalną w jednym miejscu (kalkulator).
        calculator.calculate(new PriceCalculator.Input(one, s.additionalCosts(), margin, commission, s.floorPrice(),
                s.rounding(), s.priceBasis()));
    }

    private PriceDefaults loadDefaults() {
        return defaultsRepository.findById(PriceDefaults.ID).orElseGet(PriceDefaults::new);
    }

    private PriceSettings toSettings(PriceDefaults d) {
        return new PriceSettings(d.getAdditionalCosts(), d.getMarginRate(), d.getCommissionRate(), d.getFloorPrice(),
                d.getRounding(), d.getPriceBasis());
    }

    private PriceSettings toSettings(PriceRule r) {
        return new PriceSettings(r.getAdditionalCosts(), r.getMarginRate(), r.getCommissionRate(), r.getFloorPrice(),
                r.getRounding(), r.getPriceBasis());
    }

    private SalesOffer offer(Long id) {
        return salesOffers.findById(id).orElseThrow(() -> new SalesOfferNotFoundException(id));
    }
}
