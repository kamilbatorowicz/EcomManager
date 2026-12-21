package pl.ecommanager.jobs.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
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
    record StatusView(boolean enabled, boolean autoPush, int intervalMinutes, int intervalSeconds, boolean running,
            Instant lastRunAt) {
    }

    record SettingsBody(boolean enabled, boolean autoPush, Integer intervalSeconds) {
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
        if (body.intervalSeconds() != null) {
            settings.updateInterval(body.intervalSeconds());
        }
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

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> invalid(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message", e.getMessage()));
    }

    private StatusView view() {
        return new StatusView(settings.enabled(), settings.autoPush(), settings.intervalSeconds() / 60,
                settings.intervalSeconds(), service.isRunning(), settings.lastRunAt());
    }
}
