package pl.ecommanager.integrations.source.mock;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.integrations.source.InvalidSourceUrlException;
import pl.ecommanager.integrations.source.OfferNotFoundException;
import pl.ecommanager.integrations.source.SourceOffer;
import pl.ecommanager.integrations.source.SourceRef;
import pl.ecommanager.integrations.source.SourceTemporaryException;
import pl.ecommanager.integrations.source.SupplierSource;

/**
 * Symulowane źródło: rozpoznaje adresy w formacie Allegro i generuje dane oferty deterministycznie z jej
 * identyfikatora. Nie wykonuje żadnych zapytań sieciowych. Dane NIE pochodzą z Allegro.
 */
@Component
@ConditionalOnProperty(name = "supplier.mock", havingValue = "true")
public class MockSupplierSource implements SupplierSource {
    private static final Set<String> HOSTS = Set.of("allegro.pl", "www.allegro.pl",
            "allegro.pl.allegrosandbox.pl", "www.allegro.pl.allegrosandbox.pl");
    private static final Pattern ID = Pattern.compile("(?:^|-)(\\d{6,18})$");
    private static final List<String> PRODUCTS = List.of("Poziomica laserowa", "Wiertarka akumulatorowa",
            "Zestaw kluczy", "Latarka LED", "Miernik cyfrowy", "Zestaw wkrętaków");

    private final MockSupplierState state;

    MockSupplierSource(MockSupplierState state) {
        this.state = state;
    }

    @Override
    public Platform platform() {
        return Platform.ALLEGRO_SIMULATED;
    }

    @Override
    public boolean supports(URI url) {
        return url.getHost() != null && HOSTS.contains(url.getHost().toLowerCase(Locale.ROOT));
    }

    @Override
    public SourceRef parse(URI url) {
        String[] segments = url.getPath() == null ? new String[0] : url.getPath().split("/");
        // "/oferta/nazwa-oferty-123456789" -> ["", "oferta", "nazwa-oferty-123456789"]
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
        MockSupplierState.Override override = state.get(externalId);
        if (override.mode() == MockSupplierState.Mode.REMOVED) {
            throw new OfferNotFoundException("Symulacja: oferta została usunięta u dostawcy.");
        }
        if (override.mode() == MockSupplierState.Mode.RATE_LIMITED) {
            throw new SourceTemporaryException("Symulacja: zbyt wiele zapytań (429).", 429);
        }
        return snapshot(externalId);
    }

    /** Aktualne dane symulowanej oferty (bazowe wartości z identyfikatora z nałożonymi zmianami), bez trybu błędu. */
    public SourceOffer snapshot(String externalId) {
        Random random = new Random(Long.parseLong(externalId));
        String title = PRODUCTS.get(random.nextInt(PRODUCTS.size())) + " (symulacja " + externalId + ")";
        BigDecimal basePrice = BigDecimal.valueOf(1500 + random.nextInt(48500), 2);
        int baseQuantity = 3 + random.nextInt(197);
        String ean = ean13("590" + String.format("%09d", random.nextInt(1_000_000_000)));
        String seller = "sim-" + (100 + random.nextInt(900));
        int baseHandling = 1 + random.nextInt(7);

        MockSupplierState.Override override = state.get(externalId);
        BigDecimal price = override.price() != null ? override.price() : basePrice;
        int quantity = override.quantity() != null ? override.quantity() : baseQuantity;
        int handling = override.handlingTimeDays() != null ? override.handlingTimeDays() : baseHandling;
        return new SourceOffer(title, price, override.currency() != null ? override.currency() : "PLN", quantity > 0, quantity, ean, seller, handling);
    }

    static String ean13(String twelveDigits) {
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (twelveDigits.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return twelveDigits + ((10 - sum % 10) % 10);
    }
}
