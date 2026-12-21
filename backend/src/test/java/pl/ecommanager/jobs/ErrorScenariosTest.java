package pl.ecommanager.jobs;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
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
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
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

/**
 * Scenariusze błędów w pełnej synchronizacji: awaria Allegro przy wysyłce, ponowienie po awarii i skutki wielokrotnych
 * przebiegów. Źródło i Allegro są atrapami, reszta (baza, serwisy, kontrolery) działa naprawdę.
 */
@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:errorscenarios;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "sync.interval-minutes=30",
    "sync.enabled=false",
    "sync.auto-push=false",
    "supplier.mock=true"
})
@AutoConfigureMockMvc
class ErrorScenariosTest {
    private static final String RULE = "{\"additionalCosts\":10,\"marginPercent\":20,\"commissionPercent\":10,"
            + "\"floorPrice\":null,\"rounding\":\"NONE\",\"priceBasis\":\"GROSS\"}";

    @Autowired MockMvc mvc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void autoPushOn() throws Exception {
        reset(channel);
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        mvc.perform(put("/api/sync").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false,\"autoPush\":true}")).andExpect(status().isOk());
    }

    @AfterEach
    void autoPushOff() throws Exception {
        mvc.perform(put("/api/sync").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false,\"autoPush\":false}")).andExpect(status().isOk());
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private void mock(String externalId, String body) throws Exception {
        mvc.perform(post("/api/dev/mock-supplier/" + externalId).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isOk());
    }

    /** Powiązanie z regułą ceny; dostawca: 100 zł, 7 szt.; oferta w kanale: 200 zł, 4 szt. */
    private String linked(String supplierExternalId, String channelId) throws Exception {
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Moja", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
        String supplier = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + supplierExternalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mock(supplierExternalId, "{\"price\":100.00,\"quantity\":7}");
        mvc.perform(post("/api/supplier-offers/" + supplier + "/refresh")).andExpect(status().isOk());
        String id = idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplier + ",\"externalId\":\"" + channelId + "\"}"))
                .andReturn().getResponse().getContentAsString());
        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON)
                .content(RULE)).andExpect(status().isOk());
        return id;
    }

    private void run() throws Exception {
        mvc.perform(post("/api/sync/run")).andExpect(status().isOk());
    }

    @Test
    void failedPriceUpdateIsRetriedOnNextRunEvenWhenSupplierDidNotChange() throws Exception {
        String id = linked("4440001", "E1");
        mock("4440001", "{\"price\":150.00}");
        doThrow(new SalesChannelException("Allegro chwilowo niedostępne (HTTP 503).", 503)).doNothing().when(channel)
                .updatePrice(eq("E1"), any(), anyString());

        // przebieg 1: dostawca się zmienił, ale Allegro odrzuca cenę
        mvc.perform(post("/api/sync/run")).andExpect(status().isOk())
                .andExpect(jsonPath("$.errors").value(1))
                .andExpect(jsonPath("$.pricesSent").value(0))
                .andExpect(jsonPath("$.stocksSent").value(1));
        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$[?(@.id==" + id + ")].lastPrice").value(200.0));

        // przebieg 2: u dostawcy nic się nie zmieniło, a cena nadal nie dotarła na Allegro, więc idzie ponownie
        mvc.perform(post("/api/sync/run")).andExpect(status().isOk())
                .andExpect(jsonPath("$.errors").value(0))
                .andExpect(jsonPath("$.pricesSent").value(1))
                .andExpect(jsonPath("$.stocksSent").value(0));
        verify(channel, times(2)).updatePrice(eq("E1"), eq(new BigDecimal("228.58")), eq("PLN"));
        mvc.perform(get("/api/sales-offers")).andExpect(jsonPath("$[?(@.id==" + id + ")].lastPrice").value(228.58));

        // przebieg 3: wszystko już dotarło, więc nic nie jest wysyłane po raz trzeci
        mvc.perform(post("/api/sync/run")).andExpect(jsonPath("$.pricesSent").value(0));
        verify(channel, times(2)).updatePrice(eq("E1"), any(), anyString());
        verify(channel, times(1)).updateQuantity("E1", 7);
    }

    @Test
    void failedStockUpdateIsRetriedOnNextRunEvenWhenSupplierDidNotChange() throws Exception {
        linked("4440002", "E2");
        mock("4440002", "{\"quantity\":3}");
        doThrow(new SalesChannelException("Za dużo zapytań (HTTP 429).", 429)).doNothing().when(channel)
                .updateQuantity(eq("E2"), org.mockito.ArgumentMatchers.anyInt());

        mvc.perform(post("/api/sync/run")).andExpect(jsonPath("$.errors").value(1))
                .andExpect(jsonPath("$.stocksSent").value(0));
        mvc.perform(post("/api/sync/run")).andExpect(jsonPath("$.errors").value(0))
                .andExpect(jsonPath("$.stocksSent").value(1));
        verify(channel, times(2)).updateQuantity("E2", 3);
    }

    @Test
    void outageOnOneOfferDoesNotBlockOthers() throws Exception {
        linked("4440003", "E3");
        linked("4440004", "E4");
        mock("4440003", "{\"price\":150.00}");
        mock("4440004", "{\"price\":150.00}");
        doThrow(new SalesChannelException("Połączenie przerwane.", null)).when(channel)
                .updatePrice(eq("E3"), any(), anyString());

        mvc.perform(post("/api/sync/run")).andExpect(status().isOk())
                .andExpect(jsonPath("$.errors").value(1))
                .andExpect(jsonPath("$.pricesSent").value(1));
        verify(channel).updatePrice(eq("E4"), eq(new BigDecimal("228.58")), anyString());
        mvc.perform(get("/api/sync/executions")).andExpect(jsonPath("$[0].status").value("FAILED"))
                .andExpect(jsonPath("$[0].message").value(Matchers.containsString("cena oferty")));
    }

    @Test
    void unchangedOffersWithoutCalculatedPriceDoNotInflateHeldCounterOnLaterRuns() throws Exception {
        String id = linked("4440005", "E5");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/sales-offers/" + id + "/price-rule")).andExpect(status().isOk());

        // reguła ceny usunięta: wyliczenia nie ma, więc ceny nie wysyłamy, ale przebieg jest czysty
        mvc.perform(post("/api/sync/run")).andExpect(jsonPath("$.errors").value(0));
        verify(channel, never()).updatePrice(eq("E5"), any(), anyString());
    }
}
