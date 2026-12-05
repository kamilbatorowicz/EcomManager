package pl.ecommanager.integrations.allegro.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;
import pl.ecommanager.integrations.allegro.client.AllegroClient;
import pl.ecommanager.integrations.allegro.persistence.AllegroConnection;
import pl.ecommanager.integrations.allegro.persistence.AllegroConnectionRepository;
import pl.ecommanager.integrations.allegro.persistence.AllegroRole;
import pl.ecommanager.integrations.allegro.security.TokenCipher;
import pl.ecommanager.integrations.allegro.service.AllegroService;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:allegroroles;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000"
})
@AutoConfigureMockMvc
class AllegroRolesTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired AllegroConnectionRepository repository;
    @Autowired AllegroService service;
    @Autowired TokenCipher cipher;
    @MockitoBean AllegroClient client;

    @BeforeEach
    void resetConnections() {
        for (AllegroRole role : AllegroRole.values()) {
            var connection = new AllegroConnection();
            connection.setId(role.connectionId());
            repository.saveAndFlush(connection);
        }
    }

    @Test
    void connectsSupplierAccountWithoutTouchingSalesAccount() throws Exception {
        save(AllegroRole.SALES, "bator", "sales-access", "sales-refresh", 3600);
        var session = new MockHttpSession();
        String state = authorize(session, "SUPPLIER");
        when(client.exchange(eq("code"), anyString())).thenReturn(tokens("sup-access", "sup-refresh"));
        when(client.me("sup-access")).thenReturn(new AllegroClient.Account("222", "dostawca"));

        mvc.perform(get("/api/integrations/allegro/callback").session(session)
                .param("state", state).param("code", "code"))
                .andExpect(redirectedUrl("http://localhost:5173/?allegro=connected&role=SUPPLIER"));

        AllegroConnection supplier = repository.findById(AllegroRole.SUPPLIER.connectionId()).orElseThrow();
        AllegroConnection sales = repository.findById(AllegroRole.SALES.connectionId()).orElseThrow();
        assertThat(cipher.decrypt(supplier.getAccessToken())).isEqualTo("sup-access");
        assertThat(supplier.getLogin()).isEqualTo("dostawca");
        assertThat(cipher.decrypt(sales.getAccessToken())).isEqualTo("sales-access");
        assertThat(sales.getLogin()).isEqualTo("bator");
    }

    @Test
    void statusIsReportedPerRoleAndDefaultsToSales() throws Exception {
        save(AllegroRole.SALES, "bator", "a", "r", 3600);
        save(AllegroRole.SUPPLIER, "dostawca", "b", "s", 3600);

        mvc.perform(get("/api/integrations/allegro/status"))
                .andExpect(jsonPath("$.login").value("bator"));
        mvc.perform(get("/api/integrations/allegro/status").param("role", "SUPPLIER"))
                .andExpect(jsonPath("$.state").value("CONNECTED"))
                .andExpect(jsonPath("$.login").value("dostawca"));
    }

    @Test
    void rejectsUnknownRoleAndKeepsSalesRedirectUnchanged() throws Exception {
        mvc.perform(post("/api/integrations/allegro/authorize").param("role", "OTHER")
                .header("Origin", "http://localhost:5173")).andExpect(status().isBadRequest());

        var session = new MockHttpSession();
        String state = authorize(session, "SALES");
        when(client.exchange(eq("code"), anyString())).thenReturn(tokens("a", "r"));
        when(client.me("a")).thenReturn(new AllegroClient.Account("1", "bator"));
        mvc.perform(get("/api/integrations/allegro/callback").session(session)
                .param("state", state).param("code", "code"))
                .andExpect(redirectedUrl("http://localhost:5173/?allegro=connected"));
    }

    @Test
    void refreshesEachAccountIndependently() {
        save(AllegroRole.SALES, "bator", "sales-access", "sales-refresh", 3600);
        save(AllegroRole.SUPPLIER, "dostawca", "old-access", "old-refresh", 30);
        when(client.refresh("old-refresh")).thenReturn(tokens("new-access", "new-refresh"));

        service.refreshExpiringToken();

        verify(client).refresh("old-refresh");
        var supplier = repository.findById(AllegroRole.SUPPLIER.connectionId()).orElseThrow();
        var sales = repository.findById(AllegroRole.SALES.connectionId()).orElseThrow();
        assertThat(cipher.decrypt(supplier.getRefreshToken())).isEqualTo("new-refresh");
        assertThat(cipher.decrypt(sales.getRefreshToken())).isEqualTo("sales-refresh");
        assertThat(service.accessToken(AllegroRole.SUPPLIER)).isEqualTo("new-access");
    }

    private String authorize(MockHttpSession session, String role) throws Exception {
        String result = mvc.perform(post("/api/integrations/allegro/authorize").param("role", role)
                .header("Origin", "http://localhost:5173").session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String url = mapper.readTree(result).get("url").asText();
        return UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
    }

    private void save(AllegroRole role, String login, String access, String refresh, long expiresInSeconds) {
        var connection = new AllegroConnection();
        connection.setId(role.connectionId());
        connection.setLogin(login);
        connection.setAccessToken(cipher.encrypt(access));
        connection.setRefreshToken(cipher.encrypt(refresh));
        connection.setExpiresAt(Instant.now().plusSeconds(expiresInSeconds));
        repository.saveAndFlush(connection);
    }

    private AllegroClient.TokenResponse tokens(String access, String refresh) {
        return new AllegroClient.TokenResponse(access, refresh, 3600);
    }

    @Test
    void disconnectClearsOnlyTheChosenAccount() throws Exception {
        save(AllegroRole.SALES, "bator", "sales-access", "sales-refresh", 3600);
        save(AllegroRole.SUPPLIER, "dostawca", "sup-access", "sup-refresh", 3600);

        mvc.perform(delete("/api/integrations/allegro/connection").param("role", "SALES")
                .header("Origin", "http://localhost:5173"))
                .andExpect(status().isNoContent());

        AllegroConnection sales = repository.findById(AllegroRole.SALES.connectionId()).orElseThrow();
        AllegroConnection supplier = repository.findById(AllegroRole.SUPPLIER.connectionId()).orElseThrow();
        assertThat(sales.getLogin()).isNull();
        assertThat(sales.getAccessToken()).isNull();
        assertThat(sales.getRefreshToken()).isNull();
        assertThat(supplier.getLogin()).isEqualTo("dostawca");
        assertThat(cipher.decrypt(supplier.getAccessToken())).isEqualTo("sup-access");
    }

    @Test
    void disconnectRejectsForeignOrigin() throws Exception {
        save(AllegroRole.SALES, "bator", "sales-access", "sales-refresh", 3600);

        mvc.perform(delete("/api/integrations/allegro/connection").header("Origin", "https://other.example"))
                .andExpect(status().isForbidden());

        assertThat(repository.findById(AllegroRole.SALES.connectionId()).orElseThrow().getLogin()).isEqualTo("bator");
    }
}
