package pl.ecommanager.catalog.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.persistence.OfferObservationRepository;
import pl.ecommanager.catalog.persistence.ProductRepository;
import pl.ecommanager.catalog.persistence.SalesOfferComponentRepository;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.SupplierOfferRepository;

/**
 * Usuwanie oferty źródłowej wraz z historią odczytów. Oferta użyta w powiązaniu z ofertą własną albo jako składnik
 * zestawu nie zostanie usunięta, żeby nie zepsuć ceny i stanu tych ofert.
 */
@Service
public class SupplierOfferDeletion {
    private final SupplierOfferRepository offers;
    private final OfferObservationRepository observations;
    private final SalesOfferRepository salesOffers;
    private final SalesOfferComponentRepository components;
    private final ProductRepository products;
    private final TransactionTemplate tx;

    public SupplierOfferDeletion(SupplierOfferRepository offers, OfferObservationRepository observations,
            SalesOfferRepository salesOffers, SalesOfferComponentRepository components, ProductRepository products,
            TransactionTemplate tx) {
        this.offers = offers;
        this.observations = observations;
        this.salesOffers = salesOffers;
        this.components = components;
        this.products = products;
        this.tx = tx;
    }

    public void delete(Long id) {
        tx.executeWithoutResult(status -> {
            var offer = offers.findById(id).orElseThrow(() -> new SupplierOfferNotFoundException(id));
            salesOffers.findFirstBySupplierOfferId(id).ifPresent(linked -> {
                throw new SupplierOfferInUseException("Oferta źródłowa jest powiązana z ofertą „" + linked.getTitle()
                        + "”. Rozłącz ją i spróbuj ponownie.");
            });
            components.findBySupplierOfferId(id).stream().findFirst().ifPresent(component -> {
                String bundle = salesOffers.findById(component.getSalesOfferId())
                        .map(o -> o.getTitle()).orElse("bez nazwy");
                throw new SupplierOfferInUseException("Oferta źródłowa jest składnikiem zestawu „" + bundle
                        + "”. Rozłącz zestaw i spróbuj ponownie.");
            });
            Long productId = offer.getProduct().getId();
            observations.deleteBySupplierOfferId(id);
            offers.delete(offer);
            offers.flush();
            if (!offers.existsByProductId(productId) && !salesOffers.existsByProductId(productId)) {
                products.deleteById(productId);
            }
        });
    }
}
