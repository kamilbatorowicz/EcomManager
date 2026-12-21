package pl.ecommanager.catalog.service;

import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Sprawdza, czy ostatnie sprawdzenie oferty źródłowej jest dość świeże, by wysyłać dane do kanału sprzedaży. */
@Component
public class ObservationFreshness {
    private final Duration maxAge;

    public ObservationFreshness(@Value("${sync.max-observation-age:PT6H}") Duration maxAge) {
        this.maxAge = maxAge;
    }

    /** Rzuca IllegalStateException, gdy brak sprawdzenia albo jest starsze niż dopuszczalny wiek. */
    public void require(Instant checkedAt) {
        if (checkedAt == null || checkedAt.isBefore(Instant.now().minus(maxAge))) {
            throw new IllegalStateException("Ostatnie sprawdzenie oferty źródłowej jest starsze niż "
                    + describe(maxAge) + ". Odśwież ofertę źródłową.");
        }
    }

    private static String describe(Duration d) {
        if (d.toHours() > 0 && d.toMinutes() % 60 == 0) {
            return d.toHours() + " h";
        }
        return d.toMinutes() > 0 ? d.toMinutes() + " min" : d.toSeconds() + " s";
    }
}
