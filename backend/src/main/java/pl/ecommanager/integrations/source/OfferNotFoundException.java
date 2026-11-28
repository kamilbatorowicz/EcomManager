package pl.ecommanager.integrations.source;

/** Oferta nie istnieje albo nie jest już dostępna u dostawcy. */
public class OfferNotFoundException extends RuntimeException {
    public OfferNotFoundException(String message) {
        super(message);
    }
}
