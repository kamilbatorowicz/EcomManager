package pl.ecommanager.integrations.channel;

import java.time.LocalDate;

/** Jedna pozycja sprzedaży z zamówienia w kanale: która oferta, w którym dniu i ile sztuk. */
public record SaleLine(String externalId, LocalDate day, int quantity) {
}
