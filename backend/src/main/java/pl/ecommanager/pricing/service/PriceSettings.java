package pl.ecommanager.pricing.service;

import java.math.BigDecimal;
import pl.ecommanager.pricing.model.PriceBasis;
import pl.ecommanager.pricing.model.Rounding;

/**
 * Ustawienia ceny: globalne albo nadpisanie dla produktu. W nadpisaniu pole puste oznacza "użyj wartości domyślnej".
 * Marża i prowizja są ułamkami (0,20 = 20%).
 */
public record PriceSettings(BigDecimal additionalCosts, BigDecimal marginRate, BigDecimal commissionRate,
        BigDecimal floorPrice, Rounding rounding, PriceBasis priceBasis) {

    /** Ustawienia obowiązujące: wartości nadpisania, a tam gdzie ich brak, wartości domyślne. */
    public static PriceSettings merge(PriceSettings defaults, PriceSettings overrides) {
        if (overrides == null) {
            return defaults;
        }
        return new PriceSettings(
                pick(overrides.additionalCosts(), defaults.additionalCosts()),
                pick(overrides.marginRate(), defaults.marginRate()),
                pick(overrides.commissionRate(), defaults.commissionRate()),
                pick(overrides.floorPrice(), defaults.floorPrice()),
                pick(overrides.rounding(), defaults.rounding()),
                pick(overrides.priceBasis(), defaults.priceBasis()));
    }

    /** Czy nadpisanie zmienia którąkolwiek wartość. */
    public boolean hasAnyValue() {
        return additionalCosts != null || marginRate != null || commissionRate != null || floorPrice != null
                || rounding != null || priceBasis != null;
    }

    private static <T> T pick(T override, T fallback) {
        return override != null ? override : fallback;
    }
}
