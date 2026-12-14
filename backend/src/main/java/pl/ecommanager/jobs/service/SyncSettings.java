package pl.ecommanager.jobs.service;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Ustawienia synchronizacji w tle. Zmiany z API obowiązują do restartu, potem wraca konfiguracja. */
@Component
public class SyncSettings {
    private volatile boolean enabled;
    private volatile boolean autoPush;
    public static final int MIN_INTERVAL_SECONDS = 10;
    public static final int MAX_INTERVAL_SECONDS = 86_400;

    private volatile int intervalSeconds;
    private volatile Instant lastRunAt;

    public SyncSettings(@Value("${sync.enabled:false}") boolean enabled,
            @Value("${sync.auto-push:false}") boolean autoPush,
            @Value("${sync.interval-minutes:30}") int intervalMinutes) {
        this.enabled = enabled;
        this.autoPush = autoPush;
        this.intervalSeconds = Math.max(1, intervalMinutes) * 60;
    }

    public boolean enabled() {
        return enabled;
    }

    public boolean autoPush() {
        return autoPush;
    }

    public int intervalSeconds() {
        return intervalSeconds;
    }

    /** Zmienia odstęp między przebiegami; poza dopuszczalnym zakresem rzuca IllegalArgumentException. */
    public void updateInterval(int seconds) {
        if (seconds < MIN_INTERVAL_SECONDS || seconds > MAX_INTERVAL_SECONDS) {
            throw new IllegalArgumentException("Odstęp synchronizacji musi mieścić się między "
                    + MIN_INTERVAL_SECONDS + " sekundami a dobą (" + MAX_INTERVAL_SECONDS + " s).");
        }
        this.intervalSeconds = seconds;
    }

    public Instant lastRunAt() {
        return lastRunAt;
    }

    public void update(boolean enabled, boolean autoPush) {
        this.enabled = enabled;
        this.autoPush = autoPush;
    }

    void markRun(Instant at) {
        this.lastRunAt = at;
    }
}
