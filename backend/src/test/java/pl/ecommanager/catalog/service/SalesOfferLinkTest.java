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
    "spring.datasource.url=jdbc:h2:mem:saleslink;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class SalesOfferLinkTest {
    @Autowired MockMvc mvc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    private String supplier(String id) throws Exception {
        var response = mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + id + "\"}")).andReturn().getResponse();
        return response.getContentAsString().replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private String link(String supplierId, String externalId) {
        return "{\"supplierOfferId\":" + supplierId + ",\"externalId\":\"" + externalId + "\"}";
    }

    @Test
    void linksListsAndUnlinks() throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer("A1", "Moja oferta", new BigDecimal("150.00"), "PLN", 5, "INACTIVE"),
                new ChannelOffer("A2", "Druga", new BigDecimal("20.00"), "PLN", 1, "ACTIVE")));
        String s1 = supplier("6660001");
        String s2 = supplier("6660002");

        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON).content(link(s1, "A1")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PAUSED"))
                .andExpect(jsonPath("$.lastPrice").value(150.0))
                .andExpect(jsonPath("$.supplierOfferId").value(Integer.parseInt(s1)));
        // ponowne powiązanie tej samej pary jest idempotentne
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON).content(link(s1, "A1")))
                .andExpect(status().isOk());
        // ta sama oferta z innym źródłem jest konfliktem
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON).content(link(s2, "A1")))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$.length()").value(1));

        String id = mvc.perform(get("/api/sales-offers")).andReturn().getResponse().getContentAsString()
                .replaceAll(".*?\"id\":(\\d+).*", "$1");
        mvc.perform(delete("/api/sales-offers/" + id)).andExpect(status().isNoContent());
        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(delete("/api/sales-offers/" + id)).andExpect(status().isNotFound());
    }

    @Test
    void rejectsUnknownOffersAndBadInput() throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of());
        String s = supplier("6660003");
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON).content(link(s, "BRAK")))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON).content(link("99999", "A1")))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON).content(link(s, " ")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsLinkToChannelWithoutAdapter() throws Exception {
        String s = supplier("6660004");
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + s + ",\"externalId\":\"A1\",\"channel\":\"ALLEGRO_SIMULATED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("ALLEGRO_SIMULATED")));
    }
}
