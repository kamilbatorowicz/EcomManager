package pl.ecommanager.catalog.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.jobs.model.ExecutionStatus;
import pl.ecommanager.jobs.persistence.SyncExecutionRepository;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:supplierflow;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "supplier.mock=true",
    // test używa adresu sandboksa Allegro, więc zmienna SUPPLIER_ALLEGRO=true w środowisku nie może włączyć prawdziwego źródła
    "supplier.allegro.enabled=false",
    "source.retry-delay-ms=0"
})
@AutoConfigureMockMvc
class SupplierFlowTest {
    private static final String URL = "https://allegro.pl.allegrosandbox.pl/oferta/test-oferta-5550001112";
    @Autowired MockMvc mvc;
    @Autowired SyncExecutionRepository executions;

    private String body(String url) {
        return "{\"url\":\"" + url + "\"}";
    }

    private String register() throws Exception {
        var result = mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON).content(body(URL)))
                .andReturn().getResponse();
        return result.getContentAsString().replaceAll(".*\"id\":(\\d+).*", "$1");
    }

    private void simulate(String json) throws Exception {
        mvc.perform(post("/api/dev/mock-supplier/5550001112").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk());
    }

    @Test
    void fullLifecycle() throws Exception {
        mvc.perform(delete("/api/dev/mock-supplier/5550001112")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON).content(body(URL)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.platform").value("ALLEGRO_SIMULATED"))
                .andExpect(jsonPath("$.simulated").value(true))
                .andExpect(jsonPath("$.latest.status").value("OK"));
        String id = register();
        mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON).content(body(URL)))
                .andExpect(status().isOk());

        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(jsonPath("$.outcome").value("UNCHANGED"));
        mvc.perform(get("/api/supplier-offers/" + id + "/observations")).andExpect(jsonPath("$.length()").value(1));

        simulate("{\"priceChangePercent\":10}");
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(jsonPath("$.outcome").value("CHANGED"));
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(jsonPath("$.outcome").value("UNCHANGED"));
        mvc.perform(get("/api/supplier-offers/" + id + "/observations")).andExpect(jsonPath("$.length()").value(2));

        simulate("{\"handlingTimeDays\":12}");
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(jsonPath("$.outcome").value("CHANGED"))
                .andExpect(jsonPath("$.offer.latest.handlingTimeDays").value(12));
        mvc.perform(get("/api/supplier-offers/" + id + "/observations")).andExpect(jsonPath("$.length()").value(3));

        simulate("{\"quantity\":0}");
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(jsonPath("$.outcome").value("CHANGED"))
                .andExpect(jsonPath("$.offer.status").value("UNAVAILABLE"));

        simulate("{\"mode\":\"REMOVED\"}");
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(jsonPath("$.outcome").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.offer.latest.status").value("NOT_FOUND"));
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(jsonPath("$.outcome").value("UNAVAILABLE"));
        mvc.perform(get("/api/supplier-offers/" + id + "/observations")).andExpect(jsonPath("$.length()").value(5));

        long failedBefore = executions.findAll().stream().filter(e -> e.getStatus() == ExecutionStatus.FAILED).count();
        simulate("{\"mode\":\"RATE_LIMITED\"}");
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isServiceUnavailable());
        var failed = executions.findAll().stream().filter(e -> e.getStatus() == ExecutionStatus.FAILED).toList();
        assertEquals(failedBefore + 1, failed.size());
        assertEquals(429, failed.get(failed.size() - 1).getHttpStatus());

        mvc.perform(delete("/api/dev/mock-supplier/5550001112")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(jsonPath("$.outcome").value("CHANGED"))
                .andExpect(jsonPath("$.offer.status").value("ACTIVE"));
    }

    @Test
    void rejectsBadInput() throws Exception {
        for (String bad : new String[] { "https://example.com/oferta/x-5550001112", "https://allegro.pl/oferta/bez-id",
                "nie-url", "" }) {
            mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON).content(body(bad)))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/supplier-offers/999999")).andExpect(status().isNotFound());
        mvc.perform(get("/api/dev/mock-supplier/abc")).andExpect(status().isBadRequest());
    }
}
