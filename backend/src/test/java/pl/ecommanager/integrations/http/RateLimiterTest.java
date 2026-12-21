package pl.ecommanager.integrations.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;

class RateLimiterTest {
    /** Zegar i "spanie" na sztucznym czasie, żeby test nie czekał naprawdę. */
    private static class FakeTime {
        long nowNanos = 0;
        final List<Long> sleptMillis = new ArrayList<>();

        long now() {
            return nowNanos;
        }

        void sleep(long nanos) {
            sleptMillis.add(nanos / 1_000_000);
            nowNanos += nanos;
        }
    }

    private final FakeTime time = new FakeTime();

    private RateLimiter limiter(int perWindow) {
        return new RateLimiter(perWindow, Duration.ofSeconds(1), time::now, time::sleep);
    }

    @Test
    void allowsBurstUpToTheLimitWithoutWaiting() throws Exception {
        var limiter = limiter(3);
        for (int i = 0; i < 3; i++) {
            limiter.acquire();
        }
        assertThat(time.sleptMillis).isEmpty();
    }

    @Test
    void waitsUntilOldestRequestLeavesTheWindow() throws Exception {
        var limiter = limiter(2);
        limiter.acquire(); // t = 0
        time.nowNanos = 300_000_000L;
        limiter.acquire(); // t = 300 ms
        limiter.acquire(); // limit wyczerpany: czekamy do 1000 ms

        assertThat(time.sleptMillis).containsExactly(700L);
        assertThat(time.nowNanos).isEqualTo(1_000_000_000L);
    }

    @Test
    void neverAllowsMoreThanLimitInAnyWindow() throws Exception {
        var limiter = limiter(2);
        List<Long> granted = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            limiter.acquire();
            granted.add(time.nowNanos / 1_000_000);
        }
        for (int i = 2; i < granted.size(); i++) {
            assertThat(granted.get(i) - granted.get(i - 2)).isGreaterThanOrEqualTo(1000L);
        }
    }

    @Test
    void limitersOfDifferentIntegrationsDoNotShareBudget() throws Exception {
        var allegro = limiter(1);
        var nbp = limiter(1);
        allegro.acquire();
        nbp.acquire();
        assertThat(time.sleptMillis).isEmpty();
        allegro.acquire();
        assertThat(time.sleptMillis).hasSize(1);
    }

    @Test
    void rejectsNonPositiveLimit() {
        assertThatThrownBy(() -> limiter(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void interceptorTakesASlotBeforeEveryRequest() throws Exception {
        var limiter = limiter(1);
        var interceptor = new RateLimitInterceptor(limiter);
        var calls = new AtomicInteger();
        ClientHttpRequestExecution execution = (request, body) -> {
            calls.incrementAndGet();
            return new MockClientHttpResponse(new byte[0], 200);
        };
        var request = new MockClientHttpRequest(HttpMethod.GET, java.net.URI.create("https://example.test/x"));

        try (ClientHttpResponse first = interceptor.intercept(request, new byte[0], execution);
                ClientHttpResponse second = interceptor.intercept(request, new byte[0], execution)) {
            assertThat(first.getStatusCode().value()).isEqualTo(200);
            assertThat(second.getStatusCode().value()).isEqualTo(200);
        }

        assertThat(calls.get()).isEqualTo(2);
        assertThat(time.sleptMillis).containsExactly(1000L);
    }

    @Test
    void interruptedWaitBecomesIoExceptionAndKeepsInterruptFlag() {
        var limiter = new RateLimiter(1, Duration.ofSeconds(1), time::now, nanos -> {
            throw new InterruptedException();
        });
        var interceptor = new RateLimitInterceptor(limiter);
        var request = new MockClientHttpRequest(HttpMethod.GET, java.net.URI.create("https://example.test/x"));

        try {
            limiter.acquire();
            assertThatThrownBy(() -> interceptor.intercept(request, new byte[0], (r, b) -> {
                throw new AssertionError("żądanie nie powinno wyjść");
            })).isInstanceOf(IOException.class).hasMessageContaining("limit");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        } finally {
            Thread.interrupted(); // sprzątamy flagę, żeby nie psuć kolejnych testów
        }
    }
}
