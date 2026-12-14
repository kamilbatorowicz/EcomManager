package pl.ecommanager.forecast.service;

import java.util.OptionalDouble;

/**
 * Prognoza dziennej sprzedaży ważoną średnią ruchomą (WMA): z ostatnich {@code window} dni, wagi rosną liniowo,
 * najnowszy dzień ma wagę największą. Czyste funkcje bez dostępu do bazy, więc łatwo je testować.
 */
public final class WmaForecaster {
    private WmaForecaster() {
    }

    /** Wynik porównania WMA ze zwykłą średnią (SMA) o tym samym oknie, na danych historycznych. */
    public record Backtest(int samples, double maeWma, double maeSma) {
        /** O ile procent średni błąd WMA jest mniejszy niż SMA (ujemna wartość: WMA wypada gorzej). */
        public double improvementPercent() {
            return maeSma == 0 ? 0 : (maeSma - maeWma) / maeSma * 100;
        }
    }

    /**
     * Prognoza sztuk na dzień z podanej serii (od najstarszego do najnowszego dnia). Gdy brak historii, zwraca pusty
     * wynik; gdy historia jest krótsza niż okno, liczy z tego, co jest.
     */
    public static OptionalDouble wma(int[] dailyUnits, int window) {
        if (window < 1) {
            throw new IllegalArgumentException("Okno prognozy musi wynosić co najmniej 1 dzień.");
        }
        for (int units : dailyUnits) {
            if (units < 0) {
                throw new IllegalArgumentException("Sprzedaż dzienna nie może być ujemna.");
            }
        }
        int n = Math.min(window, dailyUnits.length);
        if (n == 0) {
            return OptionalDouble.empty();
        }
        double weighted = 0;
        double weights = 0;
        for (int i = 0; i < n; i++) {
            int weight = i + 1; // najstarszy dzień okna ma wagę 1, najnowszy n
            weighted += weight * dailyUnits[dailyUnits.length - n + i];
            weights += weight;
        }
        return OptionalDouble.of(weighted / weights);
    }

    /** Zwykła średnia z ostatnich {@code window} dni (do porównania z WMA). */
    static double sma(int[] dailyUnits, int from, int to) {
        double sum = 0;
        for (int i = from; i < to; i++) {
            sum += dailyUnits[i];
        }
        return sum / (to - from);
    }

    /**
     * Ile dni wystarczy zapasu przy podanej dziennej sprzedaży. Pusty wynik oznacza, że zapas się nie wyczerpie
     * (brak sprzedaży); zerowy zapas daje 0 dni.
     */
    public static OptionalDouble daysToStockout(int stock, double dailyRate) {
        if (stock <= 0) {
            return OptionalDouble.of(0);
        }
        if (dailyRate <= 0) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(stock / dailyRate);
    }

    /**
     * Sprawdza WMA wstecz: dla każdego dnia od {@code window}-tego prognozuje go wyłącznie z wcześniejszych dni i
     * porównuje z faktem. Tę samą próbę robi zwykła średnia. Zwraca średni błąd bezwzględny (MAE) obu metod.
     */
    public static Backtest backtest(int[] dailyUnits, int window) {
        if (window < 1) {
            throw new IllegalArgumentException("Okno prognozy musi wynosić co najmniej 1 dzień.");
        }
        int samples = Math.max(0, dailyUnits.length - window);
        if (samples == 0) {
            return new Backtest(0, 0, 0);
        }
        double errorWma = 0;
        double errorSma = 0;
        for (int t = window; t < dailyUnits.length; t++) {
            int[] past = java.util.Arrays.copyOfRange(dailyUnits, t - window, t);
            errorWma += Math.abs(wma(past, window).getAsDouble() - dailyUnits[t]);
            errorSma += Math.abs(sma(dailyUnits, t - window, t) - dailyUnits[t]);
        }
        return new Backtest(samples, errorWma / samples, errorSma / samples);
    }
}
