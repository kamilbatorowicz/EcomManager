package pl.ecommanager.fx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import pl.ecommanager.fx.client.FxException;
import pl.ecommanager.fx.client.NbpClient;

class NbpClientTest {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final NbpClient client = new NbpClient(builder.build(), "https://api.nbp.pl/api");

    @Test
    void readsLatestAverageRate() {
        server.expect(requestTo("https://api.nbp.pl/api/exchangerates/rates/a/eur/last/1/?format=json"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"table\":\"A\",\"currency\":\"euro\",\"code\":\"EUR\",\"rates\":["
                        + "{\"no\":\"234/A/NBP/2026\",\"effectiveDate\":\"2026-12-04\",\"mid\":4.2431}]}",
                        MediaType.APPLICATION_JSON));

        var rate = client.latestMid("EUR");

        assertThat(rate.code()).isEqualTo("EUR");
        assertThat(rate.mid()).isEqualByComparingTo(new BigDecimal("4.2431"));
        assertThat(rate.effectiveDate()).isEqualTo(LocalDate.of(2026, 12, 4));
        server.verify();
    }

    @Test
    void reportsUnknownCurrencyAndServerErrors() {
        server.expect(requestTo("https://api.nbp.pl/api/exchangerates/rates/a/xxx/last/1/?format=json"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).body("404 NotFound - Not Found"));
        server.expect(requestTo("https://api.nbp.pl/api/exchangerates/rates/a/eur/last/1/?format=json"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        server.expect(requestTo("https://api.nbp.pl/api/exchangerates/rates/a/usd/last/1/?format=json"))
                .andRespond(withSuccess("{\"rates\":[]}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.latestMid("XXX")).isInstanceOf(FxException.class).hasMessageContaining("XXX");
        assertThatThrownBy(() -> client.latestMid("EUR")).isInstanceOf(FxException.class);
        assertThatThrownBy(() -> client.latestMid("USD")).isInstanceOf(FxException.class);
    }
}
