package pl.ecommanager.forecast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import pl.ecommanager.forecast.service.SalesDataGenerator;

class SalesDataGeneratorTest {
    private static final LocalDate END = LocalDate.of(2026, 12, 13); // niedziela

    @Test
    void sameSeedGivesSameSeries() {
        assertThat(SalesDataGenerator.generate(END, 60, 5, 0, 42)).containsExactly(SalesDataGenerator.generate(END, 60, 5, 0, 42));
    }

    @Test
    void differentSeedChangesTheSeries() {
        assertThat(SalesDataGenerator.generate(END, 60, 5, 0, 1)).isNotEqualTo(SalesDataGenerator.generate(END, 60, 5, 0, 2));
    }

    @Test
    void hasRequestedLengthAndNeverNegative() {
        int[] series = SalesDataGenerator.generate(END, 90, 0.5, -50, 7);
        assertThat(series).hasSize(90);
        assertThat(Arrays.stream(series).min().getAsInt()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void weekendsSellLessThanWeekdays() {
        int[] series = SalesDataGenerator.generate(END, 140, 20, 0, 3);
        double weekend = 0;
        double weekday = 0;
        int weekendDays = 0;
        int weekdayDays = 0;
        for (int i = 0; i < series.length; i++) {
            DayOfWeek day = END.minusDays(series.length - 1L - i).getDayOfWeek();
            if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
                weekend += series[i];
                weekendDays++;
            } else {
                weekday += series[i];
                weekdayDays++;
            }
        }
        assertThat(weekend / weekendDays).isLessThan(weekday / weekdayDays);
    }

    @Test
    void positiveTrendRaisesTheLevelOverTime() {
        int[] series = SalesDataGenerator.generate(END, 140, 10, 100, 5);
        double first = Arrays.stream(series, 0, 70).average().getAsDouble();
        double second = Arrays.stream(series, 70, 140).average().getAsDouble();
        assertThat(second).isGreaterThan(first);
    }

    @Test
    void zeroBaseGivesNoSales() {
        assertThat(Arrays.stream(SalesDataGenerator.generate(END, 30, 0, 0, 1)).sum()).isZero();
    }

    @Test
    void rejectsOutOfRangeParameters() {
        assertThatThrownBy(() -> SalesDataGenerator.generate(END, 0, 5, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SalesDataGenerator.generate(END, 366, 5, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SalesDataGenerator.generate(END, 30, -1, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SalesDataGenerator.generate(END, 30, 5, -100, 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
