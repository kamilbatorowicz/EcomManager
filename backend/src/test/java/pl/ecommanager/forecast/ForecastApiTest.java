package pl.ecommanager.forecast;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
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
import pl.ecommanager.integrations.channel.SaleLine;
import pl.ecommanager.integrations.channel.SalesChannelException;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:forecastapi;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class ForecastApiTest {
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

    private static LocalDate yesterday() {
        return LocalDate.now(ZoneId.of("Europe/Warsaw")).minusDays(1);
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private String supplier(String externalId, String data) throws Exception {
        String id = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + externalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mvc.perform(post("/api/dev/mock-supplier/" + externalId).contentType(MediaType.APPLICATION_JSON)
                .content(data)).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isOk());
        // zostaje tylko ostatni odczyt: wcześniejszy (domyślne dane mocka) wyglądałby jak spadek stanu
        jdbc.update("DELETE FROM offer_observation WHERE supplier_offer_id = ? AND id < (SELECT MAX(id) FROM"
                + " offer_observation WHERE supplier_offer_id = ?)", Long.parseLong(id), Long.parseLong(id));
        return id;
    }

    private void channelHas(String... ids) {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(java.util.Arrays.stream(ids).map(id ->
                new ChannelOffer(id, "Oferta " + id, new BigDecimal("100.00"), "PLN", 5, "ACTIVE")).toList());
    }

    /** Oferta własna powiązana z ofertą źródłową o danych {@code data}; zwraca id oferty sprzedażowej. */
    private String linked(String channelId, String supplierExternalId, String data) throws Exception {
        String s = supplier(supplierExternalId, data);
        channelHas(channelId);
        return idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + s + ",\"externalId\":\"" + channelId + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private void generate(String id, int days, double base, double trend) throws Exception {
        mvc.perform(post("/api/forecast/generate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOfferId\":" + id + ",\"days\":" + days + ",\"baseUnitsPerDay\":" + base
                        + ",\"trendPercent\":" + trend + ",\"seed\":7}")).andExpect(status().isOk());
    }

    private String forecastPath(String id) {
        return "$.forecasts[?(@.linked[0].salesOfferId==" + id + ")]";
    }

    @Test
    void offerWithoutHistoryHasNoForecast() throws Exception {
        String id = linked("F1", "7790001", "{\"price\":100.00,\"quantity\":40}");
        mvc.perform(get("/api/forecast")).andExpect(status().isOk())
                .andExpect(jsonPath(forecastPath(id) + ".status").value("NO_HISTORY"))
                .andExpect(jsonPath(forecastPath(id) + ".risk").value("UNKNOWN"))
                .andExpect(jsonPath(forecastPath(id) + ".ownRate").value((Object) null))
                .andExpect(jsonPath("$.settings.windowDays").value(14));
    }

    @Test
    void forecastUsesSupplierStockAndMarksItAsEstimated() throws Exception {
        String id = linked("F2", "7790002", "{\"price\":100.00,\"quantity\":40}");
        generate(id, 60, 10, 0);

        mvc.perform(get("/api/forecast")).andExpect(status().isOk())
                .andExpect(jsonPath(forecastPath(id) + ".status").value("OK"))
                .andExpect(jsonPath(forecastPath(id) + ".stock").value(40))
                .andExpect(jsonPath(forecastPath(id) + ".salesHistoryDays").value(60))
                .andExpect(jsonPath(forecastPath(id) + ".reliable").value(true))
                .andExpect(jsonPath(forecastPath(id) + ".stockHistory", hasSize(1)));
    }

    @Test
    void sourceRowListsLinkedOffersWithTheirContribution() throws Exception {
        String id = linked("F2B", "7790102", "{\"price\":100.00,\"quantity\":40}");
        generate(id, 30, 6, 0);
        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath(forecastPath(id) + ".linked[0].externalId").value(hasItem("F2B")))
                .andExpect(jsonPath(forecastPath(id) + ".linked[0].bundle").value(hasItem(false)))
                .andExpect(jsonPath(forecastPath(id) + ".linked[0].quantityPerSale").value(hasItem(1)))
                .andExpect(jsonPath(forecastPath(id) + ".supplierOfferId").exists());
    }

    @Test
    void daysToStockoutIsStockOverDailyRate() throws Exception {
        String id = linked("F3", "7790003", "{\"price\":100.00,\"quantity\":40}");
        generate(id, 30, 8, 0);
        String body = mvc.perform(get("/api/forecast")).andReturn().getResponse().getContentAsString();
        double rate = ((Number) ((net.minidev.json.JSONArray) com.jayway.jsonpath.JsonPath.read(body,
                forecastPath(id) + ".ownRate")).get(0)).doubleValue();
        double days = ((Number) ((net.minidev.json.JSONArray) com.jayway.jsonpath.JsonPath.read(body,
                forecastPath(id) + ".daysToStockout")).get(0)).doubleValue();
        org.assertj.core.api.Assertions.assertThat(days).isCloseTo(40 / rate, org.assertj.core.data.Offset.offset(0.02));
    }

    @Test
    void riskGrowsAsStockShrinks() throws Exception {
        String low = linked("F4", "7790004", "{\"price\":100.00,\"quantity\":1000}");
        String high = linked("F5", "7790005", "{\"price\":100.00,\"quantity\":20}");
        generate(low, 30, 10, 0);
        generate(high, 30, 10, 0);
        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath(forecastPath(low) + ".risk").value("LOW"))
                .andExpect(jsonPath(forecastPath(high) + ".risk").value("HIGH"));
    }

    @Test
    void zeroStockIsOutAndZeroSalesNeverRunOut() throws Exception {
        String out = linked("F6", "7790006", "{\"price\":100.00,\"quantity\":0}");
        String quiet = linked("F7", "7790007", "{\"price\":100.00,\"quantity\":10}");
        generate(out, 30, 5, 0);
        generate(quiet, 30, 0, 0);
        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath(forecastPath(out) + ".risk").value("OUT"))
                .andExpect(jsonPath(forecastPath(out) + ".daysToStockout").value(0.0))
                .andExpect(jsonPath(forecastPath(quiet) + ".risk").value("LOW"))
                .andExpect(jsonPath(forecastPath(quiet) + ".daysToStockout").value((Object) null))
                .andExpect(jsonPath(forecastPath(quiet) + ".message").value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("Brak sprzedaży"))));
    }

    @Test
    void shortHistoryIsMarkedAsLessReliable() throws Exception {
        String id = linked("F8", "7790008", "{\"price\":100.00,\"quantity\":40}");
        generate(id, 3, 5, 0);
        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath(forecastPath(id) + ".status").value("OK"))
                .andExpect(jsonPath(forecastPath(id) + ".reliable").value(false))
                .andExpect(jsonPath(forecastPath(id) + ".message").value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("Krótka historia"))));
    }

    @Test
    void supplierWithoutQuantityGivesNoDaysToStockout() throws Exception {
        String id = linked("F9", "7790009", "{\"price\":100.00,\"quantity\":40}");
        jdbc.update("UPDATE offer_observation SET quantity = NULL"); // dostawca nie podaje liczby sztuk
        generate(id, 30, 5, 0);
        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath(forecastPath(id) + ".status").value("NO_STOCK"))
                .andExpect(jsonPath(forecastPath(id) + ".daysToStockout").value((Object) null))
                .andExpect(jsonPath(forecastPath(id) + ".message").value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("nie podaje liczby sztuk"))));
    }

    @Test
    void bundleSalesCountTimesComponentQuantityOnEachSource() throws Exception {
        String s1 = supplier("7790010", "{\"price\":100.00,\"quantity\":10}");
        String s2 = supplier("7790011", "{\"price\":50.00,\"quantity\":7}");
        channelHas("FB1");
        String id = idOf(mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content("{\"externalId\":\"FB1\",\"components\":[{\"supplierOfferId\":" + s1
                        + ",\"quantity\":1},{\"supplierOfferId\":" + s2 + ",\"quantity\":2}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        generate(id, 30, 4, 0);

        String body = mvc.perform(get("/api/forecast")).andReturn().getResponse().getContentAsString();
        double one = ((Number) ((net.minidev.json.JSONArray) com.jayway.jsonpath.JsonPath.read(body,
                "$.forecasts[?(@.supplierOfferId==" + s1 + ")].ownRate")).get(0)).doubleValue();
        double two = ((Number) ((net.minidev.json.JSONArray) com.jayway.jsonpath.JsonPath.read(body,
                "$.forecasts[?(@.supplierOfferId==" + s2 + ")].ownRate")).get(0)).doubleValue();
        org.assertj.core.api.Assertions.assertThat(one).isGreaterThan(0);
        org.assertj.core.api.Assertions.assertThat(two).isCloseTo(2 * one, org.assertj.core.data.Offset.offset(0.02));
        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s2 + ")].stock").value(hasItem(7)))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s2 + ")].linked[0].bundle")
                        .value(hasItem(true)))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s2 + ")].linked[0].quantityPerSale")
                        .value(hasItem(2)));
    }

    @Test
    void backtestComparesWmaWithPlainAverage() throws Exception {
        String id = linked("F10", "7790012", "{\"price\":100.00,\"quantity\":40}");
        generate(id, 60, 10, 80);
        Long supplierId = jdbc.queryForObject("SELECT supplier_offer_id FROM sales_offer WHERE id = ?", Long.class,
                Long.valueOf(id));
        mvc.perform(get("/api/forecast/" + supplierId + "/backtest")).andExpect(status().isOk())
                .andExpect(jsonPath("$.historyDays").value(60))
                .andExpect(jsonPath("$.windowDays").value(14))
                .andExpect(jsonPath("$.backtest.samples").value(46))
                .andExpect(jsonPath("$.backtest.maeWma").exists())
                .andExpect(jsonPath("$.backtest.maeSma").exists());
        mvc.perform(get("/api/forecast/99999/backtest")).andExpect(status().isNotFound());
    }

    @Test
    void importReplacesGeneratedDaysAndFillsQuietDaysWithZero() throws Exception {
        String id = linked("F11", "7790013", "{\"price\":100.00,\"quantity\":40}");
        generate(id, 10, 5, 0);
        LocalDate day = yesterday().minusDays(2);
        when(channel.listSales(any())).thenReturn(List.of(new SaleLine("F11", day, 3), new SaleLine("F11", day, 2),
                new SaleLine("OBCA", day, 9)));

        mvc.perform(post("/api/forecast/import").contentType(MediaType.APPLICATION_JSON).content("{\"days\":7}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines").value(3))
                .andExpect(jsonPath("$.offers").value(1))
                .andExpect(jsonPath("$.rows").value(7))
                .andExpect(jsonPath("$.unknownOffers").value(1));

        Integer units = jdbc.queryForObject("SELECT units FROM sales_daily WHERE sales_offer_id = ? AND sale_date = ?",
                Integer.class, Long.valueOf(id), java.sql.Date.valueOf(day));
        org.assertj.core.api.Assertions.assertThat(units).isEqualTo(5);
        Integer imported = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sales_daily WHERE sales_offer_id = ? AND source = 'IMPORT'", Integer.class,
                Long.valueOf(id));
        org.assertj.core.api.Assertions.assertThat(imported).isEqualTo(7);
        Integer quiet = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sales_daily WHERE sales_offer_id = ? AND source = 'IMPORT' AND units = 0",
                Integer.class, Long.valueOf(id));
        org.assertj.core.api.Assertions.assertThat(quiet).isEqualTo(6);
    }

    @Test
    void generatorDoesNotOverwriteImportedDays() throws Exception {
        String id = linked("F12", "7790014", "{\"price\":100.00,\"quantity\":40}");
        when(channel.listSales(any())).thenReturn(List.of(new SaleLine("F12", yesterday(), 4)));
        mvc.perform(post("/api/forecast/import").contentType(MediaType.APPLICATION_JSON).content("{\"days\":3}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/forecast/generate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOfferId\":" + id + ",\"days\":10,\"baseUnitsPerDay\":50}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skipped").value(3))
                .andExpect(jsonPath("$.rows").value(7));
        Integer units = jdbc.queryForObject("SELECT units FROM sales_daily WHERE sales_offer_id = ? AND sale_date = ?",
                Integer.class, Long.valueOf(id), java.sql.Date.valueOf(yesterday()));
        org.assertj.core.api.Assertions.assertThat(units).isEqualTo(4);
    }

    @Test
    void rejectsInvalidParameters() throws Exception {
        String id = linked("F13", "7790015", "{\"price\":100.00,\"quantity\":40}");
        mvc.perform(post("/api/forecast/generate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOfferId\":" + id + ",\"days\":0}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/forecast/generate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOfferId\":99999}")).andExpect(status().isNotFound());
        mvc.perform(post("/api/forecast/import").contentType(MediaType.APPLICATION_JSON).content("{\"days\":0}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/forecast/import").contentType(MediaType.APPLICATION_JSON).content("{\"days\":91}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void channelErrorOnImportIsReportedAndStoresNothing() throws Exception {
        String id = linked("F14", "7790016", "{\"price\":100.00,\"quantity\":40}");
        when(channel.listSales(any())).thenThrow(new SalesChannelException("Allegro odrzuciło odczyt zamówień.", 500));
        mvc.perform(post("/api/forecast/import").contentType(MediaType.APPLICATION_JSON).content("{\"days\":7}"))
                .andExpect(status().isBadGateway());
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM sales_daily WHERE sales_offer_id = ?",
                Integer.class, Long.valueOf(id));
        org.assertj.core.api.Assertions.assertThat(rows).isZero();
    }
}
