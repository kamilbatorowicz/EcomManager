package pl.ecommanager.notifications.api;

import java.time.Instant;
import java.util.HashMap;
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
import org.springframework.web.bind.annotation.RestController;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.catalog.persistence.SupplierOfferRepository;
import pl.ecommanager.notifications.persistence.StockAlert;
import pl.ecommanager.notifications.service.NotificationException;
import pl.ecommanager.notifications.service.StockAlertService;

@RestController
@RequestMapping("/api/notifications")
class NotificationController {
    record AlertView(Long id, Long supplierOfferId, String title, String externalId, String level, int stock,
            Instant detectedAt, Instant notifiedAt, Instant resolvedAt, String lastError) {
    }

    record Overview(boolean enabled, String disabledReason, String recipient, int lowStockUnits,
            int riskDays,
            List<AlertView> open, List<AlertView> resolved) {
    }

    private final StockAlertService alerts;
    private final SupplierOfferRepository suppliers;

    NotificationController(StockAlertService alerts, SupplierOfferRepository suppliers) {
        this.alerts = alerts;
        this.suppliers = suppliers;
    }

    @GetMapping
    Overview overview() {
        List<StockAlert> open = alerts.openAlerts();
        List<StockAlert> resolved = alerts.recentlyResolved();
        Map<Long, SupplierOffer> offers = new HashMap<>();
        suppliers.findAllById(java.util.stream.Stream.concat(open.stream(), resolved.stream())
                .map(StockAlert::getSupplierOfferId).collect(java.util.stream.Collectors.toSet()))
                .forEach(o -> offers.put(o.getId(), o));
        var sender = alerts.sender();
        return new Overview(sender.enabled(), sender.disabledReason(), sender.recipientHint(),
                alerts.settings().lowStockUnits(), alerts.riskDays(), open.stream().map(a -> view(a, offers)).toList(),
                resolved.stream().map(a -> view(a, offers)).toList());
    }

    record SettingsRequest(Integer lowStockUnits, Integer riskDays) {
    }

    /** Zapisuje progi powiadomień (sztuki i dni zapasu); obowiązują od razu i po restarcie. */
    @PutMapping("/settings")
    Map<String, Integer> saveSettings(@RequestBody SettingsRequest request) {
        if (request == null || request.lowStockUnits() == null || request.riskDays() == null) {
            throw new IllegalArgumentException("Podaj próg sztuk i liczbę dni zapasu.");
        }
        alerts.updateSettings(request.lowStockUnits(), request.riskDays());
        return Map.of("lowStockUnits", alerts.settings().lowStockUnits(), "riskDays", alerts.riskDays());
    }

    /** Sprawdza stany od razu (poza synchronizacją) i wysyła zaległe powiadomienia. */
    @PostMapping("/check")
    StockAlertService.Result check() {
        return alerts.evaluate();
    }

    /** Wiadomość próbna: potwierdza, że poczta jest dobrze skonfigurowana. */
    @PostMapping("/test")
    Map<String, String> test() {
        alerts.sendTest();
        return Map.of("message", "Wysłano wiadomość próbną na adres " + alerts.sender().recipientHint() + ".");
    }

    private static AlertView view(StockAlert a, Map<Long, SupplierOffer> offers) {
        SupplierOffer offer = offers.get(a.getSupplierOfferId());
        return new AlertView(a.getId(), a.getSupplierOfferId(), offer == null ? null : offer.getTitle(),
                offer == null ? null : offer.getExternalId(), a.getLevel().name(), a.getStock(), a.getDetectedAt(),
                a.getNotifiedAt(), a.getResolvedAt(), a.getLastError());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> invalid(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Map<String, String>> notConfigured(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", e.getMessage()));
    }

    @ExceptionHandler(NotificationException.class)
    ResponseEntity<Map<String, String>> sendFailed(NotificationException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("message", e.getMessage()));
    }
}
