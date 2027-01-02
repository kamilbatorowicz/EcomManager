package pl.ecommanager.catalog.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
import org.mockito.InOrder;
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
    "spring.datasource.url=jdbc:h2:mem:bundleapi;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class BundleApiTest {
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

    /** Oferta źródłowa z podaną ceną i stanem; zwraca jej id. */
    private String supplier(String externalId, String price, int quantity) throws Exception {
        String id = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + externalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mock(externalId, "{\"price\":" + price + ",\"quantity\":" + quantity + "}");
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isOk());
        return id;
    }

    private void refresh(String supplierId) throws Exception {
        mvc.perform(post("/api/supplier-offers/" + supplierId + "/refresh")).andExpect(status().isOk());
    }

    private String body(String channelId, String... pairs) {
        StringBuilder components = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            components.append(i == 0 ? "" : ",").append("{\"supplierOfferId\":").append(pairs[i])
                    .append(",\"quantity\":").append(pairs[i + 1]).append("}");
        }
        return "{\"externalId\":\"" + channelId + "\",\"components\":[" + components + "]}";
    }

    private void channelHas(String channelId) {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Zestaw latarka i baterie", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
    }

    /** Zestaw: s1 x1 + s2 x2. Zwraca id oferty sprzedażowej. */
    private String bundle(String channelId, String s1, String s2) throws Exception {
        channelHas(channelId);
        return idOf(mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body(channelId, s1, "1", s2, "2"))).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString());
    }

    private void rule(String id) throws Exception {
        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON)
                .content(RULE)).andExpect(status().isOk());
    }

    @Test
    void createsBundleWithComponents() throws Exception {
        String s1 = supplier("7770001", "100.00", 10);
        String s2 = supplier("7770002", "50.00", 7);
        channelHas("BA1");

        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body("BA1", s1, "1", s2, "2")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.externalId").value("BA1"))
                .andExpect(jsonPath("$.supplierOfferId").doesNotExist())
                .andExpect(jsonPath("$.components.length()").value(2))
                .andExpect(jsonPath("$.components[0].quantity").value(1))
                .andExpect(jsonPath("$.components[1].quantity").value(2))
                .andExpect(jsonPath("$.components[1].supplierOfferId").value(Integer.parseInt(s2)))
                .andExpect(jsonPath("$.endedBySystem").value(false))
                .andExpect(jsonPath("$.autoResume").value(false));
        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$[?(@.externalId=='BA1')].components.length()").value(2));
    }

    @Test
    void rejectsInvalidBundles() throws Exception {
        String s1 = supplier("7770003", "100.00", 10);
        String s2 = supplier("7770004", "50.00", 7);
        channelHas("BA2");

        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body("BA2", s1, "1"))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body("BA2", s1, "1", s2, "0"))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body("BA2", s1, "1", s1, "2"))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body("BA2", s1, "1", "999999", "2"))).andExpect(status().isNotFound());
        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body("NIE-MA", s1, "1", s2, "2"))).andExpect(status().isUnprocessableEntity());

        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body("BA2", s1, "1", s2, "2"))).andExpect(status().isCreated());
        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body("BA2", s1, "1", s2, "2"))).andExpect(status().isConflict());
    }

    @Test
    void sameSourceCanBeLinkedSeparatelyAndInBundles() throws Exception {
        String s1 = supplier("7770005", "100.00", 10);
        String s2 = supplier("7770006", "50.00", 7);
        channelHas("BA3");
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + s1 + ",\"externalId\":\"BA3\"}"))
                .andExpect(status().isCreated());
        channelHas("BA3B");
        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body("BA3B", s1, "1", s2, "2"))).andExpect(status().isCreated());
        channelHas("BA3C");
        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content(body("BA3C", s1, "3", s2, "1"))).andExpect(status().isCreated());
    }

    @Test
    void priceIsBuiltFromComponentCosts() throws Exception {
        String s1 = supplier("7770007", "100.00", 10);
        String s2 = supplier("7770008", "50.00", 7);
        String id = bundle("BP1", s1, s2);
        rule(id);

        // koszt: 100 x 1 + 50 x 2 = 200, plus 10 kosztów dodatkowych: 210 / 0,7 = 300,00
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation.purchasePrice").value(200.0))
                .andExpect(jsonPath("$.calculation.price").value(300.0));

        mvc.perform(post("/api/sales-offers/" + id + "/push-price"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.price").value(300.0));
        verify(channel).updatePrice("BP1", new BigDecimal("300.00"), "PLN");
    }

    @Test
    void priceNeedsEveryComponentPrice() throws Exception {
        String s1 = supplier("7770009", "100.00", 10);
        String s2 = supplier("7770010", "50.00", 7);
        String id = bundle("BP2", s1, s2);
        rule(id);
        mock("7770010", "{\"mode\":\"REMOVED\"}");
        refresh(s2);

        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation").doesNotExist())
                .andExpect(jsonPath("$.calculationError").exists());
        mvc.perform(post("/api/sales-offers/" + id + "/push-price")).andExpect(status().isConflict());
        verify(channel, never()).updatePrice(anyString(), any(), anyString());
    }

    @Test
    void quantityIsTheSmallestWholeNumberOfBundles() throws Exception {
        String s1 = supplier("7770011", "100.00", 10);
        String s2 = supplier("7770012", "50.00", 7);
        String id = bundle("BQ1", s1, s2);

        // min(10 / 1, floor(7 / 2) = 3) = 3
        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(3))
                .andExpect(jsonPath("$.action").value("QUANTITY"));
        verify(channel).updateQuantity("BQ1", 3);
    }

    @Test
    void missingComponentEndsTheOfferInsteadOfSendingZero() throws Exception {
        String s1 = supplier("7770013", "100.00", 10);
        String s2 = supplier("7770014", "50.00", 7);
        String id = bundle("BE1", s1, s2);
        mock("7770014", "{\"quantity\":1}");
        refresh(s2);

        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("END"))
                .andExpect(jsonPath("$.quantity").value(0))
                .andExpect(jsonPath("$.status").value("SUCCESS"));
        verify(channel).endOffer("BE1");
        verify(channel, never()).updateQuantity(anyString(), anyInt());
        mvc.perform(get("/api/sales-offers"))
                .andExpect(jsonPath("$[?(@.externalId=='BE1')].endedBySystem").value(true))
                .andExpect(jsonPath("$[?(@.externalId=='BE1')].status").value("CLOSED"));
        mvc.perform(get("/api/sales-offers/" + id + "/stock-pushes"))
                .andExpect(jsonPath("$[0].action").value("END"));

        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity")).andExpect(status().isConflict());
        verify(channel, times(1)).endOffer("BE1");
    }

    @Test
    void removedComponentEndsTheOffer() throws Exception {
        String s1 = supplier("7770015", "100.00", 10);
        String s2 = supplier("7770016", "50.00", 7);
        String id = bundle("BE2", s1, s2);
        mock("7770015", "{\"mode\":\"REMOVED\"}");
        refresh(s1);

        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity"))
                .andExpect(jsonPath("$.action").value("END"));
        verify(channel).endOffer("BE2");
    }

    @Test
    void manualResumeActivatesAndSetsQuantity() throws Exception {
        String s1 = supplier("7770017", "100.00", 10);
        String s2 = supplier("7770018", "50.00", 7);
        String id = bundle("BR1", s1, s2);
        mock("7770018", "{\"quantity\":1}");
        refresh(s2);
        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity")).andExpect(status().isOk());

        mvc.perform(post("/api/sales-offers/" + id + "/resume")).andExpect(status().isConflict());
        verify(channel, never()).activateOffer(anyString());

        mock("7770018", "{\"quantity\":6}");
        refresh(s2);
        mvc.perform(post("/api/sales-offers/" + id + "/resume"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("ACTIVATE"));

        InOrder order = inOrder(channel);
        order.verify(channel).activateOffer("BR1");
        order.verify(channel).updateQuantity("BR1", 3);
        mvc.perform(get("/api/sales-offers"))
                .andExpect(jsonPath("$[?(@.externalId=='BR1')].endedBySystem").value(false))
                .andExpect(jsonPath("$[?(@.externalId=='BR1')].status").value("ACTIVE"))
                .andExpect(jsonPath("$[?(@.externalId=='BR1')].lastQuantity").value(3));
    }

    @Test
    void resumeOnlyWorksForOffersEndedBySystem() throws Exception {
        String s1 = supplier("7770019", "100.00", 10);
        String s2 = supplier("7770020", "50.00", 7);
        String id = bundle("BR2", s1, s2);

        mvc.perform(post("/api/sales-offers/" + id + "/resume")).andExpect(status().isConflict());
        verify(channel, never()).activateOffer(anyString());
        mvc.perform(post("/api/sales-offers/999999/resume")).andExpect(status().isNotFound());
    }

    @Test
    void togglesAutoResume() throws Exception {
        String s1 = supplier("7770021", "100.00", 10);
        String s2 = supplier("7770022", "50.00", 7);
        String id = bundle("BR3", s1, s2);

        mvc.perform(put("/api/sales-offers/" + id + "/auto-resume").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.autoResume").value(true));
        mvc.perform(get("/api/sales-offers"))
                .andExpect(jsonPath("$[?(@.externalId=='BR3')].autoResume").value(true));
    }
}
