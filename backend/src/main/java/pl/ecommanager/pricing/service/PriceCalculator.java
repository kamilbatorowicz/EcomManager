package pl.ecommanager.pricing.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Component;
import pl.ecommanager.pricing.model.PriceBasis;
import pl.ecommanager.pricing.model.Rounding;

/**
 * Liczy cenę sprzedaży: K / (1 - prowizja - marża), gdzie K = cena zakupu + koszty dodatkowe.
 * Marża i prowizja są liczone od ceny sprzedaży. Wszystkie kwoty muszą być w tej samej walucie i podstawie
 * (netto albo brutto); kalkulator nie przelicza VAT ani walut. Zaokrąglenia zawsze w górę, żeby nie zejść
 * poniżej zadanej marży.
 */
@Component
public class PriceCalculator {
    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final BigDecimal CENT = new BigDecimal("0.01");
    private static final BigDecimal NINETY_NINE = new BigDecimal("0.99");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000");

    public record Input(BigDecimal purchasePrice, BigDecimal additionalCosts, BigDecimal marginRate,
            BigDecimal commissionRate, BigDecimal floorPrice, Rounding rounding, PriceBasis priceBasis,
            BigDecimal discountRate) {
        public Input(BigDecimal purchasePrice, BigDecimal additionalCosts, BigDecimal marginRate,
                BigDecimal commissionRate, BigDecimal floorPrice, Rounding rounding, PriceBasis priceBasis) {
            this(purchasePrice, additionalCosts, marginRate, commissionRate, floorPrice, rounding, priceBasis, null);
        }
    }

    public PriceCalculation calculate(Input in) {
        BigDecimal purchase = required(in.purchasePrice(), "Cena zakupu");
        BigDecimal additional = in.additionalCosts() == null ? BigDecimal.ZERO : in.additionalCosts();
        BigDecimal margin = required(in.marginRate(), "Marża");
        BigDecimal commission = required(in.commissionRate(), "Prowizja");
        Rounding rounding = in.rounding() == null ? Rounding.NONE : in.rounding();
        PriceBasis basis = in.priceBasis() == null ? PriceBasis.GROSS : in.priceBasis();
        BigDecimal floor = in.floorPrice();
        BigDecimal discount = in.discountRate() == null ? BigDecimal.ZERO : in.discountRate();
        if (discount.signum() < 0 || discount.compareTo(ONE) >= 0) {
            throw new IllegalArgumentException("Rabat musi mieścić się od 0% do mniej niż 100%.");
        }

        if (purchase.signum() <= 0) {
            throw new IllegalArgumentException("Cena zakupu musi być dodatnia.");
        }
        if (additional.signum() < 0) {
            throw new IllegalArgumentException("Koszty dodatkowe nie mogą być ujemne.");
        }
        if (margin.signum() < 0 || commission.signum() < 0) {
            throw new IllegalArgumentException("Marża i prowizja nie mogą być ujemne.");
        }
        if (margin.add(commission).compareTo(ONE) >= 0) {
            throw new IllegalArgumentException("Suma marży i prowizji musi być mniejsza niż 100%.");
        }
        if (floor != null && floor.signum() < 0) {
            throw new IllegalArgumentException("Cena minimalna nie może być ujemna.");
        }
        if (purchase.compareTo(MAX_AMOUNT) > 0 || additional.compareTo(MAX_AMOUNT) > 0
                || (floor != null && floor.compareTo(MAX_AMOUNT) > 0)) {
            throw new IllegalArgumentException("Kwota jest zbyt duża.");
        }

        BigDecimal cost = purchase.add(additional);
        BigDecimal divisor = ONE.subtract(commission).subtract(margin);
        BigDecimal raw = cost.divide(divisor, 2, RoundingMode.CEILING);

        BigDecimal price = raw;
        boolean discountLimited = false;
        if (discount.signum() > 0) {
            // Rabat obniża cenę, ale nigdy poniżej progu opłacalności: cena, po której po prowizji nie ma straty.
            BigDecimal discounted = raw.multiply(ONE.subtract(discount)).setScale(2, RoundingMode.CEILING);
            BigDecimal breakEven = cost.divide(ONE.subtract(commission), 2, RoundingMode.CEILING);
            discountLimited = discounted.compareTo(breakEven) < 0;
            price = discountLimited ? breakEven : discounted;
        }
        boolean floorApplied = false;
        if (floor != null && price.compareTo(floor) < 0) {
            price = floor.setScale(2, RoundingMode.CEILING);
            floorApplied = true;
        }
        if (rounding == Rounding.X_99) {
            price = roundUpToNinetyNine(price);
        }

        BigDecimal commissionAmount = price.multiply(commission).setScale(2, RoundingMode.HALF_UP);
        BigDecimal profit = price.subtract(commissionAmount).subtract(cost).setScale(2, RoundingMode.HALF_UP);
        BigDecimal effectiveMargin = price.signum() == 0 ? BigDecimal.ZERO
                : profit.divide(price, 4, RoundingMode.HALF_UP);
        return new PriceCalculation(purchase, additional, cost, commission, margin, raw,
                floor == null ? null : floor.setScale(2, RoundingMode.CEILING), floorApplied, rounding, basis,
                price, commissionAmount, profit, effectiveMargin, discount, discountLimited);
    }

    /** Najmniejsza cena postaci n,99, która nie jest niższa od podanej (np. 130,00 -> 130,99; 129,99 -> 129,99). */
    public static BigDecimal roundUpToNinetyNine(BigDecimal price) {
        BigDecimal whole = price.subtract(NINETY_NINE).setScale(0, RoundingMode.CEILING);
        BigDecimal rounded = whole.add(NINETY_NINE);
        return rounded.compareTo(NINETY_NINE) < 0 ? NINETY_NINE : rounded.max(CENT);
    }

    private static BigDecimal required(BigDecimal value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " jest wymagana.");
        }
        return value;
    }
}
