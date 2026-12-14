package pl.ecommanager.catalog.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.ecommanager.catalog.persistence.OfferObservation;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.catalog.service.RefreshOutcome;
import pl.ecommanager.catalog.service.SupplierOfferNotFoundException;
import pl.ecommanager.catalog.service.SupplierOfferDeletion;
import pl.ecommanager.catalog.service.SupplierOfferInUseException;
import pl.ecommanager.catalog.service.SupplierOfferService;
import pl.ecommanager.integrations.source.InvalidSourceUrlException;
import pl.ecommanager.integrations.source.OfferNotFoundException;
import pl.ecommanager.integrations.source.SourceTemporaryException;

@RestController
@RequestMapping("/api/supplier-offers")
class SupplierOfferController {
    record RegisterRequest(String url) {
    }

    record ObservationView(Long id, Instant observedAt, String status, BigDecimal price, String currency,
            Boolean available, Integer quantity, Integer handlingTimeDays, String errorMessage) {
        static ObservationView of(OfferObservation o) {
            return o == null ? null : new ObservationView(o.getId(), o.getObservedAt(), o.getStatus().name(),
                    o.getPrice(), o.getCurrency(), o.getAvailable(), o.getQuantity(), o.getHandlingTimeDays(), o.getErrorMessage());
        }
    }

    record OfferView(Long id, String platform, String externalId, String url, String title, String sellerId,
            String currency, String status, Instant lastObservedAt, boolean simulated, ObservationView latest) {
        static OfferView of(SupplierOffer o, OfferObservation latest) {
            return new OfferView(o.getId(), o.getPlatform().name(), o.getExternalId(), o.getUrl(), o.getTitle(),
                    o.getSellerId(), o.getCurrency(), o.getStatus().name(), o.getLastObservedAt(),
                    o.getPlatform().name().endsWith("_SIMULATED"), ObservationView.of(latest));
        }
    }

    record RefreshView(RefreshOutcome outcome, OfferView offer) {
    }

    private final SupplierOfferService service;
    private final SupplierOfferDeletion deletion;

    SupplierOfferController(SupplierOfferService service, SupplierOfferDeletion deletion) {
        this.service = service;
        this.deletion = deletion;
    }

    @PostMapping
    ResponseEntity<OfferView> register(@RequestBody RegisterRequest request) {
        var result = service.register(request.url());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(OfferView.of(result.offer(), result.observation()));
    }

    @GetMapping
    List<OfferView> list() {
        return service.list().stream().map(o -> OfferView.of(o, service.latest(o.getId()))).toList();
    }

    @GetMapping("/{id}")
    OfferView get(@PathVariable Long id) {
        return OfferView.of(service.get(id), service.latest(id));
    }

    @GetMapping("/{id}/observations")
    List<ObservationView> observations(@PathVariable Long id) {
        return service.history(id).stream().map(ObservationView::of).toList();
    }

    /** Usuwa ofertę źródłową razem z historią odczytów; nie usunie oferty, której coś używa. */
    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable Long id) {
        deletion.delete(id);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(SupplierOfferInUseException.class)
    ResponseEntity<Map<String, String>> inUse(SupplierOfferInUseException e) {
        return error(HttpStatus.CONFLICT, e.getMessage());
    }

    @PostMapping("/{id}/refresh")
    RefreshView refresh(@PathVariable Long id) {
        var r = service.refresh(id);
        return new RefreshView(r.outcome(), OfferView.of(r.offer(), r.latest()));
    }

    @ExceptionHandler(InvalidSourceUrlException.class)
    ResponseEntity<Map<String, String>> invalid(InvalidSourceUrlException e) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(OfferNotFoundException.class)
    ResponseEntity<Map<String, String>> missing(OfferNotFoundException e) {
        return error(HttpStatus.UNPROCESSABLE_ENTITY, "Oferta nie istnieje u dostawcy.");
    }

    @ExceptionHandler(SourceTemporaryException.class)
    ResponseEntity<Map<String, String>> temporary(SourceTemporaryException e) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "Źródło chwilowo niedostępne. Spróbuj ponownie później.");
    }

    @ExceptionHandler({ IllegalStateException.class, DataIntegrityViolationException.class })
    ResponseEntity<Map<String, String>> conflict(Exception e) {
        return error(HttpStatus.CONFLICT, e instanceof IllegalStateException ? e.getMessage()
                : "Taka oferta jest już zarejestrowana.");
    }

    @ExceptionHandler(SupplierOfferNotFoundException.class)
    ResponseEntity<Map<String, String>> unknown(SupplierOfferNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, e.getMessage());
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message));
    }
}
