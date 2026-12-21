package pl.ecommanager.integrations.channel;

import java.time.Instant;

/** Pozycja zamówienia w kanale: stały identyfikator pozycji, oferta, moment zakupu i liczba sztuk. */
public record ChannelOrderLine(String lineId, String externalId, Instant orderedAt, int quantity) {
}
