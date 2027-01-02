package pl.ecommanager.pricing.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Service;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.service.SalesOfferNotFoundException;
import pl.ecommanager.integrations.channel.SalesChannels;
import pl.ecommanager.pricing.service.PriceRuleService.Overview;

/**
 * Pobiera prowizję z kanału sprzedaży i zapisuje ją jako stawkę w regule ceny powiązania.
 * Kanał podaje kwotę prowizji dla konkretnej ceny, a kalkulator potrzebuje stawki, od której zależy cena. Dlatego
 * stawkę wyznaczamy iteracyjnie: cena z bieżącej stawki -> kwota prowizji -> nowa stawka -> nowa cena, aż stawka
 * przestanie się zmieniać. Stawka jest zaokrąglana w górę, żeby nie zaniżyć prowizji.
 */
@Service
public class CommissionService {
    private static final int MAX_ITERATIONS = 4;
    private static final BigDecimal TOLERANCE = new BigDecimal("0.0005");
    private static final BigDecimal START_RATE = new BigDecimal("0.10");

    public record Result(Overview overview, BigDecimal feeAmount, BigDecimal commissionRate) {
    }

    private final PriceRuleService rules;
    private final SalesOfferRepository salesOffers;
    private final SalesChannels channels;

    public CommissionService(PriceRuleService rules, SalesOfferRepository salesOffers, SalesChannels channels) {
        this.rules = rules;
        this.salesOffers = salesOffers;
        this.channels = channels;
    }

    public Result fetchAndStore(Long salesOfferId) {
        SalesOffer offer = salesOffers.findById(salesOfferId)
                .orElseThrow(() -> new SalesOfferNotFoundException(salesOfferId));
        Overview start = rules.overview(salesOfferId);
        PriceSettings overrides = start.overrides();
        if (start.effective().marginRate() == null) {
            throw new IllegalStateException("Ustaw marżę (globalnie albo dla tego produktu), aby pobrać prowizję.");
        }
        BigDecimal rate = start.effective().commissionRate() != null ? start.effective().commissionRate() : START_RATE;
        BigDecimal fee = null;
        for (int i = 0; i < MAX_ITERATIONS; i++) {
            Overview current = rules.preview(salesOfferId, withCommission(overrides, rate));
            if (current.calculation() == null) {
                throw new IllegalStateException(current.calculationError());
            }
            BigDecimal price = current.calculation().price();
            fee = channels.get(offer.getChannel()).commissionFor(offer.getExternalId(), price, offer.getCurrency());
            BigDecimal next = fee.divide(price, 4, RoundingMode.CEILING);
            boolean stable = next.subtract(rate).abs().compareTo(TOLERANCE) <= 0;
            rate = next;
            if (stable) {
                break;
            }
        }
        return new Result(rules.save(salesOfferId, withCommission(overrides, rate)), fee, rate);
    }

    private static PriceSettings withCommission(PriceSettings overrides, BigDecimal rate) {
        if (overrides == null) {
            return new PriceSettings(null, null, rate, null, null, null);
        }
        return new PriceSettings(overrides.additionalCosts(), overrides.marginRate(), rate, overrides.floorPrice(),
                overrides.rounding(), overrides.priceBasis());
    }
}
