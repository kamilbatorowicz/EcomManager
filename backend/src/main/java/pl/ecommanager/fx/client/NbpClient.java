package pl.ecommanager.fx.client;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Locale;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Publiczne API NBP (bez klucza): kursy średnie z tabeli A. */
public class NbpClient {
    public record Rate(String code, BigDecimal mid, LocalDate effectiveDate) {
    }

    private final RestClient client;
    private final String baseUrl;

    public NbpClient(RestClient client, String baseUrl) {
        this.client = client;
        this.baseUrl = baseUrl;
    }

    /** Ostatni opublikowany kurs średni waluty (omija weekendy i święta, gdy nie ma tabeli z dzisiaj). */
    public Rate latestMid(String code) {
        String upper = code.toUpperCase(Locale.ROOT);
        JsonNode body;
        try {
            body = client.get().uri(baseUrl + "/exchangerates/rates/a/{code}/last/1/?format=json",
                    upper.toLowerCase(Locale.ROOT)).retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                throw new FxException("NBP nie ma kursu waluty " + upper + ".", 404);
            }
            throw new FxException("NBP odpowiedziało błędem (HTTP " + e.getStatusCode().value() + ") dla waluty "
                    + upper + ".", e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            throw new FxException("Nie udało się połączyć z NBP.", null);
        }
        JsonNode first = body == null ? null : body.path("rates").path(0);
        if (first == null || !first.hasNonNull("mid") || !first.hasNonNull("effectiveDate")) {
            throw new FxException("NBP nie zwróciło kursu waluty " + upper + ".", null);
        }
        try {
            return new Rate(upper, new BigDecimal(first.get("mid").asText()),
                    LocalDate.parse(first.get("effectiveDate").asText()));
        } catch (RuntimeException e) {
            throw new FxException("Nieprawidłowa odpowiedź NBP dla waluty " + upper + ".", null);
        }
    }
}
