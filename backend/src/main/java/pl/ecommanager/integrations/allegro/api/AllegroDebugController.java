package pl.ecommanager.integrations.allegro.api;

import pl.ecommanager.integrations.allegro.client.AllegroClient;
import pl.ecommanager.integrations.allegro.persistence.AllegroRole;
import pl.ecommanager.integrations.allegro.service.AllegroService;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lokalne narzędzie diagnostyczne do sprawdzania, co API Allegro zwraca dla zapisanego tokenu.
 * Włączane wyłącznie przez ALLEGRO_DEBUG=true; wywołuje tylko stałe zasoby GET i nie zwraca tokenów.
 */
@RestController
@ConditionalOnProperty(name = "allegro.debug", havingValue = "true")
@RequestMapping("/api/integrations/allegro/debug")
class AllegroDebugController {
    private final AllegroClient client;
    private final AllegroService service;
    private final ObjectMapper mapper;

    AllegroDebugController(AllegroClient client, AllegroService service, ObjectMapper mapper) {
        this.client = client;
        this.service = service;
        this.mapper = mapper;
    }

    /** Wyszukiwanie ofert (GET /offers/listing); wymagana fraza albo sellerId. */
    @GetMapping("/listing")
    ResponseEntity<Map<String, Object>> listing(@RequestParam(required = false) String phrase,
            @RequestParam(required = false) String sellerId, @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "SALES") AllegroRole role) {
        Map<String, String> query = new LinkedHashMap<>();
        if (phrase != null && !phrase.isBlank()) {
            query.put("phrase", phrase);
        }
        if (sellerId != null && !sellerId.isBlank()) {
            query.put("seller.id", sellerId);
        }
        query.put("limit", String.valueOf(Math.max(1, Math.min(limit, 50))));
        return call(role, "/offers/listing", query);
    }

    /** Pobranie oferty po ID: source=public (/offers/{id}) albo own (/sale/product-offers/{id}, tylko własne). */
    @GetMapping("/offer")
    ResponseEntity<Map<String, Object>> offer(@RequestParam String id,
            @RequestParam(defaultValue = "public") String source,
            @RequestParam(defaultValue = "SALES") AllegroRole role) {
        if (!id.matches("\\d{1,20}")) {
            return ResponseEntity.badRequest().body(Map.of("message", "Identyfikator oferty musi być liczbą."));
        }
        String path = "own".equals(source) ? "/sale/product-offers/" + id : "/offers/" + id;
        return call(role, path, Map.of());
    }

    /** Lista własnych ofert konta o danej roli (GET /sale/offers, zakres sale:offers:read). */
    @GetMapping("/offers")
    ResponseEntity<Map<String, Object>> ownOffers(@RequestParam(defaultValue = "SALES") AllegroRole role,
            @RequestParam(defaultValue = "20") int limit, @RequestParam(defaultValue = "0") int offset) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("limit", String.valueOf(Math.max(1, Math.min(limit, 100))));
        query.put("offset", String.valueOf(Math.max(0, offset)));
        return call(role, "/sale/offers", query);
    }

    private ResponseEntity<Map<String, Object>> call(AllegroRole role, String path, Map<String, String> query) {
        try {
            AllegroClient.Probe probe = client.get(service.accessToken(role), path, query);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("role", role);
            body.put("request", path + (query.isEmpty() ? "" : " " + query));
            body.put("status", probe.status());
            body.put("response", parse(probe.body()));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", exception.getMessage()));
        } catch (RuntimeException exception) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of("message", "Nie udało się połączyć z API Allegro."));
        }
    }

    private Object parse(String body) {
        try {
            return mapper.readTree(body);
        } catch (Exception exception) {
            return body;
        }
    }
}
