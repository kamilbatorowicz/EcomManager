package pl.ecommanager.integrations.shopify;

import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Dane sklepu Shopify z .env. Adres sklepu można podać jako „mojsklep” albo „mojsklep.myshopify.com”. Inne domeny
 * są odrzucane, żeby Client Secret nigdy nie trafił poza Shopify.
 */
@ConfigurationProperties(prefix = "shopify")
public record ShopifyProperties(String store, String clientId, String clientSecret, String apiVersion,
        String location) {
    private static final Pattern DOMAIN = Pattern.compile("[a-z0-9][a-z0-9-]*\\.myshopify\\.com");

    public ShopifyProperties {
        store = domain(clean(store));
        clientId = clean(clientId);
        clientSecret = clean(clientSecret);
        apiVersion = clean(apiVersion).isEmpty() ? "2026-10" : clean(apiVersion);
        location = clean(location);
    }

    public boolean configured() {
        return DOMAIN.matcher(store).matches() && !clientId.isEmpty() && !clientSecret.isEmpty();
    }

    private static String domain(String value) {
        String host = value.toLowerCase(Locale.ROOT).replaceFirst("^https?://", "").replaceFirst("/.*$", "");
        return host.isEmpty() || host.contains(".") ? host : host + ".myshopify.com";
    }

    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.length() >= 2 && ((trimmed.startsWith("\"") && trimmed.endsWith("\""))
                || (trimmed.startsWith("'") && trimmed.endsWith("'")))) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }
}
