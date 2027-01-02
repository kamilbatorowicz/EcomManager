package pl.ecommanager.jobs;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.integrations.allegro.channel.AllegroSalesChannel;
import pl.ecommanager.integrations.channel.ChannelOffer;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:syncapi;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "sync.interval-minutes=30",
    "sync.enabled=false",
    "sync.auto-push=false",
    "supplier.mock=true"
})
@AutoConfigureMockMvc
class SyncApiTest {
    private static final String RULE = "{\"additionalCosts\":10,\"marginPercent\":20,\"commissionPercent\":10,"
            + "\"floorPrice\":null,\"rounding\":\"NONE\",\"priceBasis\":\"GROSS\"}";

    @Autowired MockMvc mvc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private void mock(String externalId, String body) throws Exception {
        mvc.perform(post("/api/dev/mock-supplier/" + externalId).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isOk());
    }

    /** Powiązanie z regułą ceny; dostawca: 100 zł, 7 szt.; oferta w kanale: 200 zł, 4 szt. Zwraca id oferty sprzedażowej. */
    private String linked(String supplierExternalId, String channelId) throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Moja", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
        String supplier = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + supplierExternalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mock(supplierExternalId, "{\"price\":100.00,\"quantity\":7}");
        mvc.perform(post("/api/supplier-offers/" + supplier + "/refresh")).andExpect(status().isOk());
        String id = idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplier + ",\"externalId\":\"" + channelId + "\"}"))
                .andReturn().getResponse().getContentAsString());
        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON)
                .content(RULE)).andExpect(status().isOk());
        return id;
    }

    @Test
    void refreshesSupplierOffersWithoutPushingByDefault() throws Exception {
        String id = linked("2220001", "Y1");
        mock("2220001", "{\"price\":120.00}");

        mvc.perform(post("/api/sync/run"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skipped").value(false))
                .andExpect(jsonPath("$.changed").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.errors").value(0))
                .andExpect(jsonPath("$.pricesSent").value(0))
                .andExpect(jsonPath("$.stocksSent").value(0));

        verify(channel, never()).updatePrice(anyString(), any(), anyString());
        // nowa cena dostawcy jest już widoczna w wyliczeniu: (120 + 10) / 0.7 = 185.72
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation.price").value(185.72));
        mvc.perform(get("/api/sync/executions"))
                .andExpect(jsonPath("$[0].status").value("SUCCESS"))
                .andExpect(jsonPath("$[0].message").exists());
    }

    @Test
    void pushesChangedPricesAndStockWhenAutoPushIsOn() throws Exception {
        String id = linked("2220002", "Y2");
        mvc.perform(put("/api/sync").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false,\"autoPush\":true}")).andExpect(status().isOk());
        mock("2220002", "{\"price\":150.00}");

        mvc.perform(post("/api/sync/run"))
                .andExpect(jsonPath("$.pricesSent").value(1))
                .andExpect(jsonPath("$.stocksSent").value(1));

        // (150 + 10) / 0.7 = 228.5714 -> 228.58
        verify(channel).updatePrice("Y2", new BigDecimal("228.58"), "PLN");
        verify(channel).updateQuantity("Y2", 7);

        // drugi przebieg bez zmian u dostawcy niczego nie wysyła
        mvc.perform(post("/api/sync/run"))
                .andExpect(jsonPath("$.pricesSent").value(0))
                .andExpect(jsonPath("$.stocksSent").value(0));
        verify(channel, org.mockito.Mockito.times(1)).updatePrice(anyString(), any(), anyString());
        mvc.perform(put("/api/sync").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false,\"autoPush\":false}")).andExpect(status().isOk());
        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$[?(@.id==" + id + ")].lastPrice").value(228.58));
    }

    @Test
    void oneFailingSupplierOfferDoesNotStopTheRun() throws Exception {
        linked("2220003", "Y3");
        mock("2220003", "{\"mode\":\"RATE_LIMITED\"}");

        mvc.perform(post("/api/sync/run"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errors").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
        mvc.perform(get("/api/sync/executions")).andExpect(jsonPath("$[0].status").value("FAILED"));
        mock("2220003", "{\"mode\":\"NORMAL\"}");
    }

    @Test
    void exposesAndChangesSettings() throws Exception {
        mvc.perform(get("/api/sync"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.autoPush").value(false))
                .andExpect(jsonPath("$.intervalMinutes").value(30));
        mvc.perform(put("/api/sync").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true,\"autoPush\":false}"))
                .andExpect(jsonPath("$.enabled").value(true));
        mvc.perform(put("/api/sync").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false,\"autoPush\":false}"))
                .andExpect(jsonPath("$.enabled").value(false));
    }
}
