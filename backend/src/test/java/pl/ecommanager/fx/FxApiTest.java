package pl.ecommanager.fx;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.fx.client.FxException;
import pl.ecommanager.fx.client.NbpClient;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:fxapi;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "fx.currencies=EUR,USD",
    "fx.refresh.enabled=false"
})
@AutoConfigureMockMvc
class FxApiTest {
    @Autowired MockMvc mvc;
    @MockitoBean NbpClient nbp;

    @Test
    void refreshStoresRatesKeepsOneRowPerDayAndReportsFailures() throws Exception {
        LocalDate day = LocalDate.now();
        when(nbp.latestMid("EUR")).thenReturn(new NbpClient.Rate("EUR", new BigDecimal("4.3000"), day));
        when(nbp.latestMid("USD")).thenThrow(new FxException("NBP nie zwróciło kursu USD.", null));

        mvc.perform(post("/api/fx-rates/refresh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rates.length()").value(1))
                .andExpect(jsonPath("$.rates[0].currency").value("EUR"))
                .andExpect(jsonPath("$.rates[0].rate").value(4.3))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0]").value(org.hamcrest.Matchers.containsString("USD")));

        // ta sama data tabeli: kurs jest aktualizowany, nie dublowany
        when(nbp.latestMid("EUR")).thenReturn(new NbpClient.Rate("EUR", new BigDecimal("4.3100"), day));
        mvc.perform(post("/api/fx-rates/refresh")).andExpect(status().isOk());

        mvc.perform(get("/api/fx-rates"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].currency").value("EUR"))
                .andExpect(jsonPath("$[0].rate").value(4.31))
                .andExpect(jsonPath("$[0].stale").value(false));
    }
}
