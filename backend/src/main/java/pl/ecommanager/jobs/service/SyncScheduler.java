package pl.ecommanager.jobs.service;

import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Co kilka sekund sprawdza, czy synchronizacja jest włączona i czy minął interwał od ostatniego przebiegu. */
@Component
@ConditionalOnProperty(name = "sync.scheduler.enabled", havingValue = "true")
class SyncScheduler {
    private static final Logger log = LoggerFactory.getLogger(SyncScheduler.class);
    private final SyncService service;
    private final SyncSettings settings;

    SyncScheduler(SyncService service, SyncSettings settings) {
        this.service = service;
        this.settings = settings;
    }

    @Scheduled(initialDelayString = "${sync.tick-ms:5000}", fixedDelayString = "${sync.tick-ms:5000}")
    void tick() {
        if (!settings.enabled()) {
            return;
        }
        Instant last = settings.lastRunAt();
        if (last != null && Duration.between(last, Instant.now()).compareTo(Duration.ofSeconds(settings.intervalSeconds())) < 0) {
            return;
        }
        try {
            var result = service.run(null);
            log.info("Synchronizacja: {}", result.message());
        } catch (RuntimeException e) {
            log.warn("Synchronizacja nie powiodła się: {}", e.getMessage());
        }
    }
}
