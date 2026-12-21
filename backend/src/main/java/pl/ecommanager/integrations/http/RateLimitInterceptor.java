package pl.ecommanager.integrations.http;

import java.io.IOException;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/** Podpina limiter pod klienta HTTP: każde zapytanie najpierw zajmuje miejsce w limicie integracji. */
public class RateLimitInterceptor implements ClientHttpRequestInterceptor {
    private final RateLimiter limiter;

    public RateLimitInterceptor(RateLimiter limiter) {
        this.limiter = limiter;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        try {
            limiter.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Przerwano oczekiwanie na limit zapytań.", e);
        }
        return execution.execute(request, body);
    }
}
