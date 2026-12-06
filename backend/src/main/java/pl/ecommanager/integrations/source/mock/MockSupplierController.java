package pl.ecommanager.integrations.source.mock;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lokalne sterowanie symulowanym dostawcą (zmiana ceny, stanu, usunięcie oferty, 429). Tylko przy SUPPLIER_MOCK=true. */
@RestController
@ConditionalOnProperty(name = "supplier.mock", havingValue = "true")
@RequestMapping("/api/dev/mock-supplier")
class MockSupplierController {
    private final MockSupplierSource source;
    private final MockSupplierState state;

    MockSupplierController(MockSupplierSource source, MockSupplierState state) {
        this.source = source;
        this.state = state;
    }

    /** price: nowa cena; priceChangePercent: zmiana względem bieżącej ceny (np. 10 lub -20). */
    record Simulation(BigDecimal price, BigDecimal priceChangePercent, Integer quantity,
            Integer handlingTimeDays, MockSupplierState.Mode mode, String currency) {
    }

    @GetMapping("/{externalId}")
    ResponseEntity<?> show(@PathVariable String externalId) {
        return validId(externalId) ? ResponseEntity.ok(describe(externalId)) : invalid();
    }

    @PostMapping(value = "/{externalId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> simulate(@PathVariable String externalId, @RequestBody Simulation request) {
        if (!validId(externalId)) {
            return invalid();
        }
        BigDecimal price = request.price();
        if (price == null && request.priceChangePercent() != null) {
            if (request.priceChangePercent().compareTo(BigDecimal.valueOf(-100)) <= 0) {
                return ResponseEntity.badRequest().body(Map.of("message", "Zmiana ceny musi być większa niż -100%."));
            }
            BigDecimal factor = BigDecimal.ONE.add(request.priceChangePercent().movePointLeft(2));
            price = source.snapshot(externalId).price().multiply(factor).setScale(2, RoundingMode.HALF_UP);
        }
        if (price != null && price.signum() <= 0) {
            return ResponseEntity.badRequest().body(Map.of("message", "Cena musi być dodatnia."));
        }
        if (request.quantity() != null && request.quantity() < 0) {
            return ResponseEntity.badRequest().body(Map.of("message", "Stan nie może być ujemny."));
        }
        if (request.handlingTimeDays() != null && request.handlingTimeDays() < 0) {
            return ResponseEntity.badRequest().body(Map.of("message", "Czas realizacji nie może być ujemny."));
        }
        String currency = request.currency() == null ? null : request.currency().trim().toUpperCase();
        if (currency != null && !currency.matches("[A-Z]{3}")) {
            return ResponseEntity.badRequest().body(Map.of("message", "Waluta musi mieć 3 litery, np. EUR."));
        }
        state.update(externalId, price, request.quantity(), request.handlingTimeDays(), request.mode(), currency);
        return ResponseEntity.ok(describe(externalId));
    }

    @DeleteMapping("/{externalId}")
    ResponseEntity<?> reset(@PathVariable String externalId) {
        if (!validId(externalId)) {
            return invalid();
        }
        state.reset(externalId);
        return ResponseEntity.ok(describe(externalId));
    }

    private Map<String, Object> describe(String externalId) {
        var offer = source.snapshot(externalId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("externalId", externalId);
        body.put("simulated", true);
        body.put("mode", state.get(externalId).mode());
        body.put("title", offer.title());
        body.put("price", offer.price());
        body.put("currency", offer.currency());
        body.put("quantity", offer.quantity());
        body.put("available", offer.available());
        body.put("handlingTimeDays", offer.handlingTimeDays());
        return body;
    }

    private boolean validId(String externalId) {
        return externalId.matches("\\d{6,18}");
    }

    private ResponseEntity<Map<String, String>> invalid() {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("message", "Identyfikator oferty musi być liczbą (6-18 cyfr)."));
    }
}
