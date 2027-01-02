package pl.ecommanager.pricing;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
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
import pl.ecommanager.integrations.channel.SalesChannelException;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:pricepush;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class PricePushApiTest {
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

    /** Powiązanie z ceną dostawcy 100 i ofertą w kanale za 200; wyliczona cena z RULE to 157.15. */
    private String linked(String supplierExternalId, String channelId, boolean withRule) throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Moja", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
        String supplier = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + supplierExternalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mvc.perform(post("/api/dev/mock-supplier/" + supplierExternalId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":100.00}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + supplier + "/refresh")).andExpect(status().isOk());
        String id = idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplier + ",\"externalId\":\"" + channelId + "\"}"))
                .andReturn().getResponse().getContentAsString());
        if (withRule) {
            mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON)
                    .content(RULE)).andExpect(status().isOk());
        }
        return id;
    }

    @Test
    void sendsCalculatedPriceAndRecordsHistory() throws Exception {
        String id = linked("8880001", "P1", true);

        mvc.perform(post("/api/sales-offers/" + id + "/push-price"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.price").value(157.15))
                .andExpect(jsonPath("$.previousPrice").value(200.0))
                .andExpect(jsonPath("$.currency").value("PLN"));

        verify(channel).updatePrice("P1", new BigDecimal("157.15"), "PLN");
        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$[?(@.id==" + id + ")].lastPrice").value(157.15));
        mvc.perform(get("/api/sales-offers/" + id + "/price-pushes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("SUCCESS"));
    }

    @Test
    void recordsRejectionAndKeepsLastPrice() throws Exception {
        String id = linked("8880002", "P2", true);
        doThrow(new SalesChannelException("Allegro odrzuciło zmianę oferty (HTTP 422): Cena jest za niska.", 422))
                .when(channel).updatePrice(eq("P2"), any(), anyString());

        mvc.perform(post("/api/sales-offers/" + id + "/push-price"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Cena jest za niska")));

        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$[?(@.id==" + id + ")].lastPrice").value(200.0));
        mvc.perform(get("/api/sales-offers/" + id + "/price-pushes"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("FAILED"))
                .andExpect(jsonPath("$[0].error").value(org.hamcrest.Matchers.containsString("Cena jest za niska")));
    }

    @Test
    void refusesToPushWithoutCalculatedPrice() throws Exception {
        String id = linked("8880003", "P3", false);

        mvc.perform(post("/api/sales-offers/" + id + "/push-price"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").exists());

        verify(channel, never()).updatePrice(anyString(), any(), anyString());
        mvc.perform(get("/api/sales-offers/" + id + "/price-pushes")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void reportsUnknownOffer() throws Exception {
        mvc.perform(post("/api/sales-offers/999999/push-price")).andExpect(status().isNotFound());
        mvc.perform(get("/api/sales-offers/999999/price-pushes")).andExpect(status().isNotFound());
    }
}
