package pl.ecommanager.integrations.shopify;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ShopifyPropertiesTest {
    private static ShopifyProperties of(String store) {
        return new ShopifyProperties(store, "id", "secret", "", "");
    }

    @Test
    void acceptsShortNameDomainAndUrl() {
        assertThat(of("batoryshop").store()).isEqualTo("batoryshop.myshopify.com");
        assertThat(of("https://BatoryShop.myshopify.com/admin").store()).isEqualTo("batoryshop.myshopify.com");
        assertThat(of("batoryshop").configured()).isTrue();
        assertThat(of("batoryshop").apiVersion()).isEqualTo("2026-10");
    }

    @Test
    void rejectsForeignDomainAndMissingValues() {
        assertThat(of("evil.example.com").configured()).isFalse();
        assertThat(of("").configured()).isFalse();
        assertThat(new ShopifyProperties("batoryshop", "id", " ", "", "").configured()).isFalse();
    }
}
