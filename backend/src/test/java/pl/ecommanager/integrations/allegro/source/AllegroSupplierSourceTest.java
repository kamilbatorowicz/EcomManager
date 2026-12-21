package pl.ecommanager.integrations.allegro.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.integrations.allegro.client.AllegroClient;
import pl.ecommanager.integrations.allegro.persistence.AllegroRole;
import pl.ecommanager.integrations.allegro.service.AllegroService;
import pl.ecommanager.integrations.source.InvalidSourceUrlException;
import pl.ecommanager.integrations.source.OfferNotFoundException;
import pl.ecommanager.integrations.source.SourceOffer;
import pl.ecommanager.integrations.source.SourceTemporaryException;

class AllegroSupplierSourceTest {
    private AllegroClient client;
    private AllegroService service;
    private AllegroSupplierSource source;

    @BeforeEach
    void setUp() {
        client = mock(AllegroClient.class);
        service = mock(AllegroService.class);
        when(service.accessToken(AllegroRole.SUPPLIER)).thenReturn("supplier-token");
        source = new AllegroSupplierSource(client, service, new ObjectMapper());
    }

    private void respond(int status, String body) {
        when(client.get(eq("supplier-token"), anyString(), anyMap())).thenReturn(new AllegroClient.Probe(status, body));
    }

    @Test
    void recognisesSandboxHostsWithAndWithoutBusiness() {
        assertThat(source.platform()).isEqualTo(Platform.ALLEGRO);
        assertThat(source.supports(URI.create("https://allegro.pl.allegrosandbox.pl/oferta/x-7782712392"))).isTrue();
        assertThat(source.supports(URI.create("https://business.allegro.pl.allegrosandbox.pl/oferta/x-7782712392")))
                .isTrue();
        assertThat(source.supports(URI.create("https://www.allegro.pl.allegrosandbox.pl/oferta/x-7782712392"))).isTrue();
        assertThat(source.supports(URI.create("https://allegro.pl/oferta/x-7782712392"))).isFalse();
        assertThat(source.supports(URI.create("https://evil.example/oferta/x-7782712392"))).isFalse();
    }

    @Test
    void rejectsLocalPrivateAndLookalikeHosts() {
        for (String bad : new String[] { "http://localhost/oferta/x-7782712392", "http://127.0.0.1:8080/oferta/x-7782712392",
                "http://192.168.0.10/oferta/x-7782712392", "http://169.254.169.254/oferta/x-7782712392",
                "https://allegro.pl.allegrosandbox.pl.evil.example/oferta/x-7782712392",
                "https://evilallegro.pl.allegrosandbox.pl/oferta/x-7782712392" }) {
            assertThat(source.supports(URI.create(bad))).as(bad).isFalse();
        }
    }

    @Test
    void parsesOfferIdFromLink() {
        var ref = source.parse(URI.create("https://business.allegro.pl.allegrosandbox.pl/oferta/"
                + "turystyczna-wojskowa-survival-trekking-wodoodporna-7782712392"));
        assertThat(ref.externalId()).isEqualTo("7782712392");
        assertThatThrownBy(() -> source.parse(URI.create("https://allegro.pl.allegrosandbox.pl/kategoria/x")))
                .isInstanceOf(InvalidSourceUrlException.class);
        assertThatThrownBy(() -> source.parse(URI.create("https://allegro.pl.allegrosandbox.pl/oferta/bez-id")))
                .isInstanceOf(InvalidSourceUrlException.class);
    }

    @Test
    void mapsActiveOfferReadWithSupplierToken() {
        respond(200, "{\"id\":\"7782712392\",\"name\":\"Turystyczna wojskowa\","
                + "\"sellingMode\":{\"price\":{\"amount\":\"89.90\",\"currency\":\"PLN\"}},"
                + "\"stock\":{\"available\":12},\"publication\":{\"status\":\"ACTIVE\"},"
                + "\"delivery\":{\"handlingTime\":\"PT48H\"},"
                + "\"parameters\":[{\"id\":\"11323\",\"name\":\"Stan\",\"values\":[\"Nowy\"]},"
                + "{\"id\":\"225693\",\"name\":\"EAN (GTIN)\",\"values\":[\"5905951134369\"]}]}");

        SourceOffer offer = source.fetch("7782712392");

        assertThat(offer.title()).isEqualTo("Turystyczna wojskowa");
        assertThat(offer.price()).isEqualByComparingTo(new BigDecimal("89.90"));
        assertThat(offer.currency()).isEqualTo("PLN");
        assertThat(offer.quantity()).isEqualTo(12);
        assertThat(offer.available()).isTrue();
        assertThat(offer.ean()).isEqualTo("5905951134369");
        assertThat(offer.handlingTimeDays()).isEqualTo(2);
        verify(client).get(eq("supplier-token"), eq("/sale/product-offers/7782712392"), anyMap());
    }

    @Test
    void endedOrEmptyOfferIsUnavailable() {
        respond(200, "{\"name\":\"X\",\"sellingMode\":{\"price\":{\"amount\":\"10.00\",\"currency\":\"PLN\"}},"
                + "\"stock\":{\"available\":5},\"publication\":{\"status\":\"ENDED\"}}");
        assertThat(source.fetch("111111").available()).isFalse();

        respond(200, "{\"name\":\"X\",\"sellingMode\":{\"price\":{\"amount\":\"10.00\",\"currency\":\"PLN\"}},"
                + "\"stock\":{\"available\":0},\"publication\":{\"status\":\"ACTIVE\"}}");
        var empty = source.fetch("111111");
        assertThat(empty.available()).isFalse();
        assertThat(empty.quantity()).isZero();
    }

    @Test
    void missingOptionalFieldsAreNull() {
        respond(200, "{\"name\":\"X\",\"sellingMode\":{\"price\":{\"amount\":\"10.00\",\"currency\":\"PLN\"}},"
                + "\"publication\":{\"status\":\"ACTIVE\"}}");
        SourceOffer offer = source.fetch("111111");
        assertThat(offer.quantity()).isNull();
        assertThat(offer.ean()).isNull();
        assertThat(offer.handlingTimeDays()).isNull();
    }

    @Test
    void notFoundMeansOfferIsGone() {
        respond(404, "{\"errors\":[{\"message\":\"Not found\"}]}");
        assertThatThrownBy(() -> source.fetch("111111")).isInstanceOf(OfferNotFoundException.class)
                .hasMessageContaining("konta dostawcy");
    }

    @Test
    void rateLimitAndServerErrorsAreTemporary() {
        respond(429, "{}");
        assertThatThrownBy(() -> source.fetch("111111")).isInstanceOf(SourceTemporaryException.class)
                .extracting(e -> ((SourceTemporaryException) e).httpStatus()).isEqualTo(429);
        respond(503, "{}");
        assertThatThrownBy(() -> source.fetch("111111")).isInstanceOf(SourceTemporaryException.class);
    }

    @Test
    void connectionFailureIsTemporary() {
        when(client.get(eq("supplier-token"), anyString(), anyMap())).thenThrow(new RuntimeException("boom"));
        assertThatThrownBy(() -> source.fetch("111111")).isInstanceOf(SourceTemporaryException.class);
    }

    @Test
    void missingSupplierConnectionExplainsWhatToDo() {
        when(service.accessToken(AllegroRole.SUPPLIER)).thenThrow(new IllegalStateException("Brak ważnego tokenu"));
        assertThatThrownBy(() -> source.fetch("111111")).isInstanceOf(SourceTemporaryException.class)
                .hasMessageContaining("konto dostawcy");
    }

    @Test
    void otherClientErrorsAreReportedWithStatus() {
        respond(403, "{\"errors\":[{\"userMessage\":\"Brak uprawnień\"}]}");
        assertThatThrownBy(() -> source.fetch("111111")).isInstanceOf(SourceTemporaryException.class)
                .hasMessageContaining("403").hasMessageContaining("Brak uprawnień");
    }
}
