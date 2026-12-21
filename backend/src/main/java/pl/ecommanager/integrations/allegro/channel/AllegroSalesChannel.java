package pl.ecommanager.integrations.allegro.channel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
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
import pl.ecommanager.integrations.channel.ChannelOrderLine;
import pl.ecommanager.integrations.channel.SaleLine;
import pl.ecommanager.integrations.channel.SalesChannel;
import pl.ecommanager.integrations.channel.SalesChannelException;

/** Kanał sprzedaży Allegro Sandbox: konto o roli SALES. */
@Component
public class AllegroSalesChannel implements SalesChannel {
    private static final int PAGE_SIZE = 100;
    private static final int MAX_OFFERS = 1000;
    private static final int MAX_ORDERS = 5000;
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

    /**
     * Sprzedaż z zamówień (GET /order/checkout-forms, filtr po dacie zakupu pozycji), strona po stronie. Zamówienia
     * anulowane są pomijane. Dzień liczymy w czasie polskim, bo od niego zależy wzorzec sprzedaży (np. weekendy).
     */
    @Override
    public List<SaleLine> listSales(LocalDate from) {
        ZoneId zone = ZoneId.of("Europe/Warsaw");
        List<SaleLine> result = new ArrayList<>();
        for (ChannelOrderLine line : fetchOrders(from.atStartOfDay(zone).toInstant())) {
            LocalDate day = line.orderedAt().atZone(zone).toLocalDate();
            if (!day.isBefore(from)) {
                result.add(new SaleLine(line.externalId(), day, line.quantity()));
            }
        }
        return result;
    }

    @Override
    public List<ChannelOrderLine> listOrders(Instant since) {
        return fetchOrders(since);
    }

    /** Pozycje zamówień od podanego momentu, strona po stronie; zamówienia anulowane są pomijane. */
    private List<ChannelOrderLine> fetchOrders(Instant sinceInstant) {
        String token = service.accessToken(AllegroRole.SALES);
        String since = sinceInstant.toString();
        List<ChannelOrderLine> result = new ArrayList<>();
        int offset = 0;
        while (offset < MAX_ORDERS) {
            Map<String, String> query = new LinkedHashMap<>();
            query.put("limit", String.valueOf(PAGE_SIZE));
            query.put("offset", String.valueOf(offset));
            query.put("lineItems.boughtAt.gte", since);
            AllegroClient.Probe probe;
            try {
                probe = client.get(token, "/order/checkout-forms", query);
            } catch (RuntimeException e) {
                throw new SalesChannelException("Nie udało się połączyć z API Allegro.", null);
            }
            if (probe.status() != 200) {
                throw new SalesChannelException("Allegro odrzuciło odczyt zamówień (HTTP " + probe.status() + ")"
                        + errorDetail(probe.body()) + ".", probe.status());
            }
            JsonNode forms = parse(probe.body()).path("checkoutForms");
            for (JsonNode form : forms) {
                if ("CANCELLED".equals(form.path("status").asText())) {
                    continue;
                }
                int index = 0;
                for (JsonNode line : form.path("lineItems")) {
                    index++;
                    String offerId = line.path("offer").path("id").asText("");
                    String boughtAt = line.path("boughtAt").asText("");
                    int quantity = line.path("quantity").asInt(0);
                    if (offerId.isBlank() || boughtAt.isBlank() || quantity < 1) {
                        continue;
                    }
                    Instant orderedAt;
                    try {
                        orderedAt = OffsetDateTime.parse(boughtAt).toInstant();
                    } catch (RuntimeException e) {
                        continue;
                    }
                    if (orderedAt.isBefore(sinceInstant)) {
                        continue;
                    }
                    String lineId = line.path("id").asText("");
                    if (lineId.isBlank()) {
                        lineId = form.path("id").asText("") + ":" + offerId + ":" + index;
                    }
                    result.add(new ChannelOrderLine(lineId, offerId, orderedAt, quantity));
                }
            }
            if (forms.size() < PAGE_SIZE) {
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
     * Prowizja za sprzedaż oferty po podanej cenie: pobieramy dane oferty (kategoria, parametry), podstawiamy cenę
     * i pytamy POST /pricing/offer-fee-preview. Zwracana jest suma wszystkich prowizji z odpowiedzi; opłaty za
     * wystawienie (quotes) nie są prowizją od sprzedaży i są pomijane.
     */
    @Override
    public BigDecimal commissionFor(String externalId, BigDecimal price, String currency) {
        String token = service.accessToken(AllegroRole.SALES);
        JsonNode offer = parse(read(token, "/sale/product-offers/" + externalId, "Allegro odrzuciło odczyt oferty"));
        String categoryId = offer.path("category").path("id").asText("");
        if (categoryId.isBlank()) {
            throw new SalesChannelException("Oferta nie ma kategorii, więc nie można sprawdzić prowizji.", null);
        }
        ObjectNode request = mapper.createObjectNode();
        ObjectNode preview = request.putObject("offer");
        preview.putObject("category").put("id", categoryId);
        if (offer.path("parameters").isArray()) {
            preview.set("parameters", offer.get("parameters"));
        }
        ObjectNode selling = preview.putObject("sellingMode");
        selling.put("format", "BUY_NOW");
        ObjectNode amount = selling.putObject("price");
        amount.put("amount", price.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
        amount.put("currency", currency);
        preview.putObject("publication").put("status", "ACTIVE");
        ObjectNode promotion = preview.putObject("promotion");
        promotion.put("emphasized", false).put("bold", false).put("highlight", false)
                .put("departmentPage", false).put("emphasizedHighlightBoldPackage", false);

        AllegroClient.Probe probe;
        try {
            probe = client.post(token, "/pricing/offer-fee-preview", request.toString());
        } catch (RuntimeException e) {
            throw new SalesChannelException("Nie udało się połączyć z API Allegro.", null);
        }
        if (probe.status() != 200) {
            throw new SalesChannelException("Allegro odrzuciło podgląd prowizji (HTTP " + probe.status() + ")"
                    + errorDetail(probe.body()) + ".", probe.status());
        }
        BigDecimal total = BigDecimal.ZERO;
        boolean any = false;
        for (JsonNode commission : parse(probe.body()).path("commissions")) {
            JsonNode fee = commission.path("fee").path("amount");
            if (!fee.isMissingNode() && !fee.isNull()) {
                total = total.add(new BigDecimal(fee.asText()));
                any = true;
            }
        }
        if (!any) {
            throw new SalesChannelException("Allegro nie zwróciło prowizji dla tej oferty.", null);
        }
        return total;
    }

    private String read(String token, String path, String failure) {
        AllegroClient.Probe probe;
        try {
            probe = client.get(token, path, new LinkedHashMap<>());
        } catch (RuntimeException e) {
            throw new SalesChannelException("Nie udało się połączyć z API Allegro.", null);
        }
        if (probe.status() != 200) {
            throw new SalesChannelException(failure + " (HTTP " + probe.status() + ")" + errorDetail(probe.body())
                    + ".", probe.status());
        }
        return probe.body();
    }

    /**
     * PATCH z ponowieniami: przy 429, 502-504 i błędach połączenia próbujemy do trzech razy, z rosnącą przerwą.
     * Ponawianie jest bezpieczne, bo wysyłamy konkretną wartość (cena albo stan), a nie zmianę względną.
     * Błędy walidacji (4xx poza 429) nie są ponawiane.
     */
    private void patch(String externalId, ObjectNode body) {
        send(token -> client.patch(token, "/sale/product-offers/" + externalId, body.toString()),
                "Allegro odrzuciło zmianę oferty");
    }

    /** Kończy ofertę (komenda publikacji END). */
    @Override
    public void endOffer(String externalId) {
        publicationCommand(externalId, "END");
    }

    /** Wznawia ofertę (komenda publikacji ACTIVATE). */
    @Override
    public void activateOffer(String externalId) {
        publicationCommand(externalId, "ACTIVATE");
    }

    private void publicationCommand(String externalId, String action) {
        ObjectNode body = mapper.createObjectNode();
        body.putObject("publication").put("action", action);
        ObjectNode criteria = body.putArray("offerCriteria").addObject();
        criteria.put("type", "CONTAINS_OFFERS");
        criteria.putArray("offers").addObject().put("id", externalId);
        String path = "/sale/offer-publication-commands/" + java.util.UUID.randomUUID();
        send(token -> client.put(token, path, body.toString()), "Allegro odrzuciło zmianę publikacji oferty");
    }

    private void send(java.util.function.Function<String, AllegroClient.Probe> call, String failure) {
        String token = service.accessToken(AllegroRole.SALES);
        for (int attempt = 1; ; attempt++) {
            AllegroClient.Probe probe;
            try {
                probe = call.apply(token);
            } catch (RuntimeException e) {
                if (attempt < MAX_ATTEMPTS) {
                    pause(attempt);
                    continue;
                }
                throw new SalesChannelException("Nie udało się połączyć z API Allegro.", null);
            }
            int status = probe.status();
            if (status == 200 || status == 201 || status == 202) {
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
            throw new SalesChannelException(failure + " (HTTP " + status + ")" + errorDetail(probe.body()) + ".",
                    status);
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
