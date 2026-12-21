package pl.ecommanager.integrations.allegro.config;

import pl.ecommanager.integrations.allegro.client.AllegroClient;

import pl.ecommanager.integrations.http.RateLimitInterceptor;
import pl.ecommanager.integrations.http.RateLimiter;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(AllegroProperties.class)
class AllegroConfiguration {
    @Bean
    AllegroClient allegroClient(RestClient.Builder builder, AllegroProperties properties,
            @Value("${allegro.rate-limit-per-second:10}") int perSecond) {
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(15));
        var limiter = new RateLimiter(perSecond, Duration.ofSeconds(1));
        return new AllegroClient(builder.requestFactory(factory).requestInterceptor(new RateLimitInterceptor(limiter))
                .build(), properties);
    }
}
