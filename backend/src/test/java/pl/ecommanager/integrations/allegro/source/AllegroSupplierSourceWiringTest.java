package pl.ecommanager.integrations.allegro.source;

import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.integrations.allegro.client.AllegroClient;
import pl.ecommanager.integrations.allegro.persistence.AllegroConnection;
import pl.ecommanager.integrations.allegro.persistence.AllegroConnectionRepository;
import pl.ecommanager.integrations.allegro.persistence.AllegroRole;
import pl.ecommanager.integrations.allegro.security.TokenCipher;

/** Link z Allegro Sandbox rejestruje ofertę z danymi z API konta dostawcy, nawet gdy atrapa jest też włączona. */
@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:allegrosupplierwiring;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "supplier.mock=true",
    "supplier.allegro.enabled=true"
})
@AutoConfigureMockMvc
class AllegroSupplierSourceWiringTest {
    @Autowired MockMvc mvc;
    @Autowired AllegroConnectionRepository repository;
    @Autowired TokenCipher cipher;
    @MockitoBean AllegroClient client;

    @BeforeEach
    void connectSupplier() {
        var connection = new AllegroConnection();
        connection.setId(AllegroRole.SUPPLIER.connectionId());
        connection.setAccessToken(cipher.encrypt("supplier-access"));
        connection.setRefreshToken(cipher.encrypt("refresh"));
        connection.setExpiresAt(Instant.now().plusSeconds(3600));
        repository.saveAndFlush(connection);
    }

    @Test
    void sandboxLinkIsReadFromSupplierAccount() throws Exception {
        when(client.get(eq("supplier-access"), eq("/sale/product-offers/7782712392"), anyMap()))
                .thenReturn(new AllegroClient.Probe(200, "{\"name\":\"Turystyczna wojskowa\","
                        + "\"sellingMode\":{\"price\":{\"amount\":\"89.90\",\"currency\":\"PLN\"}},"
                        + "\"stock\":{\"available\":12},\"publication\":{\"status\":\"ACTIVE\"}}"));

        mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://business.allegro.pl.allegrosandbox.pl/oferta/"
                        + "turystyczna-wojskowa-survival-trekking-wodoodporna-7782712392\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.platform").value("ALLEGRO"))
                .andExpect(jsonPath("$.simulated").value(false))
                .andExpect(jsonPath("$.latest.status").value("OK"))
                .andExpect(jsonPath("$.latest.quantity").value(12));
    }

    @Test
    void missingOfferIsRejectedNotInvented() throws Exception {
        when(client.get(anyString(), anyString(), anyMap())).thenReturn(new AllegroClient.Probe(404, "{}"));
        mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl.allegrosandbox.pl/oferta/nie-ma-9990001112\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value("Oferta nie istnieje u dostawcy."));
    }
}
