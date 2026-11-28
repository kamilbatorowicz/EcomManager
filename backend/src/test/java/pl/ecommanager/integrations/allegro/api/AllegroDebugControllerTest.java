package pl.ecommanager.integrations.allegro.api;

import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.integrations.allegro.client.AllegroClient;
import pl.ecommanager.integrations.allegro.persistence.AllegroConnection;
import pl.ecommanager.integrations.allegro.persistence.AllegroConnectionRepository;
import pl.ecommanager.integrations.allegro.security.TokenCipher;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:allegrodebug;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "allegro.debug=true"
})
@AutoConfigureMockMvc
class AllegroDebugControllerTest {
    @Autowired MockMvc mvc;
    @Autowired AllegroConnectionRepository repository;
    @Autowired TokenCipher cipher;
    @MockitoBean AllegroClient client;

    @BeforeEach
    void connect() {
        var connection = new AllegroConnection();
        connection.setId(1L);
        connection.setAccessToken(cipher.encrypt("access"));
        connection.setRefreshToken(cipher.encrypt("refresh"));
        connection.setExpiresAt(Instant.now().plusSeconds(3600));
        repository.saveAndFlush(connection);
    }

    @Test
    void returnsStatusAndParsedBodyAlsoForAllegroErrors() throws Exception {
        when(client.get(eq("access"), eq("/offers/listing"), anyMap()))
                .thenReturn(new AllegroClient.Probe(403, "{\"errors\":[{\"code\":\"AccessDenied\"}]}"));

        mvc.perform(get("/api/integrations/allegro/debug/listing").param("phrase", "poziomica"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.response.errors[0].code").value("AccessDenied"));
    }

    @Test
    void readsOfferByIdAndKeepsNonJsonBodyAsText() throws Exception {
        when(client.get(eq("access"), eq("/offers/7782585809"), anyMap()))
                .thenReturn(new AllegroClient.Probe(200, "not json"));

        mvc.perform(get("/api/integrations/allegro/debug/offer").param("id", "7782585809"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.response").value("not json"));
    }

    @Test
    void rejectsNonNumericOfferIdAndMissingToken() throws Exception {
        mvc.perform(get("/api/integrations/allegro/debug/offer").param("id", "../sale"))
                .andExpect(status().isBadRequest());

        var connection = repository.findById(1L).orElseThrow();
        connection.setAccessToken(null);
        repository.saveAndFlush(connection);
        mvc.perform(get("/api/integrations/allegro/debug/listing").param("phrase", "x"))
                .andExpect(status().isConflict());
    }
}
