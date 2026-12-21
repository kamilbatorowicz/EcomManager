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
    "spring.datasource.url=jdbc:h2:mem:disc_bundleapi;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class BundleDiscountTest {
    private static final String RULE = "{\"additionalCosts\":10,\"marginPercent\":20,\"commissionPercent\":10,"
            + "\"floorPrice\":null,\"rounding\":\"NONE\",\"priceBasis\":\"GROSS\"}";

    @Autowired MockMvc mvc;
    @MockitoBean AllegroSalesChannel channel;

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private String supplier(String externalId, String price, int quantity) throws Exception {
        String id = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + externalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mvc.perform(post("/api/dev/mock-supplier/" + externalId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":" + price + ",\"quantity\":" + quantity + "}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isOk());
        return id;
    }

    private void channelHas(String channelId) {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Zestaw", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
    }

    private String components(String... pairs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            sb.append(i == 0 ? "" : ",").append("{\"supplierOfferId\":").append(pairs[i])
                    .append(",\"quantity\":").append(pairs[i + 1]).append("}");
        }
        return sb.toString();
    }

    /** Zestaw s1 x1 + s2 x2 (koszt 200 przy cenach 100 i 50) z podanym rabatem; zwraca id oferty. */
    private String bundle(String channelId, String s1, String s2, String discount) throws Exception {
        channelHas(channelId);
        String discountPart = discount == null ? "" : ",\"discountRate\":" + discount;
        return idOf(mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content("{\"externalId\":\"" + channelId + "\",\"components\":[" + components(s1, "1", s2, "2")
                        + "]" + discountPart + "}")).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString());
    }

    private void rule(String id) throws Exception {
        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON)
                .content(RULE)).andExpect(status().isOk());
    }

    private void setDiscount(String id, String rate) throws Exception {
        mvc.perform(put("/api/sales-offers/" + id + "/discount").contentType(MediaType.APPLICATION_JSON)
                .content("{\"rate\":" + rate + "}")).andExpect(status().isOk());
    }

    @Test
    void bundleWithoutDiscountKeepsPlainPrice() throws Exception {
        String id = bundle("BD0", supplier("7780001", "100.00", 10), supplier("7780002", "50.00", 7), null);
        rule(id);
        // (200 + 10) / 0,7 = 300
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation.price").value(300.0))
                .andExpect(jsonPath("$.calculation.discountRate").value(0))
                .andExpect(jsonPath("$.calculation.discountLimited").value(false));
    }

    @Test
    void discountGivenWhenCreatingLowersThePriceSentToAllegro() throws Exception {
        String id = bundle("BD1", supplier("7780003", "100.00", 10), supplier("7780004", "50.00", 7), "0.10");
        rule(id);

        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation.price").value(270.0))
                .andExpect(jsonPath("$.calculation.discountRate").value(0.1));
        mvc.perform(post("/api/sales-offers/" + id + "/push-price")).andExpect(status().isOk());
        verify(channel).updatePrice("BD1", new BigDecimal("270.00"), "PLN");
    }

    @Test
    void discountCanBeChangedLater() throws Exception {
        String id = bundle("BD2", supplier("7780005", "100.00", 10), supplier("7780006", "50.00", 7), null);
        rule(id);
        setDiscount(id, "0.05");
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation.price").value(285.0));
        setDiscount(id, "0");
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation.price").value(300.0));
    }

    @Test
    void tooLargeDiscountIsStoppedAtBreakEven() throws Exception {
        String id = bundle("BD3", supplier("7780007", "100.00", 10), supplier("7780008", "50.00", 7), "0.60");
        rule(id);
        // 300 x 0,4 = 120, ale próg bez straty to 210 / 0,9 = 233,34
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation.price").value(233.34))
                .andExpect(jsonPath("$.calculation.discountLimited").value(true))
                .andExpect(jsonPath("$.calculation.profit").value(org.hamcrest.Matchers.greaterThanOrEqualTo(0.0)));
    }

    @Test
    void rejectsDiscountOutsideAllowedRange() throws Exception {
        String s1 = supplier("7780009", "100.00", 10);
        String s2 = supplier("7780010", "50.00", 7);
        channelHas("BD4");
        for (String bad : new String[] {"-0.1", "1", "2"}) {
            mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"externalId\":\"BD4\",\"components\":[" + components(s1, "1", s2, "2")
                            + "],\"discountRate\":" + bad + "}")).andExpect(status().isBadRequest());
        }
        String id = bundle("BD5", s1, s2, null);
        mvc.perform(put("/api/sales-offers/" + id + "/discount").contentType(MediaType.APPLICATION_JSON)
                .content("{\"rate\":1}")).andExpect(status().isBadRequest());
        mvc.perform(put("/api/sales-offers/99999/discount").contentType(MediaType.APPLICATION_JSON)
                .content("{\"rate\":0.1}")).andExpect(status().isNotFound());
    }

    @Test
    void discountIsOnlyForBundles() throws Exception {
        String s1 = supplier("7780011", "100.00", 10);
        channelHas("BD6");
        String id = idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + s1 + ",\"externalId\":\"BD6\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        mvc.perform(put("/api/sales-offers/" + id + "/discount").contentType(MediaType.APPLICATION_JSON)
                .content("{\"rate\":0.1}")).andExpect(status().isConflict());
    }

    // ---- dostępność zestawu: wartości graniczne ----

    private void expectQuantity(String id, int expected) throws Exception {
        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity")).andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(expected));
    }

    @Test
    void exactlyEnoughStockForOneBundle() throws Exception {
        // s2 x2 przy stanie 2 daje dokładnie jeden zestaw
        String id = bundle("BQ1", supplier("7780012", "100.00", 5), supplier("7780013", "50.00", 2), null);
        expectQuantity(id, 1);
        verify(channel).updateQuantity("BQ1", 1);
    }

    @Test
    void oneUnitShortOfAFullBundleEndsTheOffer() throws Exception {
        // s2 x2 przy stanie 1: floor(1 / 2) = 0, czyli brak zestawu
        String id = bundle("BQ2", supplier("7780014", "100.00", 5), supplier("7780015", "50.00", 1), null);
        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity")).andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("END"));
        verify(channel).endOffer("BQ2");
    }

    @Test
    void limitedByTheScarcerComponent() throws Exception {
        // s1 x1 przy 3 sztukach to 3 zestawy, s2 x2 przy 9 to 4 zestawy: wygrywa mniejszy wynik
        String id = bundle("BQ3", supplier("7780016", "100.00", 3), supplier("7780017", "50.00", 9), null);
        expectQuantity(id, 3);
    }

    @Test
    void zeroStockOfAnyComponentEndsTheOffer() throws Exception {
        String id = bundle("BQ4", supplier("7780018", "100.00", 0), supplier("7780019", "50.00", 9), null);
        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity")).andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("END"));
    }
}
