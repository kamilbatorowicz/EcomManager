package pl.ecommanager.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import pl.ecommanager.pricing.model.PriceBasis;
import pl.ecommanager.pricing.model.Rounding;
import pl.ecommanager.pricing.service.PriceCalculation;
import pl.ecommanager.pricing.service.PriceCalculator;
import pl.ecommanager.pricing.service.PriceCalculator.Input;

class PriceCalculatorTest {
    private final PriceCalculator calculator = new PriceCalculator();

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private PriceCalculation calc(String purchase, String extra, String margin, String commission, String floor,
            Rounding rounding) {
        return calculator.calculate(new Input(d(purchase), d(extra), d(margin), d(commission),
                floor == null ? null : d(floor), rounding, PriceBasis.GROSS));
    }

    @Test
    void usesFormulaWithCostsMarginAndCommission() {
        // K = 100 + 10 = 110; 110 / (1 - 0.10 - 0.20) = 157.142857... -> w górę do 157,15
        PriceCalculation r = calc("100.00", "10.00", "0.20", "0.10", null, Rounding.NONE);
        assertEquals(d("110.00"), r.cost());
        assertEquals(d("157.15"), r.price());
        assertFalse(r.floorApplied());
        // prowizja 10% z 157,15 = 15,72 (zaokr.), zysk = 157,15 - 15,72 - 110 = 31,43
        assertEquals(d("15.72"), r.commissionAmount());
        assertEquals(d("31.43"), r.profit());
        assertTrue(r.effectiveMarginRate().compareTo(d("0.20")) >= 0);
    }

    @Test
    void zeroAdditionalCostsAndZeroRatesGiveCostPrice() {
        assertEquals(d("50.00"), calc("50.00", "0", "0", "0", null, Rounding.NONE).price());
    }

    @Test
    void roundsUpSoMarginIsNeverBelowTarget() {
        // 100 / 0.7 = 142.857... -> 142,86, nigdy 142,85
        PriceCalculation r = calc("100", "0", "0.20", "0.10", null, Rounding.NONE);
        assertEquals(d("142.86"), r.price());
        assertTrue(r.effectiveMarginRate().compareTo(d("0.20")) >= 0);
    }

    @Test
    void appliesFloorPriceWhenCalculatedPriceIsLower() {
        PriceCalculation r = calc("10", "0", "0.10", "0.10", "50", Rounding.NONE);
        assertEquals(d("12.50"), r.rawPrice());
        assertEquals(d("50.00"), r.price());
        assertTrue(r.floorApplied());
    }

    @Test
    void floorDoesNotApplyWhenPriceIsAlreadyHigher() {
        PriceCalculation r = calc("100", "0", "0.10", "0.10", "50", Rounding.NONE);
        assertFalse(r.floorApplied());
        assertEquals(d("125.00"), r.price());
    }

    @Test
    void roundsToNinetyNineUpwardOnly() {
        assertEquals(d("142.99"), calc("100", "0", "0.20", "0.10", null, Rounding.X_99).price());
        assertEquals(d("129.99"), PriceCalculator.roundUpToNinetyNine(d("129.99")));
        assertEquals(d("129.99"), PriceCalculator.roundUpToNinetyNine(d("129.50")));
        assertEquals(d("130.99"), PriceCalculator.roundUpToNinetyNine(d("130.00")));
        assertEquals(d("0.99"), PriceCalculator.roundUpToNinetyNine(d("0.50")));
    }

    @Test
    void roundingKeepsFloorPriceRespected() {
        PriceCalculation r = calc("10", "0", "0.10", "0.10", "50", Rounding.X_99);
        assertEquals(d("50.99"), r.price());
        assertTrue(r.price().compareTo(d("50")) >= 0);
    }

    @Test
    void highCommissionStillWorksButRejectsFullOrMoreThanFull() {
        assertEquals(d("1000.00"), calc("100", "0", "0.05", "0.85", null, Rounding.NONE).price());
        assertThrows(IllegalArgumentException.class, () -> calc("100", "0", "0.10", "0.90", null, Rounding.NONE));
        assertThrows(IllegalArgumentException.class, () -> calc("100", "0", "0.50", "0.60", null, Rounding.NONE));
    }

    @Test
    void rejectsInvalidInput() {
        assertThrows(IllegalArgumentException.class, () -> calc("0", "0", "0.1", "0.1", null, Rounding.NONE));
        assertThrows(IllegalArgumentException.class, () -> calc("-5", "0", "0.1", "0.1", null, Rounding.NONE));
        assertThrows(IllegalArgumentException.class, () -> calc("10", "-1", "0.1", "0.1", null, Rounding.NONE));
        assertThrows(IllegalArgumentException.class, () -> calc("10", "0", "-0.1", "0.1", null, Rounding.NONE));
        assertThrows(IllegalArgumentException.class, () -> calc("10", "0", "0.1", "0.1", "-1", Rounding.NONE));
        assertThrows(IllegalArgumentException.class, () -> calc("2000000000", "0", "0.1", "0.1", null, Rounding.NONE));
        assertThrows(IllegalArgumentException.class,
                () -> calculator.calculate(new Input(null, d("0"), d("0.1"), d("0.1"), null, Rounding.NONE, null)));
    }

    private PriceCalculation withDiscount(String purchase, String margin, String commission, String discount,
            String floor, Rounding rounding) {
        return calculator.calculate(new Input(d(purchase), d("0"), d(margin), d(commission),
                floor == null ? null : d(floor), rounding, PriceBasis.GROSS, d(discount)));
    }

    @Test
    void discountLowersPriceAndKeepsProfitAboveBreakEven() {
        // K = 100; 100 / (1 - 0.10 - 0.20) = 142,86; rabat 5% -> 135,72 (w górę); próg bez straty: 100 / 0,9 = 111,12
        PriceCalculation r = withDiscount("100.00", "0.20", "0.10", "0.05", null, Rounding.NONE);
        assertEquals(d("142.86"), r.rawPrice());
        assertEquals(d("135.72"), r.price());
        assertEquals(d("0.05"), r.discountRate());
        assertFalse(r.discountLimited());
        assertTrue(r.profit().signum() > 0);
    }

    @Test
    void discountIsLimitedAtBreakEvenSoNoLossIsPossible() {
        // rabat 50% dałby 71,43, ale próg bez straty to 100 / 0,9 = 111,12 (prowizja 10%)
        PriceCalculation r = withDiscount("100.00", "0.20", "0.10", "0.50", null, Rounding.NONE);
        assertEquals(d("111.12"), r.price());
        assertTrue(r.discountLimited());
        assertTrue(r.profit().signum() >= 0);
    }

    @Test
    void zeroDiscountChangesNothing() {
        PriceCalculation plain = calc("100.00", "0.00", "0.20", "0.10", null, Rounding.NONE);
        PriceCalculation zero = withDiscount("100.00", "0.20", "0.10", "0", null, Rounding.NONE);
        assertEquals(plain.price(), zero.price());
        assertFalse(zero.discountLimited());
    }

    @Test
    void floorPriceStillWinsOverDiscount() {
        PriceCalculation r = withDiscount("100.00", "0.20", "0.10", "0.10", "140.00", Rounding.NONE);
        assertEquals(d("140.00"), r.price());
        assertTrue(r.floorApplied());
    }

    @Test
    void discountWorksWithRoundingTo99() {
        PriceCalculation r = withDiscount("100.00", "0.20", "0.10", "0.05", null, Rounding.X_99);
        assertEquals(d("135.99"), r.price());
    }

    @Test
    void rejectsDiscountOutsideZeroToBelowOne() {
        for (String bad : new String[] {"-0.01", "1", "1.5"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> withDiscount("100.00", "0.20", "0.10", bad, null, Rounding.NONE));
        }
    }
}
