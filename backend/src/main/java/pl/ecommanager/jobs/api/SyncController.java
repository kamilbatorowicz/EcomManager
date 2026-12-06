package pl.ecommanager.jobs.api;

import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.ecommanager.jobs.persistence.SyncExecution;
import pl.ecommanager.jobs.service.SyncService;
import pl.ecommanager.jobs.service.SyncSettings;

/** Synchronizacja w tle: ustawienia, ręczne uruchomienie i historia przebiegów. */
@RestController
@RequestMapping("/api/sync")
class SyncController {
    record StatusView(boolean enabled, boolean autoPush, int intervalMinutes, boolean running, Instant lastRunAt) {
    }

    record SettingsBody(boolean enabled, boolean autoPush) {
    }

    record ExecutionView(Long id, String status, Instant startedAt, Instant finishedAt, String message) {
        static ExecutionView of(SyncExecution e) {
            return new ExecutionView(e.getId(), e.getStatus().name(), e.getStartedAt(), e.getFinishedAt(),
                    e.getMessage());
        }
    }

    private final SyncService service;
    private final SyncSettings settings;

    SyncController(SyncService service, SyncSettings settings) {
        this.service = service;
        this.settings = settings;
    }

    @GetMapping
    StatusView status() {
        return view();
    }

    @PutMapping
    StatusView update(@RequestBody SettingsBody body) {
        settings.update(body.enabled(), body.autoPush());
        return view();
    }

    /** push: wymusza wysyłkę (true) albo jej brak (false); bez parametru działa ustawienie autoPush. */
    @PostMapping("/run")
    SyncService.Result run(@RequestParam(required = false) Boolean push) {
        return service.run(push);
    }

    @GetMapping("/executions")
    List<ExecutionView> executions() {
        return service.recent().stream().map(ExecutionView::of).toList();
    }

    private StatusView view() {
        return new StatusView(settings.enabled(), settings.autoPush(), settings.intervalMinutes(), service.isRunning(),
                settings.lastRunAt());
    }
}
