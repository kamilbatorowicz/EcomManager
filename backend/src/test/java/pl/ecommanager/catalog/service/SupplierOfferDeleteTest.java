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

/** Usuwanie oferty źródłowej: wolno tylko, gdy nic jej nie używa. */
@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:supplierdelete;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class SupplierOfferDeleteTest {
    @Autowired MockMvc mvc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    @BeforeEach
    void channelOffers() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer("SD1", "Moja", new BigDecimal("200.00"), "PLN", 4, "ACTIVE"),
                new ChannelOffer("SDB", "Zestaw", new BigDecimal("300.00"), "PLN", 4, "ACTIVE")));
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private String url(String externalId) {
        return "https://allegro.pl/oferta/x-" + externalId;
    }

    private String supplier(String externalId) throws Exception {
        return idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"" + url(externalId) + "\"}")).andReturn().getResponse().getContentAsString());
    }

    @Test
    void deletesFreeOfferWithItsHistoryAndAllowsAddingItAgain() throws Exception {
        String id = supplier("7790001");
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isOk());

        mvc.perform(delete("/api/supplier-offers/" + id)).andExpect(status().isNoContent());

        mvc.perform(get("/api/supplier-offers/" + id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/supplier-offers/" + id + "/observations")).andExpect(status().isNotFound());
        mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"" + url("7790001") + "\"}")).andExpect(status().isCreated());
    }

    @Test
    void unknownOfferIsNotFound() throws Exception {
        mvc.perform(delete("/api/supplier-offers/999999")).andExpect(status().isNotFound());
    }

    @Test
    void offerLinkedToSalesOfferCannotBeDeletedUntilUnlinked() throws Exception {
        String id = supplier("7790002");
        String sales = idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + id + ",\"externalId\":\"SD1\"}")).andReturn().getResponse()
                .getContentAsString());

        mvc.perform(delete("/api/supplier-offers/" + id)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Rozłącz")));
        mvc.perform(get("/api/supplier-offers/" + id)).andExpect(status().isOk());

        mvc.perform(delete("/api/sales-offers/" + sales)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/supplier-offers/" + id)).andExpect(status().isNoContent());
    }

    @Test
    void offerUsedInBundleCannotBeDeleted() throws Exception {
        String a = supplier("7790003");
        String b = supplier("7790004");
        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content("{\"externalId\":\"SDB\",\"components\":[{\"supplierOfferId\":" + a
                        + ",\"quantity\":1},{\"supplierOfferId\":" + b + ",\"quantity\":2}]}"))
                .andExpect(status().isCreated());

        mvc.perform(delete("/api/supplier-offers/" + a)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("zestaw")));
    }
}
