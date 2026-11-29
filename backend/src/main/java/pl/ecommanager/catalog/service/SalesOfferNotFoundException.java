package pl.ecommanager.catalog.service;

public class SalesOfferNotFoundException extends RuntimeException {
    public SalesOfferNotFoundException(Long id) {
        super("Nie znaleziono powiązania o id " + id + ".");
    }
}
