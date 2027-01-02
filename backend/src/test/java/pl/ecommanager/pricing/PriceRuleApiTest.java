package pl.ecommanager.pricing;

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
    "spring.datasource.url=jdbc:h2:mem:pricerule;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class PriceRuleApiTest {
    @Autowired MockMvc mvc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    private String json(String url) {
        return "{\"url\":\"" + url + "\"}";
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private String lastSupplierId;

    /** Tworzy ofertę źródłową (atrapa) i powiązaną ofertę sprzedażową; zwraca id oferty sprzedażowej. */
    private String linked(String supplierExternalId, String channelId) throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Moja", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
        String supplier = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content(json("https://allegro.pl/oferta/x-" + supplierExternalId))).andReturn().getResponse()
                .getContentAsString());
        lastSupplierId = supplier;
        mvc.perform(post("/api/dev/mock-supplier/" + supplierExternalId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":100.00}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + supplier + "/refresh")).andExpect(status().isOk());
        return idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplier + ",\"externalId\":\"" + channelId + "\"}"))
                .andReturn().getResponse().getContentAsString());
    }

    private static final String RULE = "{\"additionalCosts\":10,\"marginPercent\":20,\"commissionPercent\":10,"
            + "\"floorPrice\":null,\"rounding\":\"NONE\",\"priceBasis\":\"GROSS\",\"enabled\":true}";

    @Test
    void savesRuleAndCalculatesFromLatestSupplierPrice() throws Exception {
        String id = linked("7770001", "C1");
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rule").doesNotExist())
                .andExpect(jsonPath("$.currentPrice").value(200.0));

        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON).content(RULE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rule.marginPercent").value(20))
                .andExpect(jsonPath("$.rule.commissionPercent").value(10))
                .andExpect(jsonPath("$.calculation.cost").value(110.0))
                .andExpect(jsonPath("$.calculation.price").value(157.15))
                .andExpect(jsonPath("$.calculationError").doesNotExist());

        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation.price").value(157.15))
                .andExpect(jsonPath("$.rule.additionalCosts").value(10.0));

        // zmiana ceny dostawcy zmienia wyliczenie bez ponownego zapisu reguły
        mvc.perform(post("/api/dev/mock-supplier/7770001").contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":200.00}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + lastSupplierId + "/refresh")).andExpect(status().isOk());
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation.price").value(300.0));
    }

    @Test
    void previewDoesNotSaveAndRejectsInvalidRules() throws Exception {
        String id = linked("7770002", "C2");
        mvc.perform(post("/api/sales-offers/" + id + "/price-rule/preview").contentType(MediaType.APPLICATION_JSON)
                .content(RULE.replace("\"NONE\"", "\"X_99\"")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.calculation.price").value(157.99));
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule")).andExpect(jsonPath("$.rule").doesNotExist());

        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON)
                .content(RULE.replace("\"marginPercent\":20", "\"marginPercent\":95")))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON)
                .content(RULE.replace("\"marginPercent\":20", "\"marginPercent\":-1")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/sales-offers/999999/price-rule")).andExpect(status().isNotFound());
    }

    @Test
    void reportsMissingSupplierPriceAsCalculationError() throws Exception {
        String id = linked("7770003", "C3");
        mvc.perform(post("/api/dev/mock-supplier/7770003").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"REMOVED\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + lastSupplierId + "/refresh")).andExpect(status().isOk());
        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON).content(RULE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.calculation").doesNotExist())
                .andExpect(jsonPath("$.calculationError").exists());
    }
}
