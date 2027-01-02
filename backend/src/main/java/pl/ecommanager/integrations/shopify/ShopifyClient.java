package pl.ecommanager.integrations.shopify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import pl.ecommanager.integrations.channel.SalesChannelException;

/**
 * GraphQL Admin API jednego sklepu. Token dostajemy za Client ID i Client Secret (client credentials grant),
 * działa 24 godziny; trzymamy go w pamięci i pobieramy nowy przed wygaśnięciem albo po odpowiedzi 401.
 */
public class ShopifyClient {
    private static final Duration MARGIN = Duration.ofMinutes(5);

    private final RestClient client;
    private final ShopifyProperties properties;
    private final Clock clock;
    private final ObjectMapper mapper;
    private String token;
    private Instant validUntil = Instant.MIN;

    public ShopifyClient(RestClient client, ShopifyProperties properties, Clock clock, ObjectMapper mapper) {
        this.client = client;
        this.properties = properties;
        this.clock = clock;
        this.mapper = mapper;
    }

    public record Probe(int status, String body) {
    }

    /** Wysyła zapytanie GraphQL; odpowiedzi błędów są zwracane, a nie rzucane. */
    public Probe graphql(String jsonBody) {
        Probe probe = post(accessToken(), jsonBody);
        if (probe.status() == 401) {
            forgetToken();
            probe = post(accessToken(), jsonBody);
        }
        return probe;
    }

    private Probe post(String accessToken, String jsonBody) {
        return client.post()
                .uri("https://" + properties.store() + "/admin/api/" + properties.apiVersion() + "/graphql.json")
                .header("X-Shopify-Access-Token", accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(jsonBody)
                .exchange((request, response) -> new Probe(response.getStatusCode().value(),
                        new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }

    private synchronized void forgetToken() {
        token = null;
    }

    private synchronized String accessToken() {
        if (token != null && clock.instant().isBefore(validUntil)) {
            return token;
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        Probe probe = client.post().uri("https://" + properties.store() + "/admin/oauth/access_token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .exchange((request, response) -> new Probe(response.getStatusCode().value(),
                        new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
        if (probe.status() != 200) {
            // Treści odpowiedzi nie pokazujemy: dotyczy danych logowania.
            throw new SalesChannelException("Shopify odrzuciło dane aplikacji (HTTP " + probe.status()
                    + "). Sprawdź SHOPIFY_* w .env i czy aplikacja jest zainstalowana w sklepie.",
                    probe.status() >= 500 ? probe.status() : 401);
        }
        JsonNode body;
        try {
            body = mapper.readTree(probe.body());
        } catch (Exception e) {
            throw new SalesChannelException("Nieprawidłowa odpowiedź autoryzacji Shopify.", null);
        }
        String value = body.path("access_token").asText("");
        if (value.isBlank()) {
            throw new SalesChannelException("Nieprawidłowa odpowiedź autoryzacji Shopify.", null);
        }
        token = value;
        validUntil = clock.instant().plusSeconds(body.path("expires_in").asLong(86399)).minus(MARGIN);
        return token;
    }
}
