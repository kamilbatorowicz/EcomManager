package pl.ecommanager.fx.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import pl.ecommanager.fx.client.NbpClient;
import pl.ecommanager.fx.service.FxService;
import pl.ecommanager.integrations.http.RateLimitInterceptor;
import pl.ecommanager.integrations.http.RateLimiter;

@Configuration
class FxConfiguration {
    @Bean
    NbpClient nbpClient(RestClient.Builder builder, @Value("${fx.nbp-url:https://api.nbp.pl/api}") String url,
            @Value("${fx.rate-limit-per-second:2}") int perSecond) {
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(10));
        var limiter = new RateLimiter(perSecond, Duration.ofSeconds(1));
        return new NbpClient(builder.requestFactory(factory).requestInterceptor(new RateLimitInterceptor(limiter))
                .build(), url);
    }

    /** Cykliczne odświeżanie kursów (po starcie i potem co kilka godzin); wyłączane przez fx.refresh.enabled. */
    @Component
    @ConditionalOnProperty(name = "fx.refresh.enabled", havingValue = "true")
    static class Refresher {
        private static final Logger log = LoggerFactory.getLogger(Refresher.class);
        private final FxService service;

        Refresher(FxService service) {
            this.service = service;
        }

        @Scheduled(initialDelayString = "${fx.refresh.initial-delay-ms:5000}",
                fixedDelayString = "${fx.refresh.delay-ms:21600000}")
        void refresh() {
            var result = service.refresh();
            result.errors().forEach(error -> log.warn("Kursy NBP: {}", error));
        }
    }
}
