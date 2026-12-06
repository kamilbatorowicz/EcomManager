package pl.ecommanager.jobs.service;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Ustawienia synchronizacji w tle. Zmiany z API obowiązują do restartu, potem wraca konfiguracja. */
@Component
public class SyncSettings {
    private volatile boolean enabled;
    private volatile boolean autoPush;
    private final int intervalMinutes;
    private volatile Instant lastRunAt;

    public SyncSettings(@Value("${sync.enabled:false}") boolean enabled,
            @Value("${sync.auto-push:false}") boolean autoPush,
            @Value("${sync.interval-minutes:30}") int intervalMinutes) {
        this.enabled = enabled;
        this.autoPush = autoPush;
        this.intervalMinutes = Math.max(1, intervalMinutes);
    }

    public boolean enabled() {
        return enabled;
    }

    public boolean autoPush() {
        return autoPush;
    }

    public int intervalMinutes() {
        return intervalMinutes;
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
