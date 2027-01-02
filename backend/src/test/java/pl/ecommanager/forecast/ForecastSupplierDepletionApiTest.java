package pl.ecommanager.forecast;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.integrations.allegro.channel.AllegroSalesChannel;
import pl.ecommanager.integrations.channel.ChannelOffer;

/** Prognoza ze spadku stanu u dostawcy (dropshipping: kupujemy u źródła, więc to jego zapas się kończy). */
@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:forecastsupplier;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class ForecastSupplierDepletionApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM sales_daily");
        jdbc.update("DELETE FROM price_rule");
        jdbc.update("DELETE FROM sales_offer");
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private String supplier(String externalId, int quantity) throws Exception {
        String id = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + externalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mvc.perform(post("/api/dev/mock-supplier/" + externalId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":100.00,\"quantity\":" + quantity + "}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isOk());
        // zostaje tylko ostatni odczyt: wcześniejszy (domyślne dane mocka) wyglądałby jak spadek stanu
        jdbc.update("DELETE FROM offer_observation WHERE supplier_offer_id = ? AND id < (SELECT MAX(id) FROM"
                + " offer_observation WHERE supplier_offer_id = ?)", Long.parseLong(id), Long.parseLong(id));
        return id;
    }

    /**
     * Zastępuje odczyty dostawcy podaną historią: {@code quantities[i]} to stan sprzed {@code (n-1-i)*stepDays} dni,
     * ostatni odczyt jest z teraz.
     */
    private void history(String supplierId, int stepDays, int... quantities) {
        jdbc.update("DELETE FROM offer_observation WHERE supplier_offer_id = ?", Long.parseLong(supplierId));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        for (int i = 0; i < quantities.length; i++) {
            jdbc.update("INSERT INTO offer_observation (supplier_offer_id, observed_at, status, price, currency,"
                    + " available, quantity) VALUES (?, ?, 'OK', 100.00, 'PLN', TRUE, ?)",
                    Long.parseLong(supplierId), now.minusDays((long) (quantities.length - 1 - i) * stepDays),
                    quantities[i]);
        }
    }

    private String linkedTo(String channelId, String supplierId) throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(java.util.List.of(
                new ChannelOffer(channelId, "Oferta " + channelId, new BigDecimal("100.00"), "PLN", 5, "ACTIVE")));
        return idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplierId + ",\"externalId\":\"" + channelId + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private void generate(String id, int days, double base) throws Exception {
        mvc.perform(post("/api/forecast/generate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOfferId\":" + id + ",\"days\":" + days + ",\"baseUnitsPerDay\":" + base
                        + ",\"trendPercent\":0,\"seed\":7}")).andExpect(status().isOk());
    }

    private String path(String id) {
        return "$.forecasts[?(@.linked[0].salesOfferId==" + id + ")]";
    }

    @Test
    void purchaseAtSourceWithoutOwnSalesIsDetectedFromStockDrop() throws Exception {
        String s = supplier("7791001", 7);
        String id = linkedTo("D1", s);
        history(s, 1, 7, 6); // kupiłem 1 szt. u źródła: 7 -> 6 w ciągu doby

        mvc.perform(get("/api/forecast")).andExpect(status().isOk())
                .andExpect(jsonPath(path(id) + ".status").value("OK"))
                .andExpect(jsonPath(path(id) + ".driver").value("SUPPLIER"))
                .andExpect(jsonPath(path(id) + ".ownRate").value((Object) null))
                .andExpect(jsonPath(path(id) + ".supplierRate").value(1.0))
                .andExpect(jsonPath(path(id) + ".stock").value(6))
                .andExpect(jsonPath(path(id) + ".daysToStockout").value(6.0))
                .andExpect(jsonPath(path(id) + ".risk").value("HIGH"));
    }

    @Test
    void fasterSupplierDepletionDecidesOverOwnSales() throws Exception {
        String s = supplier("7791002", 50);
        String id = linkedTo("D2", s);
        generate(id, 30, 1);
        history(s, 2, 70, 60, 50); // 20 szt. w 4 dni = 5/dobę, a my sprzedajemy ok. 1/dobę

        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath(path(id) + ".driver").value("SUPPLIER"))
                .andExpect(jsonPath(path(id) + ".supplierRate").value(5.0))
                .andExpect(jsonPath(path(id) + ".daysToStockout").value(10.0))
                .andExpect(jsonPath(path(id) + ".risk").value("MEDIUM"));
    }

    @Test
    void fasterOwnSalesDecideOverSlowSupplierDepletion() throws Exception {
        String s = supplier("7791003", 40);
        String id = linkedTo("D3", s);
        generate(id, 30, 10);
        history(s, 2, 42, 41, 40); // 2 szt. w 4 dni = 0,5/dobę

        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath(path(id) + ".driver").value("SALES"))
                .andExpect(jsonPath(path(id) + ".supplierRate").value(0.5))
                .andExpect(jsonPath(path(id) + ".risk").value("HIGH"));
    }

    @Test
    void restockDoesNotHideEarlierDepletion() throws Exception {
        String s = supplier("7791004", 18);
        String id = linkedTo("D4", s);
        history(s, 1, 10, 4, 20, 18); // spadki 6 + 2 = 8 szt. w 3 doby, uzupełnienie pominięte

        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath(path(id) + ".supplierRate").value(2.67))
                .andExpect(jsonPath(path(id) + ".stock").value(18));
    }

    @Test
    void singleReadingGivesNoSupplierRate() throws Exception {
        String s = supplier("7791005", 9);
        String id = linkedTo("D5", s);

        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath(path(id) + ".status").value("NO_HISTORY"))
                .andExpect(jsonPath(path(id) + ".supplierRate").value((Object) null))
                .andExpect(jsonPath(path(id) + ".driver").value((Object) null));
    }

    @Test
    void bundleSourceWithFastDepletionIsDrivenBySupplier() throws Exception {
        String s1 = supplier("7791006", 20);
        String s2 = supplier("7791007", 20);
        history(s1, 1, 20, 20); // pierwszy składnik stoi
        history(s2, 1, 26, 20); // drugi spada o 6 szt./dobę
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(java.util.List.of(
                new ChannelOffer("DB1", "Zestaw", new BigDecimal("100.00"), "PLN", 5, "ACTIVE")));
        String bundle = idOf(mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content("{\"externalId\":\"DB1\",\"components\":[{\"supplierOfferId\":" + s1
                        + ",\"quantity\":1},{\"supplierOfferId\":" + s2 + ",\"quantity\":2}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        generate(bundle, 30, 1);

        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s2 + ")].supplierRate").value(6.0))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s2 + ")].driver").value("SUPPLIER"))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s2 + ")].stock").value(20))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s1 + ")].supplierRate").value(0.0))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s1 + ")].driver").value("SALES"));
    }

    @Test
    void sourceWithoutAnyOwnOfferIsStillForecastFromItsStockDrop() throws Exception {
        String s = supplier("7791008", 30);
        history(s, 1, 40, 30); // 10 szt./dobę, żadna oferta własna z niego nie korzysta

        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s + ")].linked").value(hasItem(
                        org.hamcrest.Matchers.empty())))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s + ")].driver").value("SUPPLIER"))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s + ")].daysToStockout").value(3.0))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s + ")].risk").value("HIGH"));
    }

    @Test
    void stockHistoryHasOnePointPerDay() throws Exception {
        String s = supplier("7791009", 12);
        history(s, 1, 15, 14, 12);

        String body = mvc.perform(get("/api/forecast")).andReturn().getResponse().getContentAsString();
        var points = (java.util.List<?>) ((net.minidev.json.JSONArray) com.jayway.jsonpath.JsonPath.read(body,
                "$.forecasts[?(@.supplierOfferId==" + s + ")].stockHistory")).get(0);
        org.assertj.core.api.Assertions.assertThat(points).hasSize(3);
    }
}
