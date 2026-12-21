package pl.ecommanager.catalog.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.integrations.source.OfferNotFoundException;
import pl.ecommanager.integrations.source.SourceTemporaryException;
import pl.ecommanager.integrations.source.mock.MockSupplierSource;
import pl.ecommanager.jobs.model.ExecutionStatus;
import pl.ecommanager.jobs.persistence.SyncExecutionRepository;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:sourceretry;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "supplier.mock=true",
    "source.retry-delay-ms=0"
})
@AutoConfigureMockMvc
class SourceRetryTest {
    @Autowired MockMvc mvc;
    @Autowired SyncExecutionRepository executions;
    @MockitoSpyBean MockSupplierSource source;

    private String register(String externalId) throws Exception {
        String body = mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + externalId + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        clearInvocations(source);
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private long failedRuns() {
        return executions.findAll().stream().filter(e -> e.getStatus() == ExecutionStatus.FAILED).count();
    }

    @Test
    void recoversAfterTwoRateLimitResponses() throws Exception {
        String id = register("6660001");
        doThrow(new SourceTemporaryException("429", 429)).doThrow(new SourceTemporaryException("429", 429))
                .doCallRealMethod().when(source).fetch("6660001");
        long failedBefore = failedRuns();

        mvc.perform(post("/api/supplier-offers/" + id + "/refresh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("UNCHANGED"));

        verify(source, times(3)).fetch("6660001");
        assertEquals(failedBefore, failedRuns());
    }

    @Test
    void givesUpAfterThreeAttemptsAndRecordsOneFailure() throws Exception {
        String id = register("6660002");
        doThrow(new SourceTemporaryException("429", 429)).when(source).fetch("6660002");
        long failedBefore = failedRuns();

        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isServiceUnavailable());

        verify(source, times(3)).fetch("6660002");
        assertEquals(failedBefore + 1, failedRuns());
    }

    @Test
    void doesNotRetryWhenOfferIsGone() throws Exception {
        String id = register("6660003");
        doThrow(new OfferNotFoundException("brak")).when(source).fetch("6660003");

        mvc.perform(post("/api/supplier-offers/" + id + "/refresh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("UNAVAILABLE"));

        verify(source, times(1)).fetch("6660003");
    }

    @Test
    void retriesWhenRegisteringToo() throws Exception {
        doThrow(new SourceTemporaryException("429", 429)).doCallRealMethod().when(source).fetch("6660004");

        mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-6660004\"}"))
                .andExpect(status().isCreated());

        verify(source, times(2)).fetch("6660004");
    }
}
