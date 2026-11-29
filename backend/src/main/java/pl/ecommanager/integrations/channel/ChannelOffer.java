package pl.ecommanager.integrations.channel;

import java.math.BigDecimal;

/** Własna oferta w kanale sprzedaży. Status to status publikacji w kanale (np. ACTIVE, INACTIVE). */
public record ChannelOffer(String externalId, String title, BigDecimal price, String currency, Integer quantity,
        String status) {
}
