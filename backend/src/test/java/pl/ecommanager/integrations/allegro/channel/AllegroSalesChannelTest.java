package pl.ecommanager.integrations.allegro.channel;

import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.integrations.allegro.client.AllegroClient;
import pl.ecommanager.integrations.allegro.persistence.AllegroConnection;
import pl.ecommanager.integrations.allegro.persistence.AllegroConnectionRepository;
import pl.ecommanager.integrations.allegro.security.TokenCipher;
import pl.ecommanager.integrations.channel.SalesChannelException;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:allegrosaleschannel;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "allegro.retry-delay-ms=0"
})
@AutoConfigureMockMvc
class AllegroSalesChannelTest {
    @Autowired MockMvc mvc;
    @Autowired AllegroConnectionRepository repository;
    @Autowired TokenCipher cipher;
    @MockitoBean AllegroClient client;
    @Autowired AllegroSalesChannel channel;

    @BeforeEach
    void connect() {
        var connection = new AllegroConnection();
        connection.setId(1L);
        connection.setAccessToken(cipher.encrypt("access"));
        connection.setRefreshToken(cipher.encrypt("refresh"));
        connection.setExpiresAt(Instant.now().plusSeconds(3600));
        repository.saveAndFlush(connection);
    }

    @Test
    void mapsOwnOffers() throws Exception {
        String body = "{\"offers\":[{\"id\":\"111\",\"name\":\"Poziomica\",\"sellingMode\":{\"price\":{\"amount\":\"129.99\","
                + "\"currency\":\"PLN\"}},\"stock\":{\"available\":7},\"publication\":{\"status\":\"ACTIVE\"}},"
                + "{\"id\":\"222\",\"name\":\"Bez ceny\",\"publication\":{\"status\":\"INACTIVE\"}}],\"count\":2,\"totalCount\":2}";
        when(client.get(eq("access"), eq("/sale/offers"), anyMap())).thenReturn(new AllegroClient.Probe(200, body));

        mvc.perform(get("/api/sales-channels/allegro/offers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].externalId").value("111"))
                .andExpect(jsonPath("$[0].price").value(129.99))
                .andExpect(jsonPath("$[0].currency").value("PLN"))
                .andExpect(jsonPath("$[0].quantity").value(7))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[1].price").doesNotExist())
                .andExpect(jsonPath("$[1].quantity").doesNotExist());
    }

    @Test
    void readsNextPageWhenFirstIsFull() throws Exception {
        StringBuilder first = new StringBuilder("{\"offers\":[");
        for (int i = 0; i < 100; i++) {
            first.append(i == 0 ? "" : ",").append("{\"id\":\"").append(i).append("\",\"name\":\"x\"}");
        }
        first.append("]}");
        when(client.get(eq("access"), eq("/sale/offers"), org.mockito.ArgumentMatchers.argThat(
                q -> "0".equals(q.get("offset"))))).thenReturn(new AllegroClient.Probe(200, first.toString()));
        when(client.get(eq("access"), eq("/sale/offers"), org.mockito.ArgumentMatchers.argThat(
                q -> "100".equals(q.get("offset")))))
                .thenReturn(new AllegroClient.Probe(200, "{\"offers\":[{\"id\":\"999\",\"name\":\"ostatnia\"}]}"));

        mvc.perform(get("/api/sales-channels/allegro/offers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(101))
                .andExpect(jsonPath("$[100].externalId").value("999"));
    }

    @Test
    void reportsAllegroErrorsAndMissingToken() throws Exception {
        when(client.get(eq("access"), eq("/sale/offers"), anyMap()))
                .thenReturn(new AllegroClient.Probe(403, "{\"errors\":[{\"code\":\"AccessDenied\"}]}"));
        mvc.perform(get("/api/sales-channels/allegro/offers")).andExpect(status().isConflict());

        when(client.get(eq("access"), eq("/sale/offers"), anyMap()))
                .thenReturn(new AllegroClient.Probe(500, "oops"));
        mvc.perform(get("/api/sales-channels/allegro/offers")).andExpect(status().isBadGateway());

        var connection = repository.findById(1L).orElseThrow();
        connection.setAccessToken(null);
        repository.saveAndFlush(connection);
        mvc.perform(get("/api/sales-channels/allegro/offers")).andExpect(status().isConflict());
    }

    @Test
    void sendsPriceAndStockToAllegro() {
        when(client.patch(eq("access"), eq("/sale/product-offers/111"), anyString()))
                .thenReturn(new AllegroClient.Probe(202, "{}"));

        channel.updatePrice("111", new java.math.BigDecimal("129.90"), "PLN");
        channel.updateQuantity("111", 4);

        verify(client).patch("access", "/sale/product-offers/111",
                "{\"sellingMode\":{\"price\":{\"amount\":\"129.90\",\"currency\":\"PLN\"}}}");
        verify(client).patch("access", "/sale/product-offers/111", "{\"stock\":{\"available\":4}}");
    }

    @Test
    void reportsRejectedWrites() {
        when(client.patch(eq("access"), anyString(), anyString()))
                .thenReturn(new AllegroClient.Probe(422,
                        "{\"errors\":[{\"userMessage\":\"Cena jest za niska\"}]}"));

        var e = org.junit.jupiter.api.Assertions.assertThrows(SalesChannelException.class,
                () -> channel.updatePrice("111", new java.math.BigDecimal("1.00"), "PLN"));

        org.assertj.core.api.Assertions.assertThat(e.httpStatus()).isEqualTo(422);
        org.assertj.core.api.Assertions.assertThat(e.getMessage()).contains("Cena jest za niska");
    }

    @Test
    void reportsUnreachableAllegroOnWrite() {
        when(client.patch(eq("access"), anyString(), anyString())).thenThrow(new RuntimeException("timeout"));

        var e = org.junit.jupiter.api.Assertions.assertThrows(SalesChannelException.class,
                () -> channel.updateQuantity("111", 1));

        org.assertj.core.api.Assertions.assertThat(e.httpStatus()).isNull();
    }

    @Test
    void retriesRateLimitedWritesAndSucceeds() {
        when(client.patch(eq("access"), eq("/sale/product-offers/111"), anyString()))
                .thenReturn(new AllegroClient.Probe(429, "{}"))
                .thenReturn(new AllegroClient.Probe(429, "{}"))
                .thenReturn(new AllegroClient.Probe(202, "{}"));

        channel.updateQuantity("111", 2);

        verify(client, org.mockito.Mockito.times(3)).patch(eq("access"), eq("/sale/product-offers/111"), anyString());
    }

    @Test
    void givesUpAfterThreeRateLimitedAttempts() {
        when(client.patch(eq("access"), anyString(), anyString())).thenReturn(new AllegroClient.Probe(429, "{}"));

        var e = org.junit.jupiter.api.Assertions.assertThrows(SalesChannelException.class,
                () -> channel.updateQuantity("111", 2));

        org.assertj.core.api.Assertions.assertThat(e.httpStatus()).isEqualTo(429);
        org.assertj.core.api.Assertions.assertThat(e.getMessage()).contains("limit");
        verify(client, org.mockito.Mockito.times(3)).patch(eq("access"), anyString(), anyString());
    }

    @Test
    void retriesAfterTimeoutButNotAfterValidationError() {
        when(client.patch(eq("access"), eq("/sale/product-offers/111"), anyString()))
                .thenThrow(new RuntimeException("timeout"))
                .thenReturn(new AllegroClient.Probe(200, "{}"));
        channel.updatePrice("111", new java.math.BigDecimal("10.00"), "PLN");
        verify(client, org.mockito.Mockito.times(2)).patch(eq("access"), eq("/sale/product-offers/111"), anyString());

        when(client.patch(eq("access"), eq("/sale/product-offers/222"), anyString()))
                .thenReturn(new AllegroClient.Probe(422, "{}"));
        org.junit.jupiter.api.Assertions.assertThrows(SalesChannelException.class,
                () -> channel.updatePrice("222", new java.math.BigDecimal("10.00"), "PLN"));
        verify(client, org.mockito.Mockito.times(1)).patch(eq("access"), eq("/sale/product-offers/222"), anyString());
    }

    private static final String PRODUCT_OFFER = "{\"id\":\"111\",\"category\":{\"id\":\"42\"},"
            + "\"parameters\":[{\"id\":\"74\",\"valuesIds\":[],\"values\":[\"2015\"],\"rangeValue\":null}],"
            + "\"sellingMode\":{\"format\":\"BUY_NOW\",\"price\":{\"amount\":\"200.00\",\"currency\":\"PLN\"}}}";

    @Test
    void sumsCommissionsFromFeePreview() {
        when(client.get(eq("access"), eq("/sale/product-offers/111"), anyMap()))
                .thenReturn(new AllegroClient.Probe(200, PRODUCT_OFFER));
        when(client.post(eq("access"), eq("/pricing/offer-fee-preview"), anyString())).thenReturn(new AllegroClient.Probe(200,
                "{\"commissions\":[{\"type\":\"commissionFee\",\"fee\":{\"amount\":\"15.72\",\"currency\":\"PLN\"}},"
                + "{\"type\":\"commissionFeatureFee\",\"fee\":{\"amount\":1.00,\"currency\":\"PLN\"}}],\"quotes\":[]}"));

        var fee = channel.commissionFor("111", new java.math.BigDecimal("157.15"), "PLN");

        org.assertj.core.api.Assertions.assertThat(fee).isEqualByComparingTo("16.72");
        var body = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client).post(eq("access"), eq("/pricing/offer-fee-preview"), body.capture());
        org.assertj.core.api.Assertions.assertThat(body.getValue())
                .contains("\"category\":{\"id\":\"42\"}")
                .contains("\"amount\":\"157.15\"")
                .contains("\"currency\":\"PLN\"")
                .contains("\"values\":[\"2015\"]");
    }

    @Test
    void feePreviewRejectionBecomesChannelException() {
        when(client.get(eq("access"), eq("/sale/product-offers/111"), anyMap()))
                .thenReturn(new AllegroClient.Probe(200, PRODUCT_OFFER));
        when(client.post(eq("access"), eq("/pricing/offer-fee-preview"), anyString())).thenReturn(new AllegroClient.Probe(422,
                "{\"errors\":[{\"userMessage\":\"Nieprawidłowa kategoria\"}]}"));

        var thrown = org.assertj.core.api.Assertions.catchThrowableOfType(SalesChannelException.class,
                () -> channel.commissionFor("111", new java.math.BigDecimal("157.15"), "PLN"));

        org.assertj.core.api.Assertions.assertThat(thrown.httpStatus()).isEqualTo(422);
        org.assertj.core.api.Assertions.assertThat(thrown.getMessage()).contains("Nieprawidłowa kategoria");
    }

    @Test
    void feePreviewWithoutCommissionIsAnError() {
        when(client.get(eq("access"), eq("/sale/product-offers/111"), anyMap()))
                .thenReturn(new AllegroClient.Probe(200, PRODUCT_OFFER));
        when(client.post(eq("access"), eq("/pricing/offer-fee-preview"), anyString()))
                .thenReturn(new AllegroClient.Probe(200, "{\"commissions\":[],\"quotes\":[]}"));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> channel.commissionFor("111", new java.math.BigDecimal("157.15"), "PLN"))
                .isInstanceOf(SalesChannelException.class).hasMessageContaining("prowizj");
    }

    @Test
    void endsOfferWithPublicationCommand() {
        when(client.put(eq("access"), org.mockito.ArgumentMatchers.startsWith("/sale/offer-publication-commands/"),
                anyString())).thenReturn(new AllegroClient.Probe(201, "{}"));

        channel.endOffer("111");

        var path = org.mockito.ArgumentCaptor.forClass(String.class);
        var body = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client).put(eq("access"), path.capture(), body.capture());
        org.assertj.core.api.Assertions.assertThat(path.getValue()).matches("/sale/offer-publication-commands/[0-9a-f-]{36}");
        org.assertj.core.api.Assertions.assertThat(body.getValue())
                .contains("\"action\":\"END\"").contains("\"id\":\"111\"").contains("CONTAINS_OFFERS");
    }

    @Test
    void activatesOfferWithPublicationCommand() {
        when(client.put(eq("access"), org.mockito.ArgumentMatchers.startsWith("/sale/offer-publication-commands/"),
                anyString())).thenReturn(new AllegroClient.Probe(201, "{}"));

        channel.activateOffer("222");

        var body = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client).put(eq("access"), anyString(), body.capture());
        org.assertj.core.api.Assertions.assertThat(body.getValue())
                .contains("\"action\":\"ACTIVATE\"").contains("\"id\":\"222\"");
    }

    @Test
    void publicationCommandRejectionBecomesChannelException() {
        when(client.put(eq("access"), anyString(), anyString())).thenReturn(new AllegroClient.Probe(422,
                "{\"errors\":[{\"userMessage\":\"Oferta jest już zakończona\"}]}"));

        var thrown = org.assertj.core.api.Assertions.catchThrowableOfType(SalesChannelException.class,
                () -> channel.endOffer("111"));

        org.assertj.core.api.Assertions.assertThat(thrown.httpStatus()).isEqualTo(422);
        org.assertj.core.api.Assertions.assertThat(thrown.getMessage()).contains("Oferta jest już zakończona");
    }

    @Test
    void publicationCommandRetriesOnRateLimit() {
        when(client.put(eq("access"), anyString(), anyString()))
                .thenReturn(new AllegroClient.Probe(429, "{}"))
                .thenReturn(new AllegroClient.Probe(201, "{}"));

        channel.endOffer("111");

        verify(client, org.mockito.Mockito.times(2)).put(eq("access"), anyString(), anyString());
    }

    private static String form(String status, String offerId, int quantity, String boughtAt) {
        return "{\"status\":\"" + status + "\",\"lineItems\":[{\"offer\":{\"id\":\"" + offerId + "\"},\"quantity\":"
                + quantity + ",\"boughtAt\":\"" + boughtAt + "\"}]}";
    }

    @Test
    void mapsSalesFromOrdersAndSkipsCancelled() {
        String body = "{\"checkoutForms\":[" + form("READY_FOR_PROCESSING", "111", 2, "2026-12-10T10:15:00.000Z") + ","
                + form("CANCELLED", "111", 5, "2026-12-10T11:00:00.000Z") + ","
                + form("FILLED_IN", "222", 1, "2026-12-11T09:00:00.000Z") + "]}";
        when(client.get(eq("access"), eq("/order/checkout-forms"), anyMap())).thenReturn(new AllegroClient.Probe(200, body));

        var sales = channel.listSales(java.time.LocalDate.of(2026, 12, 1));

        org.assertj.core.api.Assertions.assertThat(sales).containsExactly(
                new pl.ecommanager.integrations.channel.SaleLine("111", java.time.LocalDate.of(2026, 12, 10), 2),
                new pl.ecommanager.integrations.channel.SaleLine("222", java.time.LocalDate.of(2026, 12, 11), 1));
    }

    @Test
    void assignsLateEveningOrdersToThePolishDay() {
        // 23:30 UTC to już 00:30 następnego dnia w Polsce
        String body = "{\"checkoutForms\":[" + form("BOUGHT", "111", 1, "2026-12-10T23:30:00.000Z") + "]}";
        when(client.get(eq("access"), eq("/order/checkout-forms"), anyMap())).thenReturn(new AllegroClient.Probe(200, body));

        var sales = channel.listSales(java.time.LocalDate.of(2026, 12, 1));

        org.assertj.core.api.Assertions.assertThat(sales.get(0).day()).isEqualTo(java.time.LocalDate.of(2026, 12, 11));
    }

    @Test
    void readsNextPageOfOrdersAndSendsDateFilter() {
        StringBuilder first = new StringBuilder("{\"checkoutForms\":[");
        for (int i = 0; i < 100; i++) {
            first.append(i == 0 ? "" : ",").append(form("BOUGHT", "111", 1, "2026-12-10T10:00:00.000Z"));
        }
        first.append("]}");
        String second = "{\"checkoutForms\":[" + form("BOUGHT", "222", 3, "2026-12-10T12:00:00.000Z") + "]}";
        when(client.get(eq("access"), eq("/order/checkout-forms"), org.mockito.ArgumentMatchers.argThat(
                (java.util.Map<String, String> q) -> q != null && "0".equals(q.get("offset")))))
                .thenReturn(new AllegroClient.Probe(200, first.toString()));
        when(client.get(eq("access"), eq("/order/checkout-forms"), org.mockito.ArgumentMatchers.argThat(
                (java.util.Map<String, String> q) -> q != null && "100".equals(q.get("offset")))))
                .thenReturn(new AllegroClient.Probe(200, second));

        var sales = channel.listSales(java.time.LocalDate.of(2026, 12, 1));

        org.assertj.core.api.Assertions.assertThat(sales).hasSize(101);
        org.mockito.Mockito.verify(client, org.mockito.Mockito.times(2)).get(eq("access"), eq("/order/checkout-forms"), org.mockito.ArgumentMatchers.argThat(
                (java.util.Map<String, String> q) -> q != null && q.get("lineItems.boughtAt.gte") != null
                        && q.get("lineItems.boughtAt.gte").startsWith("2026-11-30T23:00:00")));
    }

    @Test
    void orderReadRejectionBecomesChannelException() {
        when(client.get(eq("access"), eq("/order/checkout-forms"), anyMap())).thenReturn(new AllegroClient.Probe(403, "{}"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> channel.listSales(java.time.LocalDate.of(2026, 12, 1)))
                .isInstanceOf(SalesChannelException.class).hasMessageContaining("zamówień");
    }

    @Test
    void ordersCarryLineIdAndExactPurchaseInstant() {
        String body = "{\"checkoutForms\":[{\"id\":\"form-1\",\"status\":\"READY_FOR_PROCESSING\",\"lineItems\":["
                + "{\"id\":\"line-A\",\"offer\":{\"id\":\"111\"},\"quantity\":2,\"boughtAt\":\"2026-12-10T10:15:00.000Z\"},"
                + "{\"offer\":{\"id\":\"222\"},\"quantity\":1,\"boughtAt\":\"2026-12-10T10:16:00.000Z\"}]},"
                + "{\"id\":\"form-2\",\"status\":\"CANCELLED\",\"lineItems\":[{\"id\":\"line-C\",\"offer\":{\"id\":\"111\"},"
                + "\"quantity\":9,\"boughtAt\":\"2026-12-10T11:00:00.000Z\"}]}]}";
        when(client.get(eq("access"), eq("/order/checkout-forms"), anyMap())).thenReturn(new AllegroClient.Probe(200, body));

        var orders = channel.listOrders(Instant.parse("2026-12-09T00:00:00Z"));

        org.assertj.core.api.Assertions.assertThat(orders).containsExactly(
                new pl.ecommanager.integrations.channel.ChannelOrderLine("line-A", "111",
                        Instant.parse("2026-12-10T10:15:00Z"), 2),
                new pl.ecommanager.integrations.channel.ChannelOrderLine("form-1:222:2", "222",
                        Instant.parse("2026-12-10T10:16:00Z"), 1));
    }

    @Test
    void ordersBeforeTheRequestedMomentAreIgnored() {
        String body = "{\"checkoutForms\":[" + form("BOUGHT", "111", 1, "2026-12-10T10:00:00.000Z") + ","
                + form("BOUGHT", "111", 1, "2026-12-10T14:00:00.000Z") + "]}";
        when(client.get(eq("access"), eq("/order/checkout-forms"), anyMap())).thenReturn(new AllegroClient.Probe(200, body));

        var orders = channel.listOrders(Instant.parse("2026-12-10T12:00:00Z"));

        org.assertj.core.api.Assertions.assertThat(orders).hasSize(1);
        org.assertj.core.api.Assertions.assertThat(orders.get(0).orderedAt()).isEqualTo(Instant.parse("2026-12-10T14:00:00Z"));
    }
}
