package pl.ecommanager.forecast;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import pl.ecommanager.forecast.service.SupplierDepletion;
import pl.ecommanager.forecast.service.SupplierDepletion.Reading;

class SupplierDepletionTest {
    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    private static Reading at(int days, int quantity) {
        return new Reading(T0.plusSeconds(days * 86_400L), quantity);
    }

    @Test
    void needsAtLeastTwoReadings() {
        assertThat(SupplierDepletion.rate(List.of())).isEmpty();
        assertThat(SupplierDepletion.rate(List.of(at(0, 10)))).isEmpty();
    }

    @Test
    void dropsAreSummedAndDividedByObservedDays() {
        var rate = SupplierDepletion.rate(List.of(at(0, 20), at(2, 14), at(4, 10))).orElseThrow();
        assertThat(rate.perDay()).isEqualTo(2.5);
        assertThat(rate.observedDays()).isEqualTo(4.0);
    }

    @Test
    void restockIsIgnoredNotSubtracted() {
        // 10 -> 4 (spadek 6), uzupełnienie do 20, potem 20 -> 18 (spadek 2): razem 8 szt. w 4 dni
        var rate = SupplierDepletion.rate(List.of(at(0, 10), at(1, 4), at(3, 20), at(4, 18))).orElseThrow();
        assertThat(rate.perDay()).isEqualTo(2.0);
    }

    @Test
    void stableStockMeansZeroRate() {
        assertThat(SupplierDepletion.rate(List.of(at(0, 5), at(3, 5))).orElseThrow().perDay()).isZero();
    }

    @Test
    void readingsMinutesApartDoNotInflateTheRate() {
        var rate = SupplierDepletion.rate(List.of(new Reading(T0, 7), new Reading(T0.plusSeconds(600), 6)))
                .orElseThrow();
        assertThat(rate.perDay()).isEqualTo(1.0);
    }
}
