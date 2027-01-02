package pl.ecommanager.integrations.shopify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.ecommanager.integrations.channel.ChannelOffer;
import pl.ecommanager.integrations.channel.ChannelOrderLine;
import pl.ecommanager.integrations.channel.SaleLine;
import pl.ecommanager.integrations.channel.SalesChannelException;

class ShopifySalesChannelTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"),
            ZoneId.of("Europe/Warsaw"));

    private final ShopifyClient client = mock(ShopifyClient.class);

    private ShopifySalesChannel channel(String location) {
        return new ShopifySalesChannel(client, new ShopifyProperties("shop", "id", "secret", "", location),
                new ObjectMapper(), CLOCK, 0);
    }

    private static ShopifyClient.Probe ok(String json) {
        return new ShopifyClient.Probe(200, json);
    }

    private static ShopifyClient.Probe variant(String... locations) {
        var nodes = new StringBuilder();
        for (String name : locations) {
            nodes.append(nodes.isEmpty() ? "" : ",")
                    .append("{\"location\":{\"id\":\"gid://shopify/Location/" + name + "\",\"name\":\"" + name
                            + "\"}}");
        }
        return ok("{\"data\":{\"productVariant\":{\"product\":{\"id\":\"gid://shopify/Product/1\","
                + "\"variantsCount\":{\"count\":1}},\"inventoryItem\":{\"id\":\"gid://shopify/InventoryItem/2\","
                + "\"tracked\":true,\"inventoryLevels\":{\"nodes\":[" + nodes + "]}}}}}");
    }

    @Test
    void listsVariantsAsOffers() {
        when(client.graphql(anyString())).thenReturn(ok("""
                {"data":{"shop":{"currencyCode":"PLN"},"productVariants":{
                 "pageInfo":{"hasNextPage":false},
                 "nodes":[{"id":"gid://shopify/ProductVariant/55","title":"Default Title","price":"149.99",
                  "inventoryQuantity":10,
                  "product":{"title":"Latarka","status":"DRAFT","hasOnlyDefaultVariant":true}}]}}}"""));

        assertThat(channel("").listOffers()).containsExactly(
                new ChannelOffer("55", "Latarka", new BigDecimal("149.99"), "PLN", 10, "INACTIVE"));
    }

    @Test
    void setsQuantityInConfiguredLocation() {
        when(client.graphql(anyString())).thenReturn(variant("A", "B"),
                ok("{\"data\":{\"inventorySetQuantities\":{\"userErrors\":[]}}}"));

        channel("B").updateQuantity("55", 7);

        var sent = ArgumentCaptor.forClass(String.class);
        verify(client, times(2)).graphql(sent.capture());
        assertThat(sent.getValue()).contains("gid://shopify/Location/B", "\"quantity\":7",
                "\"changeFromQuantity\":null", "@idempotent");
    }

    @Test
    void asksForLocationWhenProductHasSeveral() {
        when(client.graphql(anyString())).thenReturn(variant("A", "B"));

        assertThatThrownBy(() -> channel("").updateQuantity("55", 7))
                .isInstanceOf(SalesChannelException.class).hasMessageContaining("SHOPIFY_LOCATION");
    }

    @Test
    void reportsUserErrors() {
        when(client.graphql(anyString())).thenReturn(variant("A"), ok(
                "{\"data\":{\"productVariantsBulkUpdate\":{\"userErrors\":[{\"message\":\"Zła cena\"}]}}}"));

        assertThatThrownBy(() -> channel("").updatePrice("55", new BigDecimal("1"), "PLN"))
                .isInstanceOf(SalesChannelException.class).hasMessageContaining("Zła cena");
    }

    @Test
    void retriesWhenThrottled() {
        when(client.graphql(anyString())).thenReturn(
                ok("{\"errors\":[{\"message\":\"Throttled\",\"extensions\":{\"code\":\"THROTTLED\"}}]}"),
                ok("{\"data\":{\"shop\":{\"name\":\"BatoryShop\"}}}"));

        assertThat(channel("").status().shopName()).isEqualTo("BatoryShop");
        verify(client, times(2)).graphql(anyString());
    }

    @Test
    void doesNotCallShopifyWhenNotConfigured() {
        var channel = new ShopifySalesChannel(client, new ShopifyProperties("", "", "", "", ""), new ObjectMapper(),
                CLOCK, 0);

        assertThat(channel.status().configured()).isFalse();
        assertThatThrownBy(channel::listOffers).isInstanceOf(SalesChannelException.class);
        verifyNoInteractions(client);
    }

    private static final String ORDERS = """
            {"data":{"orders":{"pageInfo":{"hasNextPage":false},"nodes":[
              {"createdAt":"2027-01-01T23:30:00Z","cancelledAt":null,"lineItems":{"pageInfo":{"hasNextPage":false},
               "nodes":[{"id":"gid://shopify/LineItem/7","currentQuantity":2,
                         "variant":{"id":"gid://shopify/ProductVariant/55"}},
                        {"id":"gid://shopify/LineItem/8","currentQuantity":0,
                         "variant":{"id":"gid://shopify/ProductVariant/55"}},
                        {"id":"gid://shopify/LineItem/9","currentQuantity":1,"variant":null}]}},
              {"createdAt":"2027-01-01T10:00:00Z","cancelledAt":"2027-01-01T11:00:00Z",
               "lineItems":{"pageInfo":{"hasNextPage":false},"nodes":[
                 {"id":"gid://shopify/LineItem/10","currentQuantity":1,
                  "variant":{"id":"gid://shopify/ProductVariant/55"}}]}}
            ]}}}""";

    @Test
    void readsOrderLinesWithoutCancelledAndRemoved() {
        when(client.graphql(anyString())).thenReturn(ok(ORDERS));

        assertThat(channel("").listOrders(Instant.parse("2027-01-01T00:00:00Z"))).containsExactly(
                new ChannelOrderLine("shopify:7", "55", Instant.parse("2027-01-01T23:30:00Z"), 2));
    }

    @Test
    void countsSaleOnPolishDay() {
        when(client.graphql(anyString())).thenReturn(ok(ORDERS));

        assertThat(channel("").listSales(LocalDate.of(2027, 1, 1)))
                .containsExactly(new SaleLine("55", LocalDate.of(2027, 1, 2), 2));
    }

    @Test
    void refusesSalesOlderThanShopifyShows() {
        assertThatThrownBy(() -> channel("").listSales(LocalDate.of(2026, 10, 1)))
                .isInstanceOf(SalesChannelException.class).hasMessageContaining("60 dni");
        verifyNoInteractions(client);
    }

    @Test
    void explainsMissingCustomerDataAccess() {
        when(client.graphql(anyString())).thenReturn(ok(
                "{\"errors\":[{\"message\":\"This app is not approved to access the Order object.\"}]}"));

        assertThatThrownBy(() -> channel("").listOrders(Instant.parse("2027-01-01T00:00:00Z")))
                .isInstanceOf(SalesChannelException.class).hasMessageContaining("chronionych danych");
    }
}
