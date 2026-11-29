package pl.ecommanager.integrations.allegro.channel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    private final AllegroClient client;
    private final AllegroService service;
    private final ObjectMapper mapper;

    public AllegroSalesChannel(AllegroClient client, AllegroService service, ObjectMapper mapper) {
        this.client = client;
        this.service = service;
        this.mapper = mapper;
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

    @Override
    public void updatePrice(String externalId, BigDecimal price, String currency) {
        throw new UnsupportedOperationException("Zapis ceny na Allegro nie jest jeszcze zaimplementowany.");
    }

    @Override
    public void updateQuantity(String externalId, int quantity) {
        throw new UnsupportedOperationException("Zapis stanu na Allegro nie jest jeszcze zaimplementowany.");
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
