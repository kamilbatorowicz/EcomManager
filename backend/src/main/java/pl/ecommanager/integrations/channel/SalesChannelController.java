package pl.ecommanager.integrations.channel;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.catalog.service.ChannelOfferEnding;

/** Własne oferty w kanałach sprzedaży; kanał wskazuje segment adresu, np. „allegro”. */
@RestController
@RequestMapping("/api/sales-channels/{channel}")
class SalesChannelController {
    private final SalesChannels channels;
    private final ChannelOfferEnding ending;

    SalesChannelController(SalesChannels channels, ChannelOfferEnding ending) {
        this.channels = channels;
        this.ending = ending;
    }

    @GetMapping("/offers")
    ResponseEntity<List<ChannelOffer>> offers(@PathVariable("channel") String channel) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(channels.get(platform(channel)).listOffers());
    }

    /** Ręczne zakończenie oferty w kanale; nie wymaga, by oferta była powiązana. */
    @PostMapping("/offers/{externalId}/end")
    ResponseEntity<Void> end(@PathVariable("channel") String channel, @PathVariable("externalId") String externalId) {
        ending.end(platform(channel), externalId);
        return ResponseEntity.noContent().build();
    }

    private static Platform platform(String channel) {
        return Arrays.stream(Platform.values()).filter(p -> p.name().equalsIgnoreCase(channel)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Nieznany kanał sprzedaży."));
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
