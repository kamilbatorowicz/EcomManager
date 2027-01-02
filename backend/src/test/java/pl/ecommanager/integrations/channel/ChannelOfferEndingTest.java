package pl.ecommanager.integrations.channel;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import org.hamcrest.Matchers;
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

/** Ręczne zakończenie oferty w Allegro: wysyła END, zamyka powiązanie i nie pozwala synchronizacji wysyłać zmian. */
@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:channelending;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class ChannelOfferEndingTest {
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
        String id = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + externalId + "\"}")).andReturn().getResponse()
                .getContentAsString());
        mvc.perform(post("/api/dev/mock-supplier/" + externalId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":100.00,\"quantity\":5}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isOk());
        return id;
    }

    private void channelHas(String externalId) {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(externalId, "Moja", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
    }

    @Test
    void endsOfferAndClosesItsLinkWithoutSystemResume() throws Exception {
        channelHas("EN1");
        String supplierId = supplier("7800001");
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplierId + ",\"externalId\":\"EN1\"}"))
                .andExpect(status().isCreated());

        mvc.perform(post("/api/sales-channels/allegro/offers/EN1/end")).andExpect(status().isNoContent());

        verify(channel).endOffer("EN1");
        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$[0].status").value("CLOSED"))
                .andExpect(jsonPath("$[0].endedBySystem").value(false));
    }

    @Test
    void endsUnlinkedOfferToo() throws Exception {
        mvc.perform(post("/api/sales-channels/allegro/offers/EN2/end")).andExpect(status().isNoContent());
        verify(channel).endOffer("EN2");
    }

    @Test
    void rejectionFromAllegroIsReported() throws Exception {
        doThrow(new SalesChannelException(
                "Allegro odrzuciło zmianę publikacji oferty (HTTP 422): Oferta jest już zakończona.", 422))
                .when(channel).endOffer("EN3");

        mvc.perform(post("/api/sales-channels/allegro/offers/EN3/end")).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value(Matchers.containsString("zakończona")));
    }

    @Test
    void syncDoesNotPushToManuallyEndedOffer() throws Exception {
        channelHas("EN4");
        String supplierId = supplier("7800004");
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplierId + ",\"externalId\":\"EN4\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/sales-channels/allegro/offers/EN4/end")).andExpect(status().isNoContent());

        mvc.perform(post("/api/dev/mock-supplier/7800004").contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":9}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + supplierId + "/refresh")).andExpect(status().isOk());
        mvc.perform(post("/api/sync/run?push=true")).andExpect(status().isOk());

        verify(channel, never()).updateQuantity(anyString(), anyInt());
    }
}
