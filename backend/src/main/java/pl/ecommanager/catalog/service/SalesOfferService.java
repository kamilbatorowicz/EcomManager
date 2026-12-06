package pl.ecommanager.catalog.service;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.model.SalesOfferStatus;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.integrations.channel.ChannelOffer;
import pl.ecommanager.integrations.channel.SalesChannel;

/** Powiązania własnych ofert w kanale sprzedaży z ofertami źródłowymi. */
@Service
public class SalesOfferService {
    public record Link(SalesOffer offer, boolean created) {
    }

    private final SalesChannel channel;
    private final SalesOfferRepository salesOffers;
    private final SupplierOfferService supplierOffers;
    private final TransactionTemplate tx;

    public SalesOfferService(SalesChannel channel, SalesOfferRepository salesOffers,
            SupplierOfferService supplierOffers, TransactionTemplate tx) {
        this.channel = channel;
        this.salesOffers = salesOffers;
        this.supplierOffers = supplierOffers;
        this.tx = tx;
    }

    /** Wiąże ofertę z kanału z ofertą źródłową. Dane oferty pobieramy z kanału (poza transakcją). */
    public Link link(Long supplierOfferId, String externalId) {
        SupplierOffer supplier = supplierOffers.get(supplierOfferId);
        if (externalId == null || externalId.isBlank()) {
            throw new IllegalArgumentException("Wskaż ofertę z konta sprzedażowego.");
        }
        String id = externalId.trim();
        var existing = salesOffers.findByChannelAndExternalId(channel.platform(), id);
        if (existing.isPresent()) {
            SalesOffer offer = existing.get();
            if (offer.getSupplierOffer() != null && offer.getSupplierOffer().getId().equals(supplierOfferId)) {
                return new Link(offer, false);
            }
            throw new IllegalStateException("Ta oferta jest już powiązana z inną ofertą źródłową.");
        }
        salesOffers.findFirstBySupplierOfferId(supplierOfferId).ifPresent(other -> {
            throw new IllegalStateException("Ta oferta źródłowa jest już powiązana z ofertą " + other.getExternalId()
                    + ". Rozłącz ją, aby powiązać inną.");
        });
        ChannelOffer data = channel.listOffers().stream().filter(o -> o.externalId().equals(id)).findFirst()
                .orElseThrow(() -> new ChannelOfferNotFoundException(id));
        return tx.execute(status -> {
            SalesOffer offer = new SalesOffer();
            offer.setProduct(supplier.getProduct());
            offer.setSupplierOffer(supplier);
            offer.setChannel(channel.platform());
            offer.setExternalId(id);
            offer.setTitle(data.title());
            offer.setCurrency(data.currency() != null ? data.currency() : "PLN");
            offer.setStatus("ACTIVE".equals(data.status()) ? SalesOfferStatus.ACTIVE : SalesOfferStatus.PAUSED);
            offer.setLastPrice(data.price());
            offer.setLastQuantity(data.quantity());
            return new Link(salesOffers.save(offer), true);
        });
    }

    public List<SalesOffer> list() {
        return salesOffers.findAll();
    }

    public void unlink(Long id) {
        SalesOffer offer = salesOffers.findById(id).orElseThrow(() -> new SalesOfferNotFoundException(id));
        salesOffers.delete(offer);
    }
}
