package pl.ecommanager.jobs;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.integrations.allegro.channel.AllegroSalesChannel;
import pl.ecommanager.integrations.channel.ChannelOffer;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:bundlesync;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "supplier.mock=true"
})
@AutoConfigureMockMvc
class BundleSyncTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    /** Synchronizacja obsługuje wszystkie zestawy w bazie, więc każdy test zaczyna od pustych ofert sprzedażowych. */
    @BeforeEach
    void cleanOffers() {
        jdbc.update("DELETE FROM price_rule");
        jdbc.update("DELETE FROM sales_offer");
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private void mock(String externalId, String body) throws Exception {
        mvc.perform(post("/api/dev/mock-supplier/" + externalId).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isOk());
    }

    private String supplier(String externalId, int quantity) throws Exception {
        String id = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + externalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mock(externalId, "{\"price\":100.00,\"quantity\":" + quantity + "}");
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isOk());
        return id;
    }

    /** Zestaw: s1 x1 + s2 x2, stany 10 i 7 (czyli 3 zestawy). */
    private String bundle(String channelId, String s1, String s2, boolean autoResume) throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Zestaw", new BigDecimal("200.00"), "PLN", 3, "ACTIVE")));
        String id = idOf(mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content("{\"externalId\":\"" + channelId + "\",\"components\":[{\"supplierOfferId\":" + s1
                        + ",\"quantity\":1},{\"supplierOfferId\":" + s2 + ",\"quantity\":2}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        if (autoResume) {
            mvc.perform(put("/api/sales-offers/" + id + "/auto-resume").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"enabled\":true}")).andExpect(status().isOk());
        }
        return id;
    }

    private void run(boolean push) throws Exception {
        mvc.perform(post("/api/sync/run?push=" + push)).andExpect(status().isOk());
    }

    @Test
    void syncEndsBundleWhenComponentDisappears() throws Exception {
        String s1 = supplier("8870001", 10);
        String s2 = supplier("8870002", 7);
        bundle("SB1", s1, s2, false);
        mock("8870001", "{\"mode\":\"REMOVED\"}");

        mvc.perform(post("/api/sync/run?push=true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bundlesEnded").value(1))
                .andExpect(jsonPath("$.errors").value(0));

        verify(channel).endOffer("SB1");
        verify(channel, never()).updateQuantity(org.mockito.ArgumentMatchers.eq("SB1"), anyInt());
        run(true);
        verify(channel, times(1)).endOffer("SB1");
    }

    @Test
    void syncWithoutPushDoesNotTouchTheChannel() throws Exception {
        String s1 = supplier("8870003", 10);
        String s2 = supplier("8870004", 7);
        bundle("SB2", s1, s2, true);
        mock("8870004", "{\"quantity\":1}");

        run(false);

        verify(channel, never()).endOffer(anyString());
        verify(channel, never()).activateOffer(anyString());
    }

    @Test
    void autoResumeWaitsForTwoConsecutiveGoodRuns() throws Exception {
        String s1 = supplier("8870005", 10);
        String s2 = supplier("8870006", 7);
        bundle("SB3", s1, s2, true);
        mock("8870006", "{\"quantity\":1}");
        run(true);
        verify(channel).endOffer("SB3");

        mock("8870006", "{\"quantity\":6}");
        run(true);
        verify(channel, never()).activateOffer(anyString());

        // składnik znowu znika: licznik zaczyna się od nowa
        mock("8870006", "{\"quantity\":1}");
        run(true);
        mock("8870006", "{\"quantity\":6}");
        run(true);
        verify(channel, never()).activateOffer(anyString());

        mvc.perform(post("/api/sync/run?push=true"))
                .andExpect(jsonPath("$.bundlesResumed").value(1));
        InOrder order = inOrder(channel);
        order.verify(channel).activateOffer("SB3");
        order.verify(channel).updateQuantity("SB3", 3);
    }

    @Test
    void withoutAutoResumeTheOfferStaysEnded() throws Exception {
        String s1 = supplier("8870007", 10);
        String s2 = supplier("8870008", 7);
        bundle("SB4", s1, s2, false);
        mock("8870008", "{\"quantity\":1}");
        run(true);
        mock("8870008", "{\"quantity\":6}");
        run(true);
        run(true);
        run(true);

        verify(channel, never()).activateOffer(anyString());
    }

    @Test
    void syncSendsNewQuantityOfRunningBundle() throws Exception {
        String s1 = supplier("8870009", 10);
        String s2 = supplier("8870010", 7);
        bundle("SB5", s1, s2, false);
        mock("8870010", "{\"quantity\":9}");

        mvc.perform(post("/api/sync/run?push=true"))
                .andExpect(jsonPath("$.stocksSent").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        verify(channel).updateQuantity("SB5", 4);
        verify(channel, never()).endOffer(anyString());
    }
}
