package pl.ecommanager.orders;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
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
import pl.ecommanager.integrations.channel.ChannelOrderLine;
import pl.ecommanager.integrations.channel.SalesChannelException;

/**
 * Dropshipping: sprzedaż u siebie, zakup ręcznie u dostawcy. Sprzedane, a niekupione sztuki są zarezerwowane, więc
 * stan oferty nie wraca do góry, gdy dostawca ma jeszcze towar, który tak naprawdę jest już sprzedany.
 */
@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:orderreservation;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
class OrderReservationApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    @BeforeEach
    void clean() {
        reset(channel);
        jdbc.update("DELETE FROM source_order");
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
        setSupplierStock(externalId, id, quantity);
        return id;
    }

    private void setSupplierStock(String externalId, String id, int quantity) throws Exception {
        mvc.perform(post("/api/dev/mock-supplier/" + externalId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":100.00,\"quantity\":" + quantity + "}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isOk());
    }

    private void channelHas(String... ids) {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(java.util.Arrays.stream(ids).map(id ->
                new ChannelOffer(id, "Oferta " + id, new BigDecimal("100.00"), "PLN", 5, "ACTIVE")).toList());
    }

    private String linked(String channelId, String supplierId) throws Exception {
        channelHas(channelId);
        return idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplierId + ",\"externalId\":\"" + channelId + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private static ChannelOrderLine line(String id, String offer, Duration age, int quantity) {
        return new ChannelOrderLine(id, offer, Instant.now().minus(age), quantity);
    }

    private void importOrders(ChannelOrderLine... lines) throws Exception {
        when(channel.listOrders(any())).thenReturn(List.of(lines));
        mvc.perform(post("/api/orders/import")).andExpect(status().isOk());
    }

    private String orderId(String lineId) {
        return String.valueOf(jdbc.queryForObject("SELECT id FROM source_order WHERE external_line_id = ?", Long.class,
                lineId));
    }

    @Test
    void twoSalesOfTwoSourceUnitsClosesTheOfferUntilYouBuy() throws Exception {
        String s = supplier("7792001", 2);
        linked("R1", s);

        when(channel.listOrders(any())).thenReturn(List.of(line("a", "R1", Duration.ofMinutes(5), 1),
                line("b", "R1", Duration.ofMinutes(3), 1)));
        mvc.perform(post("/api/orders/import")).andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(2))
                .andExpect(jsonPath("$.stocksSent").value(1));

        verify(channel).updateQuantity("R1", 0); // dostawca ma 2 szt., ale obie są już sprzedane
        mvc.perform(get("/api/orders")).andExpect(status().isOk())
                .andExpect(jsonPath("$.pending").value(2))
                .andExpect(jsonPath("$.orders[0].channel").value("ALLEGRO"))
                .andExpect(jsonPath("$.orders[0].state").value("PENDING"));
    }

    @Test
    void buyingOneAtSourceDoesNotReopenTheOffer() throws Exception {
        String s = supplier("7792002", 2);
        linked("R2", s);
        importOrders(line("a", "R2", Duration.ofMinutes(5), 1), line("b", "R2", Duration.ofMinutes(3), 1));

        // kupuję 1 szt. u dostawcy: jego stan spada do 1, a ja oznaczam pierwsze zamówienie jako kupione
        setSupplierStock("7792002", s, 1);
        mvc.perform(post("/api/orders/" + orderId("a") + "/purchase")).andExpect(status().isOk())
                .andExpect(jsonPath("$.order.state").value("PURCHASED"));

        // zostało 1 u dostawcy, ale jedna sprzedaż czeka jeszcze na zakup: oferta nadal ma 0
        verify(channel, never()).updateQuantity("R2", 1);

        // kupuję drugą sztukę: dostawca ma 0, oba zakupy oznaczone
        setSupplierStock("7792002", s, 0);
        mvc.perform(post("/api/orders/" + orderId("b") + "/purchase")).andExpect(status().isOk());
        verify(channel, never()).updateQuantity("R2", 1);
        mvc.perform(get("/api/orders")).andExpect(jsonPath("$.pending").value(0));
    }

    @Test
    void markingPurchaseReleasesTheReservationWhenSourceStillHasStock() throws Exception {
        String s = supplier("7792003", 5);
        linked("R3", s);
        importOrders(line("a", "R3", Duration.ofMinutes(5), 2));
        verify(channel).updateQuantity("R3", 3); // 5 u dostawcy minus 2 sprzedane

        mvc.perform(post("/api/orders/" + orderId("a") + "/purchase")).andExpect(status().isOk());
        verify(channel, atLeastOnce()).updateQuantity("R3", 5); // zakup oznaczony, a stan u źródła jeszcze nieodświeżony

        mvc.perform(delete("/api/orders/" + orderId("a") + "/purchase")).andExpect(status().isOk())
                .andExpect(jsonPath("$.order.state").value("PENDING"));
    }

    @Test
    void repeatedImportDoesNotDuplicateOrdersOrResendStock() throws Exception {
        String s = supplier("7792004", 4);
        linked("R4", s);
        ChannelOrderLine order = line("a", "R4", Duration.ofMinutes(5), 1);
        importOrders(order);
        mvc.perform(post("/api/orders/import")).andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(0))
                .andExpect(jsonPath("$.stocksSent").value(0));

        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM source_order", Integer.class);
        org.assertj.core.api.Assertions.assertThat(rows).isEqualTo(1);
        verify(channel).updateQuantity("R4", 3);
    }

    @Test
    void reservationExpiresAfterTheWindow() throws Exception {
        String s = supplier("7792005", 3);
        linked("R5", s);
        importOrders(line("old", "R5", Duration.ofHours(30), 1));

        mvc.perform(get("/api/orders")).andExpect(jsonPath("$.reservationHours").value(24))
                .andExpect(jsonPath("$.pending").value(0))
                .andExpect(jsonPath("$.orders[0].state").value("EXPIRED"));
        verify(channel, never()).updateQuantity(eq("R5"), eq(2)); // przeterminowana rezerwacja nic nie odejmuje
    }

    @Test
    void cancelledOrderReleasesItsReservation() throws Exception {
        String s = supplier("7792006", 3);
        linked("R6", s);
        importOrders(line("a", "R6", Duration.ofMinutes(9), 1), line("b", "R6", Duration.ofMinutes(8), 1));
        verify(channel).updateQuantity("R6", 1);

        // zamówienie "b" zostało anulowane: Allegro nie zwraca go już w odpowiedzi
        when(channel.listOrders(any())).thenReturn(List.of(line("a", "R6", Duration.ofMinutes(9), 1)));
        mvc.perform(post("/api/orders/import")).andExpect(status().isOk())
                .andExpect(jsonPath("$.removed").value(1));
        verify(channel).updateQuantity("R6", 2);
    }

    @Test
    void purchasedOrderIsKeptEvenIfItDisappearsFromTheChannel() throws Exception {
        String s = supplier("7792007", 3);
        linked("R7", s);
        importOrders(line("a", "R7", Duration.ofMinutes(9), 1));
        mvc.perform(post("/api/orders/" + orderId("a") + "/purchase")).andExpect(status().isOk());

        when(channel.listOrders(any())).thenReturn(List.of());
        mvc.perform(post("/api/orders/import")).andExpect(status().isOk())
                .andExpect(jsonPath("$.removed").value(0));
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM source_order", Integer.class);
        org.assertj.core.api.Assertions.assertThat(rows).isEqualTo(1);
    }

    @Test
    void ordersOfUnknownOffersAreSkipped() throws Exception {
        String s = supplier("7792008", 3);
        linked("R8", s);
        when(channel.listOrders(any())).thenReturn(List.of(line("x", "OBCA", Duration.ofMinutes(5), 1)));
        mvc.perform(post("/api/orders/import")).andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(0))
                .andExpect(jsonPath("$.unknownOffers").value(1));
    }

    @Test
    void bundleSaleReservesEveryComponentTimesItsQuantity() throws Exception {
        String s1 = supplier("7792009", 10);
        String s2 = supplier("7792010", 6);
        channelHas("RB");
        mvc.perform(post("/api/sales-offers/bundle").contentType(MediaType.APPLICATION_JSON)
                .content("{\"externalId\":\"RB\",\"components\":[{\"supplierOfferId\":" + s1
                        + ",\"quantity\":1},{\"supplierOfferId\":" + s2 + ",\"quantity\":2}]}"))
                .andExpect(status().isCreated());
        importOrders(line("a", "RB", Duration.ofMinutes(5), 2)); // 2 zestawy = 2 szt. pierwszego i 4 szt. drugiego

        mvc.perform(get("/api/orders"))
                .andExpect(jsonPath("$.orders[0].components[?(@.supplierOfferId==" + s1 + ")].units")
                        .value(hasItem(2)))
                .andExpect(jsonPath("$.orders[0].components[?(@.supplierOfferId==" + s2 + ")].units")
                        .value(hasItem(4)));
        // forecast: zarezerwowane sztuki źródła
        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s2 + ")].reserved").value(hasItem(4)));
        // stan zestawu: min(10-2, (6-4)/2) = 1
        verify(channel, atLeastOnce()).updateQuantity("RB", 1);
    }

    @Test
    void forecastCountsReservedUnitsAsGone() throws Exception {
        String s = supplier("7792011", 2);
        linked("R9", s);
        importOrders(line("a", "R9", Duration.ofMinutes(5), 2));

        mvc.perform(get("/api/forecast"))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s + ")].stock").value(hasItem(2)))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s + ")].reserved").value(hasItem(2)))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s + ")].risk").value(hasItem("OUT")))
                .andExpect(jsonPath("$.forecasts[?(@.supplierOfferId==" + s + ")].message")
                        .value(hasItem(org.hamcrest.Matchers.containsString("zarezerwowany"))));
    }

    @Test
    void unknownOrderIsNotFoundAndChannelErrorIsReported() throws Exception {
        mvc.perform(post("/api/orders/99999/purchase")).andExpect(status().isNotFound());
        mvc.perform(delete("/api/orders/99999/purchase")).andExpect(status().isNotFound());

        doThrow(new SalesChannelException("Allegro odrzuciło odczyt zamówień.", 500)).when(channel).listOrders(any());
        mvc.perform(post("/api/orders/import")).andExpect(status().isBadGateway());
        doThrow(new SalesChannelException("Brak zakresu.", 403)).when(channel).listOrders(any());
        mvc.perform(post("/api/orders/import")).andExpect(status().isConflict());
    }
    @Test
    void markingPurchaseTwiceKeepsTheFirstMomentAndDoesNotResendStock() throws Exception {
        String s = supplier("7792020", 5);
        linked("R20", s);
        importOrders(line("a", "R20", Duration.ofMinutes(5), 1));

        mvc.perform(post("/api/orders/" + orderId("a") + "/purchase")).andExpect(status().isOk());
        java.time.Instant first = jdbc.queryForObject("SELECT purchased_at FROM source_order WHERE external_line_id='a'",
                java.time.Instant.class);
        mvc.perform(post("/api/orders/" + orderId("a") + "/purchase")).andExpect(status().isOk())
                .andExpect(jsonPath("$.order.state").value("PURCHASED"))
                .andExpect(jsonPath("$.stocksSent").value(0));

        java.time.Instant second = jdbc.queryForObject(
                "SELECT purchased_at FROM source_order WHERE external_line_id='a'", java.time.Instant.class);
        org.junit.jupiter.api.Assertions.assertEquals(first, second);
    }

    @Test
    void failedStockUpdateOnPurchaseKeepsTheMarkAndReportsTheProblem() throws Exception {
        String s = supplier("7792021", 5);
        linked("R21", s);
        importOrders(line("a", "R21", Duration.ofMinutes(5), 2));
        doThrow(new SalesChannelException("Allegro chwilowo niedostępne (HTTP 503).", 503)).doNothing().when(channel)
                .updateQuantity(eq("R21"), org.mockito.ArgumentMatchers.anyInt());

        mvc.perform(post("/api/orders/" + orderId("a") + "/purchase")).andExpect(status().isOk())
                .andExpect(jsonPath("$.order.state").value("PURCHASED"))
                .andExpect(jsonPath("$.stocksSent").value(0))
                .andExpect(jsonPath("$.problems[0]").value(org.hamcrest.Matchers.containsString("503")));
        mvc.perform(get("/api/orders")).andExpect(jsonPath("$.orders[0].state").value("PURCHASED"));
    }
}
