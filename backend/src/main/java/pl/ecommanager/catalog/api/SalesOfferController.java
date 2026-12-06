package pl.ecommanager.catalog.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.StockPush;
import pl.ecommanager.catalog.service.ChannelOfferNotFoundException;
import pl.ecommanager.catalog.service.SalesOfferNotFoundException;
import pl.ecommanager.catalog.service.SalesOfferService;
import pl.ecommanager.catalog.service.StockPushService;
import pl.ecommanager.catalog.service.SupplierOfferNotFoundException;
import pl.ecommanager.integrations.channel.SalesChannelException;

@RestController
@RequestMapping("/api/sales-offers")
class SalesOfferController {
    record LinkRequest(Long supplierOfferId, String externalId) {
    }

    record SalesOfferView(Long id, String channel, String externalId, String title, String currency, String status,
            BigDecimal lastPrice, Integer lastQuantity, Long supplierOfferId, String supplierTitle) {
        static SalesOfferView of(SalesOffer o) {
            var supplier = o.getSupplierOffer();
            return new SalesOfferView(o.getId(), o.getChannel().name(), o.getExternalId(), o.getTitle(),
                    o.getCurrency(), o.getStatus().name(), o.getLastPrice(), o.getLastQuantity(),
                    supplier == null ? null : supplier.getId(), supplier == null ? null : supplier.getTitle());
        }
    }

    record StockPushView(Long id, Integer previousQuantity, int quantity, String status, String error,
            Instant createdAt) {
        static StockPushView of(StockPush p) {
            return new StockPushView(p.getId(), p.getPreviousQuantity(), p.getQuantity(), p.getStatus(),
                    p.getError(), p.getCreatedAt());
        }
    }

    private final SalesOfferService service;
    private final StockPushService stock;

    SalesOfferController(SalesOfferService service, StockPushService stock) {
        this.service = service;
        this.stock = stock;
    }

    /** Wysyła do kanału stan magazynowy z ostatniego odczytu oferty źródłowej. */
    @PostMapping("/{id}/push-quantity")
    StockPushView pushQuantity(@PathVariable Long id) {
        return StockPushView.of(stock.pushQuantity(id));
    }

    @GetMapping("/{id}/stock-pushes")
    List<StockPushView> stockPushes(@PathVariable Long id) {
        return stock.history(id).stream().map(StockPushView::of).toList();
    }

    @PostMapping
    ResponseEntity<SalesOfferView> link(@RequestBody LinkRequest request) {
        if (request.supplierOfferId() == null) {
            throw new IllegalArgumentException("Wskaż ofertę źródłową.");
        }
        var result = service.link(request.supplierOfferId(), request.externalId());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(SalesOfferView.of(result.offer()));
    }

    @GetMapping
    List<SalesOfferView> list() {
        return service.list().stream().map(SalesOfferView::of).toList();
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> unlink(@PathVariable Long id) {
        service.unlink(id);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> invalid(IllegalArgumentException e) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler({ SupplierOfferNotFoundException.class, SalesOfferNotFoundException.class })
    ResponseEntity<Map<String, String>> unknown(RuntimeException e) {
        return error(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(ChannelOfferNotFoundException.class)
    ResponseEntity<Map<String, String>> missing(ChannelOfferNotFoundException e) {
        return error(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
    }

    @ExceptionHandler({ IllegalStateException.class, DataIntegrityViolationException.class })
    ResponseEntity<Map<String, String>> conflict(Exception e) {
        return error(HttpStatus.CONFLICT, e instanceof IllegalStateException ? e.getMessage()
                : "Ta oferta jest już powiązana.");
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
