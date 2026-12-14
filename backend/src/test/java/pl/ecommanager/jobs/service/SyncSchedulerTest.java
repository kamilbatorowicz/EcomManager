package pl.ecommanager.jobs.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class SyncSchedulerTest {
    private final SyncService service = mock(SyncService.class);

    private SyncScheduler scheduler(SyncSettings settings) {
        return new SyncScheduler(service, settings);
    }

    @Test
    void runsWhenIntervalInSecondsHasPassed() {
        var settings = new SyncSettings(true, false, 30);
        settings.updateInterval(10);
        settings.markRun(Instant.now().minusSeconds(11));

        scheduler(settings).tick();

        verify(service).run(null);
    }

    @Test
    void waitsUntilIntervalHasPassed() {
        var settings = new SyncSettings(true, false, 30);
        settings.updateInterval(10);
        settings.markRun(Instant.now().minusSeconds(4));

        scheduler(settings).tick();

        verify(service, never()).run(null);
    }

    @Test
    void doesNothingWhenDisabled() {
        var settings = new SyncSettings(false, false, 30);
        settings.updateInterval(10);

        scheduler(settings).tick();

        verify(service, never()).run(null);
    }

    @Test
    void runsFirstTimeImmediately() {
        var settings = new SyncSettings(true, false, 30);

        scheduler(settings).tick();

        verify(service).run(null);
    }
}
