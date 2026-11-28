package pl.ecommanager.catalog.service;

public class SupplierOfferNotFoundException extends RuntimeException {
    public SupplierOfferNotFoundException(Long id) {
        super("Nie znaleziono oferty dostawcy o id " + id + ".");
    }
}
