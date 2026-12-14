package pl.ecommanager.integrations.http;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongSupplier;

/**
 * Limit liczby zapytań do jednej integracji: w żadnym oknie czasowym nie wyjdzie więcej niż {@code maxRequests}
 * zapytań. Gdy limit jest wyczerpany, wywołanie czeka do chwili, aż najstarsze zapytanie opuści okno. Każda
 * integracja (Allegro, NBP) ma własny egzemplarz, więc ich budżety się nie mieszają.
 */
public class RateLimiter {
    @FunctionalInterface
    public interface Sleeper {
        void sleep(long nanos) throws InterruptedException;
    }

    private final int maxRequests;
    private final long windowNanos;
    private final LongSupplier nanoClock;
    private final Sleeper sleeper;
    private final Deque<Long> granted = new ArrayDeque<>();

    public RateLimiter(int maxRequests, Duration window) {
        this(maxRequests, window, System::nanoTime, nanos -> Thread.sleep(nanos / 1_000_000,
                (int) (nanos % 1_000_000)));
    }

    RateLimiter(int maxRequests, Duration window, LongSupplier nanoClock, Sleeper sleeper) {
        if (maxRequests < 1) {
            throw new IllegalArgumentException("Limit zapytań musi wynosić co najmniej 1.");
        }
        this.maxRequests = maxRequests;
        this.windowNanos = window.toNanos();
        this.nanoClock = nanoClock;
        this.sleeper = sleeper;
    }

    /** Zajmuje miejsce w limicie; w razie potrzeby czeka. Wywołania są obsługiwane po kolei. */
    public synchronized void acquire() throws InterruptedException {
        while (true) {
            long now = nanoClock.getAsLong();
            while (!granted.isEmpty() && now - granted.peekFirst() >= windowNanos) {
                granted.pollFirst();
            }
            if (granted.size() < maxRequests) {
                granted.addLast(now);
                return;
            }
            sleeper.sleep(granted.peekFirst() + windowNanos - now);
        }
    }
}
