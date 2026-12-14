package pl.ecommanager.integrations.allegro.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.integrations.allegro.client.AllegroClient;
import pl.ecommanager.integrations.allegro.persistence.AllegroRole;
import pl.ecommanager.integrations.allegro.service.AllegroService;
import pl.ecommanager.integrations.source.InvalidSourceUrlException;
import pl.ecommanager.integrations.source.OfferNotFoundException;
import pl.ecommanager.integrations.source.SourceOffer;
import pl.ecommanager.integrations.source.SourceRef;
import pl.ecommanager.integrations.source.SourceTemporaryException;
import pl.ecommanager.integrations.source.SupplierSource;

/**
 * Źródło: oferta na koncie dostawcy w Allegro Sandbox (rola SUPPLIER). Adres oferty służy do ustalenia
 * identyfikatora, a dane (cena, stan, dostępność) pochodzą z API Allegro, odczytanego tokenem konta dostawcy.
 * Oferta musi należeć do połączonego konta dostawcy. Włączane przez supplier.allegro.enabled=true.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "supplier.allegro.enabled", havingValue = "true")
public class AllegroSupplierSource implements SupplierSource {
    private static final Set<String> HOSTS = Set.of("allegro.pl.allegrosandbox.pl",
            "www.allegro.pl.allegrosandbox.pl", "business.allegro.pl.allegrosandbox.pl",
            "www.business.allegro.pl.allegrosandbox.pl");
    private static final Pattern ID = Pattern.compile("(?:^|-)(\\d{6,18})$");
    private static final String EAN_PARAMETER_ID = "225693";

    private final AllegroClient client;
    private final AllegroService service;
    private final ObjectMapper mapper;

    public AllegroSupplierSource(AllegroClient client, AllegroService service, ObjectMapper mapper) {
        this.client = client;
        this.service = service;
        this.mapper = mapper;
    }

    @Override
    public Platform platform() {
        return Platform.ALLEGRO;
    }

    @Override
    public boolean supports(URI url) {
        return url.getHost() != null && HOSTS.contains(url.getHost().toLowerCase(Locale.ROOT));
    }

    @Override
    public SourceRef parse(URI url) {
        String[] segments = url.getPath() == null ? new String[0] : url.getPath().split("/");
        if (segments.length != 3 || !"oferta".equals(segments[1])) {
            throw new InvalidSourceUrlException("Adres musi mieć postać .../oferta/nazwa-oferty-<identyfikator>.");
        }
        Matcher matcher = ID.matcher(segments[2]);
        if (!matcher.find()) {
            throw new InvalidSourceUrlException("Nie rozpoznano identyfikatora oferty w adresie.");
        }
        return new SourceRef(matcher.group(1));
    }

    @Override
    public SourceOffer fetch(String externalId) {
        String token;
        try {
            token = service.accessToken(AllegroRole.SUPPLIER);
        } catch (IllegalStateException e) {
            throw new SourceTemporaryException(
                    "Połącz konto dostawcy w Allegro Sandbox (rola SUPPLIER), aby czytać oferty źródłowe.", null);
        }
        AllegroClient.Probe probe;
        try {
            probe = client.get(token, "/sale/product-offers/" + externalId, new LinkedHashMap<>());
        } catch (RuntimeException e) {
            throw new SourceTemporaryException("Nie udało się połączyć z API Allegro.", null);
        }
        int status = probe.status();
        if (status == 404) {
            throw new OfferNotFoundException(
                    "Nie znaleziono oferty. Sprawdź, czy należy do połączonego konta dostawcy (SUPPLIER).");
        }
        if (status == 429) {
            throw new SourceTemporaryException("Allegro ogranicza liczbę zapytań (HTTP 429).", 429);
        }
        if (status != 200) {
            throw new SourceTemporaryException("Allegro odrzuciło odczyt oferty źródłowej (HTTP " + status + ")"
                    + errorDetail(probe.body()) + ".", status);
        }
        return toOffer(parse(probe.body()));
    }

    private SourceOffer toOffer(JsonNode node) {
        JsonNode price = node.path("sellingMode").path("price");
        if (!price.hasNonNull("amount")) {
            throw new SourceTemporaryException("Oferta źródłowa nie ma ceny.", null);
        }
        Integer quantity = node.path("stock").hasNonNull("available") ? node.path("stock").get("available").asInt()
                : null;
        boolean active = "ACTIVE".equals(node.path("publication").path("status").asText());
        boolean available = active && (quantity == null || quantity > 0);
        return new SourceOffer(node.path("name").asText(null), new BigDecimal(price.get("amount").asText()),
                price.path("currency").asText("PLN"), available, quantity, ean(node),
                sellerLogin(), handlingDays(node.path("delivery")));
    }

    private String sellerLogin() {
        var status = service.status(AllegroRole.SUPPLIER);
        return status == null ? null : status.login();
    }

    private String ean(JsonNode node) {
        for (JsonNode parameter : node.path("parameters")) {
            if (EAN_PARAMETER_ID.equals(parameter.path("id").asText())
                    || parameter.path("name").asText("").toUpperCase(Locale.ROOT).startsWith("EAN")) {
                String value = parameter.path("values").path(0).asText("");
                return value.isBlank() ? null : value;
            }
        }
        return null;
    }

    /** Czas realizacji zapisany jako okres ISO (np. PT48H) przeliczamy na dni. */
    private Integer handlingDays(JsonNode delivery) {
        String text = delivery.path("handlingTime").asText("");
        if (text.isBlank()) {
            return null;
        }
        try {
            return (int) Math.ceil(Duration.parse(text).toHours() / 24.0);
        } catch (java.time.format.DateTimeParseException e) {
            return null;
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

    private JsonNode parse(String body) {
        try {
            return mapper.readTree(body);
        } catch (Exception e) {
            throw new SourceTemporaryException("Nieprawidłowa odpowiedź Allegro.", null);
        }
    }
}
