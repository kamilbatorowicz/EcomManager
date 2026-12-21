package pl.ecommanager.catalog.service;

import java.util.List;
import org.springframework.stereotype.Component;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferComponent;
import pl.ecommanager.catalog.persistence.SalesOfferComponentRepository;
import pl.ecommanager.catalog.persistence.SupplierOffer;

/**
 * Z czego składa się oferta: zestaw ma listę składników, zwykłe powiązanie to jeden składnik o ilości 1. Dzięki temu
 * cena i stan mają jedną ścieżkę kodu dla obu rodzajów ofert.
 */
@Component
public class SalesOfferParts {
    public record Part(SupplierOffer supplier, int quantity) {
    }

    private final SalesOfferComponentRepository components;

    public SalesOfferParts(SalesOfferComponentRepository components) {
        this.components = components;
    }

    public List<Part> of(SalesOffer offer) {
        List<SalesOfferComponent> bundle = components.findBySalesOfferIdOrderByIdAsc(offer.getId());
        if (!bundle.isEmpty()) {
            return bundle.stream().map(c -> new Part(c.getSupplierOffer(), c.getQuantity())).toList();
        }
        return offer.getSupplierOffer() == null ? List.of() : List.of(new Part(offer.getSupplierOffer(), 1));
    }

    public boolean isBundle(Long salesOfferId) {
        return components.existsBySalesOfferId(salesOfferId);
    }
}
