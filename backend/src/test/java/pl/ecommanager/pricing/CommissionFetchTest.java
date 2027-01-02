package pl.ecommanager.pricing;

import static org.hamcrest.Matchers.closeTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
    "spring.datasource.url=jdbc:h2:mem:commissionfetch;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class CommissionFetchTest {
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

    /** Allegro pobiera 15% ceny, więc po pobraniu prowizji reguła powinna mieć ok. 15%, a cena się zgadzać. */
    @Test
    void storesCommissionRateDerivedFromAllegroFee() throws Exception {
        String id = linked("8890001", "C1", true);
        when(channel.commissionFor(eq("C1"), any(BigDecimal.class), eq("PLN"))).thenAnswer(inv ->
                ((BigDecimal) inv.getArgument(1)).multiply(new BigDecimal("0.15")).setScale(2, RoundingMode.HALF_UP));

        mvc.perform(post("/api/sales-offers/" + id + "/price-rule/fetch-commission"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commissionPercent").value(closeTo(15.0, 0.02)))
                .andExpect(jsonPath("$.overview.rule.commissionPercent").value(closeTo(15.0, 0.02)))
                .andExpect(jsonPath("$.overview.rule.marginPercent").value(20))
                .andExpect(jsonPath("$.overview.calculation.price").value(closeTo(169.24, 0.2)));

        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.rule.commissionPercent").value(closeTo(15.0, 0.02)));
    }

    @Test
    void channelErrorLeavesRuleUntouched() throws Exception {
        String id = linked("8890002", "C2", true);
        when(channel.commissionFor(eq("C2"), any(BigDecimal.class), anyString()))
                .thenThrow(new SalesChannelException("Allegro odrzuciło podgląd prowizji (HTTP 422).", 422));

        mvc.perform(post("/api/sales-offers/" + id + "/price-rule/fetch-commission"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("Allegro odrzuciło podgląd prowizji (HTTP 422)."));

        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.rule.commissionPercent").value(10));
    }

    @Test
    void requiresMarginBeforeFetching() throws Exception {
        String id = linked("8890003", "C3", false);

        mvc.perform(post("/api/sales-offers/" + id + "/price-rule/fetch-commission"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("marż")));
    }

    @Test
    void unknownSalesOfferIs404() throws Exception {
        mvc.perform(post("/api/sales-offers/999999/price-rule/fetch-commission")).andExpect(status().isNotFound());
    }
}
