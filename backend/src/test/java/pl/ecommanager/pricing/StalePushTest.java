package pl.ecommanager.pricing;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.integrations.allegro.channel.AllegroSalesChannel;
import pl.ecommanager.integrations.channel.ChannelOffer;

/** Maksymalny wiek odczytu ustawiony na zero: każdy odczyt dostawcy jest uznany za nieaktualny. */
@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:stalepush;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "supplier.mock=true",
    "sync.max-observation-age=PT0S"
})
@AutoConfigureMockMvc
class StalePushTest {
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

    private String linked() throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer("ST1", "Moja", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
        String supplier = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-5550001\"}")).andReturn().getResponse()
                .getContentAsString());
        mvc.perform(post("/api/dev/mock-supplier/5550001").contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":100.00,\"quantity\":7}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + supplier + "/refresh")).andExpect(status().isOk());
        String id = idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplier + ",\"externalId\":\"ST1\"}"))
                .andReturn().getResponse().getContentAsString());
        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON)
                .content(RULE)).andExpect(status().isOk());
        return id;
    }

    @Test
    void holdsPriceAndStockWhenSupplierReadIsTooOld() throws Exception {
        String id = linked();

        mvc.perform(post("/api/sales-offers/" + id + "/push-price"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Odśwież")));
        mvc.perform(post("/api/sales-offers/" + id + "/push-quantity"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Odśwież")));

        verify(channel, never()).updatePrice(anyString(), any(), anyString());
        verify(channel, never()).updateQuantity(anyString(), anyInt());
        mvc.perform(get("/api/sales-offers/" + id + "/price-pushes")).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/sales-offers/" + id + "/stock-pushes")).andExpect(jsonPath("$.length()").value(0));
    }
}
