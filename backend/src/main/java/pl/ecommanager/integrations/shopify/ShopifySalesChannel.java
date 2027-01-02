package pl.ecommanager.integrations.shopify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.integrations.channel.ChannelOffer;
import pl.ecommanager.integrations.channel.ChannelOrderLine;
import pl.ecommanager.integrations.channel.SaleLine;
import pl.ecommanager.integrations.channel.SalesChannel;
import pl.ecommanager.integrations.channel.SalesChannelException;
import pl.ecommanager.integrations.channel.OptionalChannel;

/**
 * Sklep Shopify jako kanał sprzedaży. Ofertą jest wariant produktu (numer wariantu to jej identyfikator).
 * Publikacja dotyczy w Shopify całego produktu, więc kończyć i wznawiać można tylko produkty z jednym wariantem.
 */
@Component
public class ShopifySalesChannel implements SalesChannel, OptionalChannel {
    private static final int MAX_OFFERS = 1000;
    private static final int MAX_ATTEMPTS = 3;
    private static final int MAX_ORDERS = 1000;
    /** Bez dodatkowej zgody (read_all_orders) Shopify pokazuje tylko zamówienia z tylu ostatnich dni. */
    private static final int HISTORY_DAYS = 60;

    private static final String LIST = """
            query($after: String) {
              shop { currencyCode }
              productVariants(first: 100, after: $after) {
                pageInfo { hasNextPage endCursor }
                nodes { id title price inventoryQuantity product { title status hasOnlyDefaultVariant } }
              }
            }""";
    private static final String VARIANT = """
            query($id: ID!) {
              productVariant(id: $id) {
                product { id variantsCount { count } }
                inventoryItem { id tracked inventoryLevels(first: 20) { nodes { location { id name } } } }
              }
            }""";
    private static final String PRICE = """
            mutation($productId: ID!, $variants: [ProductVariantsBulkInput!]!) {
              productVariantsBulkUpdate(productId: $productId, variants: $variants) {
                userErrors { field message }
              }
            }""";
    private static final String QUANTITY = """
            mutation($input: InventorySetQuantitiesInput!, $key: String!) {
              inventorySetQuantities(input: $input) @idempotent(key: $key) {
                userErrors { field message }
              }
            }""";
    private static final String STATUS = """
            mutation($product: ProductUpdateInput!) {
              productUpdate(product: $product) { userErrors { field message } }
            }""";

    // Małe strony, bo Shopify ogranicza koszt jednego zapytania.
    private static final String ORDERS = """
            query($after: String, $query: String!) {
              orders(first: 10, after: $after, query: $query, sortKey: CREATED_AT) {
                pageInfo { hasNextPage endCursor }
                nodes {
                  createdAt
                  cancelledAt
                  lineItems(first: 40) { pageInfo { hasNextPage } nodes { id currentQuantity variant { id } } }
                }
              }
            }""";

    public record Status(boolean configured, boolean connected, String shopName, String message) {
    }

    private final ShopifyClient client;
    private final ShopifyProperties properties;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final long retryDelayMs;

    public ShopifySalesChannel(ShopifyClient client, ShopifyProperties properties, ObjectMapper mapper, Clock clock,
            @Value("${shopify.retry-delay-ms:500}") long retryDelayMs) {
        this.client = client;
        this.properties = properties;
        this.mapper = mapper;
        this.clock = clock;
        this.retryDelayMs = retryDelayMs;
    }

    @Override
    public boolean configured() {
        return properties.configured();
    }

    @Override
    public Platform platform() {
        return Platform.SHOPIFY;
    }

    /** Czy sklep jest skonfigurowany i odpowiada. Nie rzuca wyjątków, bo to informacja dla panelu. */
    public Status status() {
        if (!properties.configured()) {
            return new Status(false, false, null,
                    "Uzupełnij SHOPIFY_STORE, SHOPIFY_CLIENT_ID i SHOPIFY_CLIENT_SECRET w .env i uruchom backend ponownie.");
        }
        try {
            String name = call("query { shop { name } }", mapper.createObjectNode()).path("shop").path("name")
                    .asText(properties.store());
            return new Status(true, true, name, null);
        } catch (SalesChannelException e) {
            return new Status(true, false, null, e.getMessage());
        }
    }

    @Override
    public List<ChannelOffer> listOffers() {
        List<ChannelOffer> result = new ArrayList<>();
        String after = null;
        do {
            ObjectNode variables = mapper.createObjectNode();
            variables.put("after", after);
            JsonNode data = call(LIST, variables);
            String currency = data.path("shop").path("currencyCode").asText(null);
            JsonNode page = data.path("productVariants");
            for (JsonNode node : page.path("nodes")) {
                result.add(toOffer(node, currency));
            }
            after = page.path("pageInfo").path("hasNextPage").asBoolean()
                    ? page.path("pageInfo").path("endCursor").asText() : null;
        } while (after != null && result.size() < MAX_OFFERS);
        return result;
    }

    @Override
    public void updatePrice(String externalId, BigDecimal price, String currency) {
        // Shopify przyjmuje cenę w walucie sklepu; waluta oferty pochodzi z tego samego sklepu.
        ObjectNode variables = mapper.createObjectNode();
        variables.put("productId", variant(externalId).path("product").path("id").asText());
        variables.putArray("variants").addObject().put("id", variantGid(externalId))
                .put("price", price.setScale(2, RoundingMode.HALF_UP).toPlainString());
        mutate(PRICE, variables, "productVariantsBulkUpdate", "Shopify odrzuciło zmianę ceny");
    }

    @Override
    public void updateQuantity(String externalId, int quantity) {
        JsonNode item = variant(externalId).path("inventoryItem");
        if (!item.path("tracked").asBoolean()) {
            throw new SalesChannelException(
                    "Produkt w Shopify nie śledzi zapasów. Włącz śledzenie ilości przy produkcie.", 422);
        }
        ObjectNode variables = mapper.createObjectNode();
        ObjectNode input = variables.putObject("input");
        input.put("name", "available").put("reason", "correction");
        ObjectNode line = input.putArray("quantities").addObject();
        line.put("inventoryItemId", item.path("id").asText());
        line.put("locationId", locationId(item.path("inventoryLevels").path("nodes")));
        line.put("quantity", quantity);
        // Aplikacja jest źródłem prawdy o stanie, więc nie porównujemy z poprzednią wartością.
        line.putNull("changeFromQuantity");
        // Ten sam klucz przy ponowieniach: Shopify nie wykona operacji dwa razy.
        variables.put("key", UUID.randomUUID().toString());
        mutate(QUANTITY, variables, "inventorySetQuantities", "Shopify odrzuciło zmianę stanu");
    }

    @Override
    public void endOffer(String externalId) {
        setProductStatus(externalId, "DRAFT");
    }

    @Override
    public void activateOffer(String externalId) {
        setProductStatus(externalId, "ACTIVE");
    }

    /**
     * Pozycje zamówień od podanego momentu. Anulowane zamówienia są pomijane, a ilość nie obejmuje sztuk usuniętych
     * i zwróconych. Zamówienia testowe też się liczą.
     */
    @Override
    public List<ChannelOrderLine> listOrders(Instant since) {
        List<ChannelOrderLine> result = new ArrayList<>();
        String after = null;
        int orders = 0;
        do {
            ObjectNode variables = mapper.createObjectNode();
            variables.put("after", after);
            variables.put("query", "created_at:>='" + since.truncatedTo(ChronoUnit.SECONDS) + "'");
            JsonNode page = call(ORDERS, variables).path("orders");
            for (JsonNode order : page.path("nodes")) {
                orders++;
                if (!order.hasNonNull("cancelledAt")) {
                    addLines(order, result);
                }
            }
            after = page.path("pageInfo").path("hasNextPage").asBoolean()
                    ? page.path("pageInfo").path("endCursor").asText() : null;
        } while (after != null && orders < MAX_ORDERS);
        if (after != null) {
            // Niepełna lista zwolniłaby rezerwacje zamówień, których nie doczytaliśmy.
            throw new SalesChannelException("Za dużo zamówień w Shopify na jeden import.", 422);
        }
        return result;
    }

    private void addLines(JsonNode order, List<ChannelOrderLine> result) {
        JsonNode items = order.path("lineItems");
        if (items.path("pageInfo").path("hasNextPage").asBoolean()) {
            throw new SalesChannelException("Zamówienie w Shopify ma więcej niż 40 pozycji.", 422);
        }
        Instant orderedAt = Instant.parse(order.path("createdAt").asText());
        for (JsonNode item : items.path("nodes")) {
            int quantity = item.path("currentQuantity").asInt(0);
            // Bez wariantu jest pozycja dodana ręcznie albo usunięty produkt.
            if (quantity < 1 || !item.path("variant").hasNonNull("id")) {
                continue;
            }
            result.add(new ChannelOrderLine("shopify:" + number(item.path("id").asText()),
                    number(item.path("variant").path("id").asText()), orderedAt, quantity));
        }
    }

    @Override
    public List<SaleLine> listSales(LocalDate from) {
        ZoneId zone = clock.getZone();
        if (from.isBefore(LocalDate.now(clock).minusDays(HISTORY_DAYS - 1L))) {
            throw new SalesChannelException(
                    "Shopify udostępnia zamówienia tylko z ostatnich " + HISTORY_DAYS + " dni.", 422);
        }
        return listOrders(from.atStartOfDay(zone).toInstant()).stream()
                .map(l -> new SaleLine(l.externalId(), l.orderedAt().atZone(zone).toLocalDate(), l.quantity()))
                .toList();
    }

    @Override
    public BigDecimal commissionFor(String externalId, BigDecimal price, String currency) {
        throw new IllegalStateException("Shopify nie podaje prowizji. Wpisz ją ręcznie w regule ceny.");
    }

    private void setProductStatus(String externalId, String status) {
        JsonNode product = variant(externalId).path("product");
        if (product.path("variantsCount").path("count").asInt(1) > 1) {
            throw new SalesChannelException("Produkt w Shopify ma kilka wariantów, więc nie można zmienić publikacji"
                    + " jednego z nich. Zrób to w panelu sklepu.", 422);
        }
        ObjectNode variables = mapper.createObjectNode();
        variables.putObject("product").put("id", product.path("id").asText()).put("status", status);
        mutate(STATUS, variables, "productUpdate", "Shopify odrzuciło zmianę publikacji produktu");
    }

    /** Lokalizacja, w której ustawiamy stan: wskazana w SHOPIFY_LOCATION albo jedyna przypisana do produktu. */
    private String locationId(JsonNode levels) {
        List<String> names = new ArrayList<>();
        for (JsonNode level : levels) {
            JsonNode location = level.path("location");
            if (location.path("name").asText().equalsIgnoreCase(properties.location())) {
                return location.path("id").asText();
            }
            names.add(location.path("name").asText());
        }
        if (properties.location().isEmpty() && levels.size() == 1) {
            return levels.get(0).path("location").path("id").asText();
        }
        throw new SalesChannelException(names.isEmpty()
                ? "Produkt w Shopify nie jest przypisany do żadnej lokalizacji magazynowej."
                : "Ustaw SHOPIFY_LOCATION w .env na jedną z lokalizacji produktu: " + String.join(", ", names) + ".",
                422);
    }

    private JsonNode variant(String externalId) {
        ObjectNode variables = mapper.createObjectNode();
        variables.put("id", variantGid(externalId));
        JsonNode variant = call(VARIANT, variables).path("productVariant");
        if (variant.isMissingNode() || variant.isNull()) {
            throw new SalesChannelException("Tego produktu nie ma już w sklepie Shopify.", 404);
        }
        return variant;
    }

    private static String variantGid(String externalId) {
        if (externalId == null || !externalId.matches("\\d+")) {
            throw new SalesChannelException("Nieprawidłowy numer wariantu Shopify: " + externalId + ".", 422);
        }
        return "gid://shopify/ProductVariant/" + externalId;
    }

    private ChannelOffer toOffer(JsonNode node, String currency) {
        JsonNode product = node.path("product");
        String title = product.path("title").asText();
        if (!product.path("hasOnlyDefaultVariant").asBoolean()) {
            title += " – " + node.path("title").asText();
        }
        return new ChannelOffer(number(node.path("id").asText()), title,
                node.hasNonNull("price") ? new BigDecimal(node.get("price").asText()) : null, currency,
                node.hasNonNull("inventoryQuantity") ? node.get("inventoryQuantity").asInt() : null,
                "ACTIVE".equals(product.path("status").asText()) ? "ACTIVE" : "INACTIVE");
    }

    /** Numer z globalnego identyfikatora, np. gid://shopify/ProductVariant/55 to 55. */
    private static String number(String gid) {
        return gid.substring(gid.lastIndexOf('/') + 1);
    }

    private void mutate(String query, ObjectNode variables, String field, String failure) {
        JsonNode error = call(query, variables).path(field).path("userErrors").path(0);
        if (!error.isMissingNode()) {
            throw new SalesChannelException(failure + ": " + error.path("message").asText() + ".", 422);
        }
    }

    /**
     * Zapytanie z ponowieniami przy limicie (429 albo THROTTLED), błędach 5xx i zerwanym połączeniu. Ponawianie jest
     * bezpieczne, bo wysyłamy konkretne wartości, a nie zmiany względne.
     */
    private JsonNode call(String query, ObjectNode variables) {
        if (!properties.configured()) {
            throw new SalesChannelException("Shopify nie jest skonfigurowane (SHOPIFY_* w .env).", null);
        }
        ObjectNode body = mapper.createObjectNode();
        body.put("query", query);
        body.set("variables", variables);
        for (int attempt = 1; ; attempt++) {
            SalesChannelException failure;
            try {
                ShopifyClient.Probe probe = client.graphql(body.toString());
                if (probe.status() == 200) {
                    JsonNode response = mapper.readTree(probe.body());
                    JsonNode error = response.path("errors").path(0);
                    if (error.isMissingNode()) {
                        return response.path("data");
                    }
                    String code = error.path("extensions").path("code").asText();
                    if (error.path("message").asText().contains("not approved to access")) {
                        throw new SalesChannelException("Shopify nie pozwala czytać zamówień. W Dev Dashboard włącz"
                                + " aplikacji dostęp do chronionych danych klientów (Settings, Access requests).", 403);
                    }
                    if (!"THROTTLED".equals(code)) {
                        throw new SalesChannelException("Shopify: " + error.path("message").asText() + ".",
                                "ACCESS_DENIED".equals(code) ? 403 : 422);
                    }
                    failure = new SalesChannelException("Shopify ogranicza liczbę zapytań. Spróbuj za chwilę.", 429);
                } else {
                    failure = new SalesChannelException("Shopify odrzuciło zapytanie (HTTP " + probe.status() + ").",
                            probe.status());
                    if (probe.status() != 429 && probe.status() < 500) {
                        throw failure;
                    }
                }
            } catch (SalesChannelException e) {
                throw e;
            } catch (Exception e) {
                failure = new SalesChannelException("Nie udało się połączyć z API Shopify.", null);
            }
            if (attempt >= MAX_ATTEMPTS) {
                throw failure;
            }
            pause(attempt);
        }
    }

    private void pause(int attempt) {
        if (retryDelayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(retryDelayMs * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SalesChannelException("Przerwano wysyłkę do Shopify.", null);
        }
    }
}
