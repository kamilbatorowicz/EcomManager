package pl.ecommanager.integrations.channel;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import pl.ecommanager.catalog.model.Platform;

/** Kanał sprzedaży: odczyt własnych ofert i aktualizacja ceny oraz stanu. */
public interface SalesChannel {
    Platform platform();

    List<ChannelOffer> listOffers();

    void updatePrice(String externalId, BigDecimal price, String currency);

    void updateQuantity(String externalId, int quantity);

    /** Kończy ofertę w kanale (oferta przestaje być widoczna dla kupujących). */
    void endOffer(String externalId);

    /** Wznawia wcześniej zakończoną ofertę w kanale. */
    void activateOffer(String externalId);

    /** Pozycje zamówień złożonych od podanego momentu, z identyfikatorem pozycji i czasem zakupu (bez anulowanych). */
    List<ChannelOrderLine> listOrders(Instant since);

    /** Pozycje sprzedaży z zamówień złożonych od podanego dnia (bez zamówień anulowanych). */
    List<SaleLine> listSales(LocalDate from);

    /** Kwota prowizji, jaką kanał naliczy za sprzedaż tej oferty po podanej cenie (w walucie oferty). */
    BigDecimal commissionFor(String externalId, BigDecimal price, String currency);
}
