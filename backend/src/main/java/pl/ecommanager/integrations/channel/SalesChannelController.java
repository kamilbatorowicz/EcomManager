package pl.ecommanager.integrations.channel;

import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.ecommanager.integrations.allegro.channel.AllegroSalesChannel;

/** Własne oferty w kanałach sprzedaży (na razie Allegro Sandbox). */
@RestController
@RequestMapping("/api/sales-channels/allegro")
class SalesChannelController {
    private final AllegroSalesChannel channel;

    SalesChannelController(AllegroSalesChannel channel) {
        this.channel = channel;
    }

    @GetMapping("/offers")
    ResponseEntity<List<ChannelOffer>> offers() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(channel.listOffers());
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Map<String, String>> notConnected(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", e.getMessage()));
    }

    @ExceptionHandler(SalesChannelException.class)
    ResponseEntity<Map<String, String>> channelError(SalesChannelException e) {
        HttpStatus status = e.httpStatus() != null && (e.httpStatus() == 401 || e.httpStatus() == 403)
                ? HttpStatus.CONFLICT : HttpStatus.BAD_GATEWAY;
        return ResponseEntity.status(status).body(Map.of("message", e.getMessage()));
    }
}
