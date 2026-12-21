package pl.ecommanager.forecast.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Random;

/**
 * Generator danych testowych sprzedaży: poziom bazowy, łagodny trend, niższa sprzedaż w weekendy i losowy szum.
 * Ten sam seed daje te same liczby, dzięki czemu testy i demonstracja są powtarzalne.
 */
public final class SalesDataGenerator {
    private SalesDataGenerator() {
    }

    private static double weekdayFactor(DayOfWeek day) {
        return switch (day) {
            case SATURDAY -> 0.7;
            case SUNDAY -> 0.6;
            case MONDAY -> 1.15;
            default -> 1.0;
        };
    }

    /**
     * Sprzedaż dzienna z {@code days} dni kończących się w {@code lastDay} (od najstarszego). Trend podaje, o ile
     * procent wzrośnie (lub spadnie) poziom bazowy od pierwszego do ostatniego dnia.
     */
    public static int[] generate(LocalDate lastDay, int days, double baseUnitsPerDay, double trendPercent, long seed) {
        if (days < 1 || days > 365) {
            throw new IllegalArgumentException("Liczba dni musi mieścić się od 1 do 365.");
        }
        if (baseUnitsPerDay < 0 || baseUnitsPerDay > 10_000) {
            throw new IllegalArgumentException("Średnia sprzedaż dzienna musi mieścić się od 0 do 10000 sztuk.");
        }
        if (trendPercent < -90 || trendPercent > 500) {
            throw new IllegalArgumentException("Trend musi mieścić się od -90% do 500%.");
        }
        Random random = new Random(seed);
        int[] result = new int[days];
        for (int i = 0; i < days; i++) {
            LocalDate day = lastDay.minusDays(days - 1L - i);
            double progress = days == 1 ? 1 : (double) i / (days - 1);
            double mean = baseUnitsPerDay * (1 + trendPercent / 100 * progress) * weekdayFactor(day.getDayOfWeek());
            double noise = random.nextGaussian() * Math.sqrt(Math.max(mean, 0)) * 0.6;
            result[i] = (int) Math.max(0, Math.round(mean + noise));
        }
        return result;
    }
}
