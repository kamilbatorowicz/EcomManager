package pl.ecommanager.integrations.shopify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ShopifyClientTest {
    private static final String TOKEN_URL = "https://shop.myshopify.com/admin/oauth/access_token";
    private static final String API_URL = "https://shop.myshopify.com/admin/api/2026-10/graphql.json";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final ShopifyClient client = new ShopifyClient(builder.build(),
            new ShopifyProperties("shop", "id", "secret", "", ""),
            Clock.fixed(Instant.parse("2027-01-02T10:00:00Z"), ZoneOffset.UTC), new ObjectMapper());

    private void expectToken(String token) {
        server.expect(once(), requestTo(TOKEN_URL)).andRespond(withSuccess(
                "{\"access_token\":\"" + token + "\",\"expires_in\":86399}", MediaType.APPLICATION_JSON));
    }

    private void expectCall(String token) {
        server.expect(once(), requestTo(API_URL)).andExpect(header("X-Shopify-Access-Token", token))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
    }

    @Test
    void reusesTokenBetweenCalls() {
        expectToken("t1");
        expectCall("t1");
        expectCall("t1");

        client.graphql("{}");
        assertThat(client.graphql("{}").status()).isEqualTo(200);
        server.verify();
    }

    @Test
    void fetchesNewTokenAfterUnauthorized() {
        expectToken("old");
        server.expect(once(), requestTo(API_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        expectToken("new");
        expectCall("new");

        assertThat(client.graphql("{}").status()).isEqualTo(200);
        server.verify();
    }
}
