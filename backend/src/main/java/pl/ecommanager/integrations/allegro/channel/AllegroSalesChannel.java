package pl.ecommanager.integrations.allegro.channel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.integrations.allegro.client.AllegroClient;
import pl.ecommanager.integrations.allegro.persistence.AllegroRole;
import pl.ecommanager.integrations.allegro.service.AllegroService;
import pl.ecommanager.integrations.channel.ChannelOffer;
import pl.ecommanager.integrations.channel.SalesChannel;
import pl.ecommanager.integrations.channel.SalesChannelException;

/** Kanał sprzedaży Allegro Sandbox: konto o roli SALES. */
@Component
public class AllegroSalesChannel implements SalesChannel {
    private static final int PAGE_SIZE = 100;
    private static final int MAX_OFFERS = 1000;
    private static final int MAX_ATTEMPTS = 3;

    private final AllegroClient client;
    private final AllegroService service;
    private final ObjectMapper mapper;
    private final long retryDelayMs;

    public AllegroSalesChannel(AllegroClient client, AllegroService service, ObjectMapper mapper,
            @Value("${allegro.retry-delay-ms:500}") long retryDelayMs) {
        this.client = client;
        this.service = service;
        this.mapper = mapper;
        this.retryDelayMs = retryDelayMs;
    }

    @Override
    public Platform platform() {
        return Platform.ALLEGRO;
    }

    /** Własne oferty konta SALES (GET /sale/offers, strona po stronie, maksymalnie 1000). */
    @Override
    public List<ChannelOffer> listOffers() {
        String token = service.accessToken(AllegroRole.SALES);
        List<ChannelOffer> result = new ArrayList<>();
        int offset = 0;
        while (offset < MAX_OFFERS) {
            Map<String, String> query = new LinkedHashMap<>();
            query.put("limit", String.valueOf(PAGE_SIZE));
            query.put("offset", String.valueOf(offset));
            AllegroClient.Probe probe;
            try {
                probe = client.get(token, "/sale/offers", query);
            } catch (RuntimeException e) {
                throw new SalesChannelException("Nie udało się połączyć z API Allegro.", null);
            }
            if (probe.status() != 200) {
                throw new SalesChannelException("Allegro odrzuciło odczyt ofert (HTTP " + probe.status() + ").",
                        probe.status());
            }
            JsonNode offers = parse(probe.body()).path("offers");
            for (JsonNode node : offers) {
                result.add(toOffer(node));
            }
            if (offers.size() < PAGE_SIZE) {
                break;
            }
            offset += PAGE_SIZE;
        }
        return result;
    }

    /** Zmiana ceny oferty (PATCH /sale/product-offers/{id}). */
    @Override
    public void updatePrice(String externalId, BigDecimal price, String currency) {
        ObjectNode amount = mapper.createObjectNode();
        amount.put("amount", price.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
        amount.put("currency", currency);
        ObjectNode body = mapper.createObjectNode();
        body.putObject("sellingMode").set("price", amount);
        patch(externalId, body);
    }

    /** Zmiana stanu magazynowego oferty. */
    @Override
    public void updateQuantity(String externalId, int quantity) {
        ObjectNode body = mapper.createObjectNode();
        body.putObject("stock").put("available", quantity);
        patch(externalId, body);
    }

    /**
     * PATCH z ponowieniami: przy 429, 502-504 i błędach połączenia próbujemy do trzech razy, z rosnącą przerwą.
     * Ponawianie jest bezpieczne, bo wysyłamy konkretną wartość (cena albo stan), a nie zmianę względną.
     * Błędy walidacji (4xx poza 429) nie są ponawiane.
     */
    private void patch(String externalId, ObjectNode body) {
        String token = service.accessToken(AllegroRole.SALES);
        for (int attempt = 1; ; attempt++) {
            AllegroClient.Probe probe;
            try {
                probe = client.patch(token, "/sale/product-offers/" + externalId, body.toString());
            } catch (RuntimeException e) {
                if (attempt < MAX_ATTEMPTS) {
                    pause(attempt);
                    continue;
                }
                throw new SalesChannelException("Nie udało się połączyć z API Allegro.", null);
            }
            int status = probe.status();
            if (status == 200 || status == 202) {
                return;
            }
            boolean retryable = status == 429 || status == 502 || status == 503 || status == 504;
            if (retryable && attempt < MAX_ATTEMPTS) {
                pause(attempt);
                continue;
            }
            if (status == 429) {
                throw new SalesChannelException(
                        "Allegro ogranicza liczbę zapytań (limit, HTTP 429). Spróbuj ponownie za chwilę.", 429);
            }
            throw new SalesChannelException("Allegro odrzuciło zmianę oferty (HTTP " + status + ")"
                    + errorDetail(probe.body()) + ".", status);
        }
    }

    private void pause(int attempt) {
        if (retryDelayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(retryDelayMs * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SalesChannelException("Przerwano wysyłkę do Allegro.", null);
        }
    }

    private String errorDetail(String body) {
        try {
            JsonNode first = mapper.readTree(body).path("errors").path(0);
            String text = first.path("userMessage").asText(first.path("message").asText(""));
            return text.isBlank() ? "" : ": " + text;
        } catch (Exception e) {
            return "";
        }
    }

    private ChannelOffer toOffer(JsonNode node) {
        JsonNode price = node.path("sellingMode").path("price");
        BigDecimal amount = price.hasNonNull("amount") ? new BigDecimal(price.get("amount").asText()) : null;
        Integer quantity = node.path("stock").hasNonNull("available") ? node.path("stock").get("available").asInt()
                : null;
        return new ChannelOffer(node.path("id").asText(), node.path("name").asText(null), amount,
                price.path("currency").asText(null), quantity, node.path("publication").path("status").asText(null));
    }

    private JsonNode parse(String body) {
        try {
            return mapper.readTree(body);
        } catch (Exception e) {
            throw new SalesChannelException("Nieprawidłowa odpowiedź Allegro.", null);
        }
    }
}
