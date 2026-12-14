package pl.ecommanager.catalog.service;

/** Oferty źródłowej nie można usunąć, bo jest użyta w powiązaniu albo zestawie. */
public class SupplierOfferInUseException extends RuntimeException {
    public SupplierOfferInUseException(String message) {
        super(message);
    }
}
