package pl.ecommanager.catalog.service;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import pl.ecommanager.integrations.channel.SalesChannelException;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:stockpush;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class StockPushApiTest {
    @Autowired MockMvc mvc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    private String lastSupplierId;

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    /** Powiązanie: dostawca ma stan 7, oferta w kanale ma stan 4. */
    private String linked(String supplierExternalId, String channelId) throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Moja", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
        lastSupplierId = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + supplierExternalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mvc.perform(post("/api/dev/mock-supplier/" + supplierExternalId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":100.00,\"quantity\":7}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + lastSupplierId + "/refresh")).andExpect(status().isOk());
        return idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + lastSupplierId + ",\"externalId\":\"" + channelId + "\"}"))
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void sendsSupplierQuantityAndRecordsHistory() throws Exception {
        String id = linked("9990001", "S1");

        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.quantity").value(7))
                .andExpect(jsonPath("$.previousQuantity").value(4));

        verify(channel).updateQuantity("S1", 7);
        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$[?(@.id==" + id + ")].lastQuantity").value(7));
        mvc.perform(get("/api/sales-offers/" + id + "/stock-pushes"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("SUCCESS"));
    }

    @Test
    void sendsZeroWhenSupplierOfferDisappeared() throws Exception {
        String id = linked("9990002", "S2");
        mvc.perform(post("/api/dev/mock-supplier/9990002").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"REMOVED\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + lastSupplierId + "/refresh")).andExpect(status().isOk());

        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(0));

        verify(channel).updateQuantity("S2", 0);
    }

    @Test
    void recordsRejectionAndKeepsLastQuantity() throws Exception {
        String id = linked("9990003", "S3");
        doThrow(new SalesChannelException("Allegro odrzuciło zmianę oferty (HTTP 422).", 422))
                .when(channel).updateQuantity(eq("S3"), anyInt());

        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity")).andExpect(status().isBadGateway());

        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$[?(@.id==" + id + ")].lastQuantity").value(4));
        mvc.perform(get("/api/sales-offers/" + id + "/stock-pushes"))
                .andExpect(jsonPath("$[0].status").value("FAILED"))
                .andExpect(jsonPath("$[0].error").value(org.hamcrest.Matchers.containsString("422")));
    }

    @Test
    void reportsUnknownOffer() throws Exception {
        mvc.perform(post("/api/sales-offers/999999/push-quantity")).andExpect(status().isNotFound());
        mvc.perform(get("/api/sales-offers/999999/stock-pushes")).andExpect(status().isNotFound());
    }
}
