package pl.ecommanager.integrations.shopify;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import pl.ecommanager.integrations.http.RateLimitInterceptor;
import pl.ecommanager.integrations.http.RateLimiter;

@Configuration
@EnableConfigurationProperties(ShopifyProperties.class)
class ShopifyConfiguration {
    @Bean
    ShopifyClient shopifyClient(RestClient.Builder builder, ShopifyProperties properties, Clock clock,
            ObjectMapper mapper, @Value("${shopify.rate-limit-per-second:2}") int perSecond) {
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(15));
        var limiter = new RateLimiter(perSecond, Duration.ofSeconds(1));
        return new ShopifyClient(builder.requestFactory(factory)
                .requestInterceptor(new RateLimitInterceptor(limiter)).build(), properties, clock, mapper);
    }
}
