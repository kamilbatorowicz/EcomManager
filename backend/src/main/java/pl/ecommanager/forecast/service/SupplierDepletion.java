package pl.ecommanager.forecast.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Tempo, w jakim kończy się zapas u dostawcy, liczone z kolejnych odczytów jego stanu. Uwzględnia wszystkich
 * kupujących, nie tylko nas. Spadki między odczytami się sumują, wzrosty (uzupełnienie) są pomijane.
 */
public final class SupplierDepletion {
    private static final double SECONDS_PER_DAY = 86_400.0;

    /** Odczyt stanu z liczbą sztuk; odczyty bez liczby (błąd, brak danych) nie trafiają tutaj. */
    public record Reading(Instant at, int quantity) {
    }

    /** @param perDay średnie zużycie na dobę, @param observedDays rozpiętość odczytów w dobach */
    public record Rate(double perDay, double observedDays) {
    }

    private SupplierDepletion() {
    }

    /**
     * Suma spadków podzielona przez rozpiętość odczytów w dobach, ale rozpiętość liczy się co najmniej jako doba,
     * żeby dwa odczyty w odstępie minut nie dawały zawyżonego tempa. Potrzebne są co najmniej dwa odczyty,
     * uporządkowane rosnąco w czasie.
     */
    public static Optional<Rate> rate(List<Reading> readings) {
        if (readings.size() < 2) {
            return Optional.empty();
        }
        long drops = 0;
        for (int i = 1; i < readings.size(); i++) {
            drops += Math.max(0, readings.get(i - 1).quantity() - readings.get(i).quantity());
        }
        Instant first = readings.get(0).at();
        Instant last = readings.get(readings.size() - 1).at();
        double span = Duration.between(first, last).toSeconds() / SECONDS_PER_DAY;
        return Optional.of(new Rate(drops / Math.max(span, 1.0), span));
    }
}
