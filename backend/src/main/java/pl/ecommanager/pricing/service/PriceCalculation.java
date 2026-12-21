package pl.ecommanager.pricing.service;

import java.math.BigDecimal;
import pl.ecommanager.pricing.model.PriceBasis;
import pl.ecommanager.pricing.model.Rounding;

/** Wynik wyliczenia ceny wraz z rozbiciem składników (wszystkie kwoty w tej samej walucie i podstawie). */
public record PriceCalculation(
        BigDecimal purchasePrice,
        BigDecimal additionalCosts,
        BigDecimal cost,
        BigDecimal commissionRate,
        BigDecimal marginRate,
        BigDecimal rawPrice,
        BigDecimal floorPrice,
        boolean floorApplied,
        Rounding rounding,
        PriceBasis priceBasis,
        BigDecimal price,
        BigDecimal commissionAmount,
        BigDecimal profit,
        BigDecimal effectiveMarginRate,
        BigDecimal discountRate,
        boolean discountLimited) {
}
