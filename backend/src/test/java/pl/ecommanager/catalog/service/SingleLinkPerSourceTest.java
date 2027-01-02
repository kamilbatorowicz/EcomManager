package pl.ecommanager.catalog.service;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:singlelink;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class SingleLinkPerSourceTest {
    @Autowired MockMvc mvc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    private String link(String supplierId, String externalId) {
        return "{\"supplierOfferId\":" + supplierId + ",\"externalId\":\"" + externalId + "\"}";
    }

    @Test
    void refusesSecondChannelOfferForTheSameSourceOffer() throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer("L1", "Pierwsza", new BigDecimal("10.00"), "PLN", 1, "ACTIVE"),
                new ChannelOffer("L2", "Druga", new BigDecimal("10.00"), "PLN", 1, "ACTIVE")));
        String supplier = mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-4440001\"}")).andReturn().getResponse()
                .getContentAsString().replaceAll(".*?\"id\":(\\d+).*", "$1");

        String first = mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content(link(supplier, "L1"))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString().replaceAll(".*?\"id\":(\\d+).*", "$1");

        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON).content(link(supplier, "L2")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("L1")));
        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$.length()").value(1));

        // po rozłączeniu pierwszej oferty źródło można powiązać z drugą
        mvc.perform(delete("/api/sales-offers/" + first)).andExpect(status().isNoContent());
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON).content(link(supplier, "L2")))
                .andExpect(status().isCreated());
    }
}
