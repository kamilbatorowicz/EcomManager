package pl.ecommanager.integrations.source;

import java.math.BigDecimal;

/**
 * Dane oferty u dostawcy. Liczba sztuk i czas realizacji (dni robocze do wysyłki) są null, gdy źródło ich nie
 * udostępnia.
 */
public record SourceOffer(String title, BigDecimal price, String currency, boolean available, Integer quantity,
        String ean, String sellerId, Integer handlingTimeDays) {
}
