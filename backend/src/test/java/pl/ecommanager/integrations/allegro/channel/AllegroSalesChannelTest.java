package pl.ecommanager.integrations.allegro.channel;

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
    "spring.datasource.url=jdbc:h2:mem:allegrosaleschannel;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000"
})
@AutoConfigureMockMvc
class AllegroSalesChannelTest {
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
    void mapsOwnOffers() throws Exception {
        String body = "{\"offers\":[{\"id\":\"111\",\"name\":\"Poziomica\",\"sellingMode\":{\"price\":{\"amount\":\"129.99\","
                + "\"currency\":\"PLN\"}},\"stock\":{\"available\":7},\"publication\":{\"status\":\"ACTIVE\"}},"
                + "{\"id\":\"222\",\"name\":\"Bez ceny\",\"publication\":{\"status\":\"INACTIVE\"}}],\"count\":2,\"totalCount\":2}";
        when(client.get(eq("access"), eq("/sale/offers"), anyMap())).thenReturn(new AllegroClient.Probe(200, body));

        mvc.perform(get("/api/sales-channels/allegro/offers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].externalId").value("111"))
                .andExpect(jsonPath("$[0].price").value(129.99))
                .andExpect(jsonPath("$[0].currency").value("PLN"))
                .andExpect(jsonPath("$[0].quantity").value(7))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[1].price").doesNotExist())
                .andExpect(jsonPath("$[1].quantity").doesNotExist());
    }

    @Test
    void readsNextPageWhenFirstIsFull() throws Exception {
        StringBuilder first = new StringBuilder("{\"offers\":[");
        for (int i = 0; i < 100; i++) {
            first.append(i == 0 ? "" : ",").append("{\"id\":\"").append(i).append("\",\"name\":\"x\"}");
        }
        first.append("]}");
        when(client.get(eq("access"), eq("/sale/offers"), org.mockito.ArgumentMatchers.argThat(
                q -> "0".equals(q.get("offset"))))).thenReturn(new AllegroClient.Probe(200, first.toString()));
        when(client.get(eq("access"), eq("/sale/offers"), org.mockito.ArgumentMatchers.argThat(
                q -> "100".equals(q.get("offset")))))
                .thenReturn(new AllegroClient.Probe(200, "{\"offers\":[{\"id\":\"999\",\"name\":\"ostatnia\"}]}"));

        mvc.perform(get("/api/sales-channels/allegro/offers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(101))
                .andExpect(jsonPath("$[100].externalId").value("999"));
    }

    @Test
    void reportsAllegroErrorsAndMissingToken() throws Exception {
        when(client.get(eq("access"), eq("/sale/offers"), anyMap()))
                .thenReturn(new AllegroClient.Probe(403, "{\"errors\":[{\"code\":\"AccessDenied\"}]}"));
        mvc.perform(get("/api/sales-channels/allegro/offers")).andExpect(status().isConflict());

        when(client.get(eq("access"), eq("/sale/offers"), anyMap()))
                .thenReturn(new AllegroClient.Probe(500, "oops"));
        mvc.perform(get("/api/sales-channels/allegro/offers")).andExpect(status().isBadGateway());

        var connection = repository.findById(1L).orElseThrow();
        connection.setAccessToken(null);
        repository.saveAndFlush(connection);
        mvc.perform(get("/api/sales-channels/allegro/offers")).andExpect(status().isConflict());
    }
}
