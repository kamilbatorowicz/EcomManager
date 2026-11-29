package pl.ecommanager.catalog.service;

public class ChannelOfferNotFoundException extends RuntimeException {
    public ChannelOfferNotFoundException(String externalId) {
        super("Nie znaleziono oferty " + externalId + " na koncie sprzedażowym.");
    }
}
