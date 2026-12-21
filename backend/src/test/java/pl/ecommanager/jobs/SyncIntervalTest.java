package pl.ecommanager.jobs;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Interwał synchronizacji zmieniany z interfejsu, w sekundach (najmniej 10, najwięcej doba). */
@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:syncinterval;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "sync.interval-minutes=30",
    "sync.enabled=false",
    "sync.auto-push=false"
})
@AutoConfigureMockMvc
class SyncIntervalTest {
    @Autowired MockMvc mvc;

    private String body(String extra) {
        return "{\"enabled\":false,\"autoPush\":false" + extra + "}";
    }

    @Test
    void changesIntervalAndKeepsItWhenNotSent() throws Exception {
        mvc.perform(get("/api/sync")).andExpect(jsonPath("$.intervalSeconds").value(1800));

        mvc.perform(put("/api/sync").contentType(MediaType.APPLICATION_JSON).content(body(",\"intervalSeconds\":45")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intervalSeconds").value(45));

        mvc.perform(put("/api/sync").contentType(MediaType.APPLICATION_JSON).content(body("")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intervalSeconds").value(45));
    }

    @Test
    void rejectsIntervalOutsideAllowedRange() throws Exception {
        mvc.perform(put("/api/sync").contentType(MediaType.APPLICATION_JSON).content(body(",\"intervalSeconds\":9")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("10")));
        mvc.perform(put("/api/sync").contentType(MediaType.APPLICATION_JSON).content(body(",\"intervalSeconds\":86401")))
                .andExpect(status().isBadRequest());
    }
}
