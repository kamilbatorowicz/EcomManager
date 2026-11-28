package pl.ecommanager.integrations.source;

import java.net.URI;
import pl.ecommanager.catalog.model.Platform;

/** Źródło ofert dostawców: rozpoznaje adres oferty i pobiera jej dane. */
public interface SupplierSource {
    Platform platform();

    /** Czy adres należy do platformy obsługiwanej przez to źródło (sprawdza wyłącznie host z listy dozwolonych). */
    boolean supports(URI url);

    /** Wyciąga identyfikator oferty z adresu. */
    SourceRef parse(URI url) throws InvalidSourceUrlException;

    /** Pobiera aktualne dane oferty. */
    SourceOffer fetch(String externalId) throws OfferNotFoundException, SourceTemporaryException;
}
