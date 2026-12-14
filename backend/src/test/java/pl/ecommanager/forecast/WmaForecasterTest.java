package pl.ecommanager.forecast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;
import pl.ecommanager.forecast.service.WmaForecaster;
import pl.ecommanager.forecast.service.WmaForecaster.Backtest;

class WmaForecasterTest {
    @Test
    void newestDaysWeighMoreThanOldOnes() {
        // okno 3, wagi 1,2,3: (1*10 + 2*20 + 3*30) / 6 = 23,33
        OptionalDouble wma = WmaForecaster.wma(new int[] {10, 20, 30}, 3);
        assertThat(wma.getAsDouble()).isCloseTo(23.333, within(0.001));
    }

    @Test
    void usesOnlyTheLastWindowDays() {
        // starsze dni (100, 100) nie wchodzą do okna 2: (1*10 + 2*20) / 3
        assertThat(WmaForecaster.wma(new int[] {100, 100, 10, 20}, 2).getAsDouble()).isCloseTo(16.667, within(0.001));
    }

    @Test
    void shorterHistoryThanWindowUsesWhatIsThere() {
        assertThat(WmaForecaster.wma(new int[] {4, 8}, 14).getAsDouble()).isCloseTo((1 * 4 + 2 * 8) / 3.0, within(1e-9));
    }

    @Test
    void noHistoryGivesNoForecast() {
        assertThat(WmaForecaster.wma(new int[] {}, 14)).isEmpty();
    }

    @Test
    void zeroSalesGiveZeroWma() {
        assertThat(WmaForecaster.wma(new int[] {0, 0, 0, 0}, 14).getAsDouble()).isZero();
    }

    @Test
    void rejectsNonPositiveWindowAndNegativeUnits() {
        assertThatThrownBy(() -> WmaForecaster.wma(new int[] {1}, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WmaForecaster.wma(new int[] {1, -1}, 2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void daysToStockoutIsStockDividedByDailyRate() {
        assertThat(WmaForecaster.daysToStockout(30, 4.0).getAsDouble()).isCloseTo(7.5, within(1e-9));
    }

    @Test
    void noSalesMeansStockNeverRunsOut() {
        assertThat(WmaForecaster.daysToStockout(30, 0.0)).isEmpty();
    }

    @Test
    void emptyStockMeansZeroDays() {
        assertThat(WmaForecaster.daysToStockout(0, 4.0).getAsDouble()).isZero();
        assertThat(WmaForecaster.daysToStockout(0, 0.0).getAsDouble()).isZero();
    }

    @Test
    void backtestNeverLooksIntoTheFuture() {
        // seria rosnąca: prognoza na dzień t z samych wcześniejszych dni
        int[] series = {1, 2, 3, 4, 5, 6, 7, 8};
        Backtest result = WmaForecaster.backtest(series, 3);
        assertThat(result.samples()).isEqualTo(5);
        // dla trendu liniowego WMA (wagi rosnące) ma mniejszy błąd niż zwykła średnia
        assertThat(result.maeWma()).isLessThan(result.maeSma());
    }

    @Test
    void backtestOfAFlatSeriesHasNoError() {
        Backtest result = WmaForecaster.backtest(new int[] {5, 5, 5, 5, 5, 5}, 3);
        assertThat(result.maeWma()).isZero();
        assertThat(result.maeSma()).isZero();
    }

    @Test
    void backtestNeedsMoreDaysThanTheWindow() {
        assertThat(WmaForecaster.backtest(new int[] {1, 2, 3}, 3).samples()).isZero();
        assertThat(WmaForecaster.backtest(new int[] {}, 3).samples()).isZero();
    }

    @Test
    void backtestFutureValuesDoNotChangeEarlierPredictions() {
        int[] shortSeries = {2, 4, 6, 8, 10};
        int[] longer = {2, 4, 6, 8, 10, 1000};
        Backtest a = WmaForecaster.backtest(shortSeries, 3);
        Backtest b = WmaForecaster.backtest(longer, 3);
        // dodatkowy dzień dodaje tylko jedną próbkę; wcześniejsze błędy są te same
        assertThat(b.samples()).isEqualTo(a.samples() + 1);
        assertThat(b.maeWma() * b.samples() - a.maeWma() * a.samples()).isGreaterThan(900);
    }
}
