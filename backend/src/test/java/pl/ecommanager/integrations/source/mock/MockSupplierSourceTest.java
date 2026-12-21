package pl.ecommanager.integrations.source.mock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.URI;
import org.junit.jupiter.api.Test;
import pl.ecommanager.integrations.source.InvalidSourceUrlException;
import pl.ecommanager.integrations.source.OfferNotFoundException;
import pl.ecommanager.integrations.source.SourceOffer;
import pl.ecommanager.integrations.source.SourceTemporaryException;

class MockSupplierSourceTest {
    private final MockSupplierState state = new MockSupplierState();
    private final MockSupplierSource source = new MockSupplierSource(state);

    @Test
    void parsesIdFromAllegroStyleUrl() {
        URI url = URI.create("https://allegro.pl/oferta/poziomica-laserowa-zielona-7782585809");
        assertTrue(source.supports(url));
        assertEquals("7782585809", source.parse(url).externalId());
    }

    @Test
    void rejectsForeignHostsAndBadPaths() {
        assertFalse(source.supports(URI.create("https://example.com/oferta/x-7782585809")));
        assertThrows(InvalidSourceUrlException.class, () -> source.parse(URI.create("https://allegro.pl/kategoria/x")));
        assertThrows(InvalidSourceUrlException.class, () -> source.parse(URI.create("https://allegro.pl/oferta/bez-id")));
    }

    @Test
    void dataIsDeterministicAndValid() {
        SourceOffer a = source.fetch("7782585809");
        SourceOffer b = source.fetch("7782585809");
        assertEquals(a, b);
        assertTrue(a.price().compareTo(new BigDecimal("15.00")) >= 0 && a.price().compareTo(new BigDecimal("499.99")) <= 0);
        assertTrue(a.quantity() >= 3 && a.quantity() <= 199);
        assertEquals(13, a.ean().length());
        assertTrue(a.handlingTimeDays() >= 1 && a.handlingTimeDays() <= 7);
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (a.ean().charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        assertEquals((10 - sum % 10) % 10, a.ean().charAt(12) - '0');
        assertFalse(source.fetch("1234567").equals(a));
    }

    @Test
    void overridesAndModesApply() {
        state.update("7782585809", new BigDecimal("99.00"), 0, 9, null);
        assertEquals(9, source.fetch("7782585809").handlingTimeDays());
        SourceOffer offer = source.fetch("7782585809");
        assertEquals(new BigDecimal("99.00"), offer.price());
        assertFalse(offer.available());
        state.update("7782585809", null, null, null, MockSupplierState.Mode.REMOVED);
        assertThrows(OfferNotFoundException.class, () -> source.fetch("7782585809"));
        state.update("7782585809", null, null, null, MockSupplierState.Mode.RATE_LIMITED);
        assertEquals(429, assertThrows(SourceTemporaryException.class, () -> source.fetch("7782585809")).httpStatus());
        state.reset("7782585809");
        assertTrue(source.fetch("7782585809").available());
    }

    @Test
    void simulatesForeignCurrency() {
        assertEquals("PLN", source.fetch("7782585810").currency());
        state.update("7782585810", null, null, null, null, "EUR");
        assertEquals("EUR", source.fetch("7782585810").currency());
        state.reset("7782585810");
        assertEquals("PLN", source.fetch("7782585810").currency());
    }
}
