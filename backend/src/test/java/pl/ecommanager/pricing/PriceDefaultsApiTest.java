package pl.ecommanager.pricing;

import static org.hamcrest.Matchers.contains;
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

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:pricedefaults;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class PriceDefaultsApiTest {
    @Autowired MockMvc mvc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private String link(String supplierExternalId, String channelId, String price) throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Oferta " + channelId, new BigDecimal("999.00"), "PLN", 1, "ACTIVE")));
        String supplier = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + supplierExternalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mvc.perform(post("/api/dev/mock-supplier/" + supplierExternalId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":" + price + "}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + supplier + "/refresh")).andExpect(status().isOk());
        return idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplier + ",\"externalId\":\"" + channelId + "\"}"))
                .andReturn().getResponse().getContentAsString());
    }

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Test
    void defaultsApplyToAllAndProductOverridesAreInheritedPerField() throws Exception {
        String a = link("8880001", "D1", "100.00");
        String b = link("8880002", "D2", "100.00");
        mvc.perform(put("/api/price-defaults").contentType(JSON).content("{}")).andExpect(status().isOk());

        // Bez ustawień globalnych nie da się policzyć ceny.
        mvc.perform(get("/api/sales-offers/" + a + "/price-rule"))
                .andExpect(jsonPath("$.calculation").doesNotExist())
                .andExpect(jsonPath("$.calculationError").exists())
                .andExpect(jsonPath("$.defaults.marginPercent").doesNotExist());

        mvc.perform(put("/api/price-defaults").contentType(JSON).content(
                "{\"additionalCosts\":0,\"marginPercent\":20,\"commissionPercent\":10,\"floorPrice\":null,\"rounding\":\"NONE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.marginPercent").value(20));

        // Oba powiązania używają ustawień domyślnych: 100 / 0,7 = 142,86.
        mvc.perform(get("/api/sales-offers/" + a + "/price-rule"))
                .andExpect(jsonPath("$.rule").doesNotExist())
                .andExpect(jsonPath("$.calculation.price").value(142.86))
                .andExpect(jsonPath("$.effective.marginPercent").value(20));

        // Nadpisanie samej marży dla produktu B; prowizja pozostaje domyślna: 100 / (1 - 0,1 - 0,3) = 166,67.
        mvc.perform(put("/api/sales-offers/" + b + "/price-rule").contentType(JSON)
                .content("{\"marginPercent\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rule.marginPercent").value(30))
                .andExpect(jsonPath("$.rule.commissionPercent").doesNotExist())
                .andExpect(jsonPath("$.effective.commissionPercent").value(10))
                .andExpect(jsonPath("$.calculation.price").value(166.67));

        mvc.perform(get("/api/price-rules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.externalId=='D1')].customized").value(contains(false)))
                .andExpect(jsonPath("$[?(@.externalId=='D1')].calculation.price").value(contains(142.86)))
                .andExpect(jsonPath("$[?(@.externalId=='D2')].customized").value(contains(true)))
                .andExpect(jsonPath("$[?(@.externalId=='D2')].calculation.price").value(contains(166.67)));

        // Zmiana ustawień domyślnych przelicza produkty bez nadpisań, ale nie nadpisane pola.
        mvc.perform(put("/api/price-defaults").contentType(JSON).content(
                "{\"additionalCosts\":0,\"marginPercent\":10,\"commissionPercent\":10,\"rounding\":\"NONE\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/sales-offers/" + a + "/price-rule"))
                .andExpect(jsonPath("$.calculation.price").value(125.0));
        mvc.perform(get("/api/sales-offers/" + b + "/price-rule"))
                .andExpect(jsonPath("$.calculation.price").value(166.67));

        // Powrót do ustawień domyślnych.
        mvc.perform(delete("/api/sales-offers/" + b + "/price-rule"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rule").doesNotExist())
                .andExpect(jsonPath("$.calculation.price").value(125.0));
        mvc.perform(get("/api/price-rules"))
                .andExpect(jsonPath("$[?(@.externalId=='D2')].customized").value(contains(false)));
    }

    @Test
    void rejectsInvalidDefaultsAndCombinationsThatReachOneHundredPercent() throws Exception {
        mvc.perform(put("/api/price-defaults").contentType(JSON)
                .content("{\"marginPercent\":60,\"commissionPercent\":40}")).andExpect(status().isBadRequest());
        mvc.perform(put("/api/price-defaults").contentType(JSON)
                .content("{\"marginPercent\":-5,\"commissionPercent\":10}")).andExpect(status().isBadRequest());
        mvc.perform(put("/api/price-defaults").contentType(JSON)
                .content("{\"marginPercent\":20,\"commissionPercent\":10}")).andExpect(status().isOk());

        // Nadpisanie marży, które razem z domyślną prowizją daje 100% lub więcej, jest odrzucane.
        String id = link("8880003", "D3", "50.00");
        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(JSON)
                .content("{\"marginPercent\":90}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule")).andExpect(jsonPath("$.rule").doesNotExist());
    }

    @Test
    void previewsDefaultsOnSamplePurchasePriceWithoutSaving() throws Exception {
        mvc.perform(post("/api/price-defaults/preview").contentType(JSON).content(
                "{\"additionalCosts\":10,\"marginPercent\":20,\"commissionPercent\":10,\"rounding\":\"NONE\",\"purchasePrice\":100}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.calculation.price").value(157.15))
                .andExpect(jsonPath("$.calculation.profit").value(31.43));
        mvc.perform(post("/api/price-defaults/preview").contentType(JSON).content("{\"purchasePrice\":100}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.calculation").doesNotExist())
                .andExpect(jsonPath("$.calculationError").exists());
        mvc.perform(post("/api/price-defaults/preview").contentType(JSON).content(
                "{\"marginPercent\":20,\"commissionPercent\":10,\"purchasePrice\":0}"))
                .andExpect(jsonPath("$.calculationError").exists());
        mvc.perform(post("/api/price-defaults/preview").contentType(JSON).content(
                "{\"marginPercent\":60,\"commissionPercent\":40,\"purchasePrice\":100}"))
                .andExpect(status().isBadRequest());
    }
}
