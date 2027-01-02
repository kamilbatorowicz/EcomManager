package pl.ecommanager.pricing;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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

/** Rozłączenie oferty, która ma regułę ceny, usuwa także regułę (wcześniej kończyło się błędem „już powiązana”). */
@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:unlinkrule;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class UnlinkWithPriceRuleTest {
    private static final String RULE = "{\"additionalCosts\":10,\"marginPercent\":20,\"commissionPercent\":10,"
            + "\"floorPrice\":null,\"rounding\":\"NONE\",\"priceBasis\":\"GROSS\",\"enabled\":true}";
    @Autowired MockMvc mvc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private String supplier(String externalId) throws Exception {
        return idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + externalId + "\"}")).andReturn().getResponse()
                .getContentAsString());
    }

    @Test
    void unlinkRemovesPriceRuleAndOfferCanBeLinkedToAnotherSource() throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer("UL1", "Moja", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
        String first = supplier("7780001");
        String second = supplier("7780002");
        String id = idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + first + ",\"externalId\":\"UL1\"}")).andReturn().getResponse()
                .getContentAsString());
        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON)
                .content(RULE)).andExpect(status().isOk());

        mvc.perform(delete("/api/sales-offers/" + id)).andExpect(status().isNoContent());

        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + second + ",\"externalId\":\"UL1\"}"))
                .andExpect(status().isCreated());
    }
}
