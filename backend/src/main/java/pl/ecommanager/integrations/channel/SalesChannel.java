package pl.ecommanager.integrations.channel;

import java.math.BigDecimal;
import java.util.List;
import pl.ecommanager.catalog.model.Platform;

/** Kanał sprzedaży: odczyt własnych ofert i aktualizacja ceny oraz stanu. */
public interface SalesChannel {
    Platform platform();

    List<ChannelOffer> listOffers();

    void updatePrice(String externalId, BigDecimal price, String currency);

    void updateQuantity(String externalId, int quantity);
}
