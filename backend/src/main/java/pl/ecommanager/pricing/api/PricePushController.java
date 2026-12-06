package pl.ecommanager.pricing.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.ecommanager.catalog.service.SalesOfferNotFoundException;
import pl.ecommanager.integrations.channel.SalesChannelException;
import pl.ecommanager.pricing.persistence.PricePush;
import pl.ecommanager.pricing.service.PricePushService;

/** Wysyłka wyliczonej ceny do kanału sprzedaży i historia wysyłek. */
@RestController
class PricePushController {
    record PushView(Long id, BigDecimal previousPrice, BigDecimal price, String currency, String status,
            String error, Instant createdAt) {
        static PushView of(PricePush p) {
            return new PushView(p.getId(), p.getPreviousPrice(), p.getPrice(), p.getCurrency(), p.getStatus(),
                    p.getError(), p.getCreatedAt());
        }
    }

    private final PricePushService service;

    PricePushController(PricePushService service) {
        this.service = service;
    }

    @PostMapping("/api/sales-offers/{salesOfferId}/push-price")
    PushView push(@PathVariable Long salesOfferId) {
        return PushView.of(service.pushPrice(salesOfferId));
    }

    @GetMapping("/api/sales-offers/{salesOfferId}/price-pushes")
    List<PushView> history(@PathVariable Long salesOfferId) {
        return service.history(salesOfferId).stream().map(PushView::of).toList();
    }

    @ExceptionHandler(SalesOfferNotFoundException.class)
    ResponseEntity<Map<String, String>> unknown(SalesOfferNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Map<String, String>> conflict(IllegalStateException e) {
        return error(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(SalesChannelException.class)
    ResponseEntity<Map<String, String>> channelError(SalesChannelException e) {
        boolean auth = e.httpStatus() != null && (e.httpStatus() == 401 || e.httpStatus() == 403);
        return error(auth ? HttpStatus.CONFLICT : HttpStatus.BAD_GATEWAY, e.getMessage());
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message));
    }
}
