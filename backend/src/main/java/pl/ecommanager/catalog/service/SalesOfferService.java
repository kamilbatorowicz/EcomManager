package pl.ecommanager.catalog.service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.catalog.model.SalesOfferStatus;
import pl.ecommanager.catalog.persistence.Product;
import pl.ecommanager.catalog.persistence.ProductRepository;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferComponent;
import pl.ecommanager.catalog.persistence.SalesOfferComponentRepository;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.integrations.channel.ChannelOffer;
import pl.ecommanager.integrations.channel.SalesChannel;
import pl.ecommanager.integrations.channel.SalesChannels;
import pl.ecommanager.pricing.persistence.PriceRuleRepository;

/** Powiązania własnych ofert w kanale sprzedaży z ofertami źródłowymi. */
@Service
public class SalesOfferService {
    public record Link(SalesOffer offer, boolean created) {
    }

    private final SalesChannels channels;
    private final SalesOfferRepository salesOffers;
    private final SupplierOfferService supplierOffers;
    private final TransactionTemplate tx;
    private final ProductRepository products;
    private final SalesOfferComponentRepository components;
    private final PriceRuleRepository priceRules;

    public record ComponentRequest(Long supplierOfferId, int quantity) {
    }

    public SalesOfferService(SalesChannels channels, SalesOfferRepository salesOffers,
            SupplierOfferService supplierOffers, TransactionTemplate tx, ProductRepository products,
            SalesOfferComponentRepository components, PriceRuleRepository priceRules) {
        this.priceRules = priceRules;
        this.products = products;
        this.components = components;
        this.channels = channels;
        this.salesOffers = salesOffers;
        this.supplierOffers = supplierOffers;
        this.tx = tx;
    }

    /** Wiąże ofertę z kanału z ofertą źródłową. Dane oferty pobieramy z kanału (poza transakcją). */
    public Link link(Long supplierOfferId, String externalId) {
        return link(supplierOfferId, externalId, null);
    }

    /** {@code platform} wskazuje kanał sprzedaży; bez niego obowiązuje {@link SalesChannels#DEFAULT}. */
    public Link link(Long supplierOfferId, String externalId, Platform platform) {
        SupplierOffer supplier = supplierOffers.get(supplierOfferId);
        if (externalId == null || externalId.isBlank()) {
            throw new IllegalArgumentException("Wskaż ofertę z konta sprzedażowego.");
        }
        String id = externalId.trim();
        SalesChannel channel = channel(platform);
        var existing = salesOffers.findByChannelAndExternalId(channel.platform(), id);
        if (existing.isPresent()) {
            SalesOffer offer = existing.get();
            if (offer.getSupplierOffer() != null && offer.getSupplierOffer().getId().equals(supplierOfferId)) {
                return new Link(offer, false);
            }
            throw new IllegalStateException("Ta oferta jest już powiązana z inną ofertą źródłową.");
        }
        // W każdym kanale jedno źródło zasila najwyżej jedną zwykłą ofertę; ten sam towar można sprzedawać w kilku.
        salesOffers.findBySupplierOfferId(supplierOfferId).stream()
                .filter(other -> other.getChannel() == channel.platform()).findFirst().ifPresent(other -> {
                    throw new IllegalStateException("Ta oferta źródłowa jest już powiązana z ofertą "
                            + other.getExternalId() + " w tym kanale. Rozłącz ją, aby powiązać inną.");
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

    /**
     * Tworzy zestaw: własną ofertę z kanału złożoną z co najmniej dwóch różnych ofert źródłowych w podanych ilościach.
     * Ta sama oferta źródłowa może wchodzić do wielu zestawów i mieć też zwykłe powiązanie.
     */
    public SalesOffer createBundle(String externalId, List<ComponentRequest> request) {
        return createBundle(externalId, request, null);
    }

    public static java.math.BigDecimal validDiscount(java.math.BigDecimal rate) {
        if (rate == null) {
            return java.math.BigDecimal.ZERO;
        }
        if (rate.signum() < 0 || rate.compareTo(java.math.BigDecimal.ONE) >= 0) {
            throw new IllegalArgumentException("Rabat musi mieścić się od 0% do mniej niż 100%.");
        }
        return rate;
    }

    public SalesOffer createBundle(String externalId, List<ComponentRequest> request,
            java.math.BigDecimal discountRate) {
        return createBundle(externalId, request, discountRate, null);
    }

    public SalesOffer createBundle(String externalId, List<ComponentRequest> request,
            java.math.BigDecimal discountRate, Platform platform) {
        java.math.BigDecimal discount = validDiscount(discountRate);
        if (externalId == null || externalId.isBlank()) {
            throw new IllegalArgumentException("Wskaż ofertę z konta sprzedażowego.");
        }
        if (request == null || request.size() < 2) {
            throw new IllegalArgumentException("Zestaw musi mieć co najmniej dwa składniki.");
        }
        var seen = new HashSet<Long>();
        for (ComponentRequest c : request) {
            if (c.supplierOfferId() == null) {
                throw new IllegalArgumentException("Wskaż ofertę źródłową każdego składnika.");
            }
            if (c.quantity() < 1) {
                throw new IllegalArgumentException("Ilość składnika musi wynosić co najmniej 1.");
            }
            if (!seen.add(c.supplierOfferId())) {
                throw new IllegalArgumentException("Ta sama oferta źródłowa występuje w zestawie więcej niż raz.");
            }
        }
        List<SupplierOffer> suppliers = request.stream().map(c -> supplierOffers.get(c.supplierOfferId())).toList();
        String id = externalId.trim();
        SalesChannel channel = channel(platform);
        if (salesOffers.findByChannelAndExternalId(channel.platform(), id).isPresent()) {
            throw new IllegalStateException("Ta oferta jest już powiązana.");
        }
        ChannelOffer data = channel.listOffers().stream().filter(o -> o.externalId().equals(id)).findFirst()
                .orElseThrow(() -> new ChannelOfferNotFoundException(id));
        return tx.execute(status -> {
            Product product = new Product();
            product.setName(data.title() != null ? data.title() : "Zestaw " + id);
            product = products.save(product);
            SalesOffer offer = new SalesOffer();
            offer.setProduct(product);
            offer.setChannel(channel.platform());
            offer.setExternalId(id);
            offer.setTitle(data.title());
            offer.setCurrency(data.currency() != null ? data.currency() : "PLN");
            offer.setStatus("ACTIVE".equals(data.status()) ? SalesOfferStatus.ACTIVE : SalesOfferStatus.PAUSED);
            offer.setLastPrice(data.price());
            offer.setLastQuantity(data.quantity());
            offer.setBundleDiscountRate(discount);
            offer = salesOffers.save(offer);
            for (int i = 0; i < request.size(); i++) {
                SalesOfferComponent component = new SalesOfferComponent();
                component.setSalesOfferId(offer.getId());
                component.setSupplierOffer(suppliers.get(i));
                component.setQuantity(request.get(i).quantity());
                components.save(component);
            }
            return offer;
        });
    }

    private SalesChannel channel(Platform platform) {
        return channels.get(platform != null ? platform : SalesChannels.DEFAULT);
    }

    /** Składniki zestawów pogrupowane według id oferty sprzedażowej (zwykłe powiązania nie mają składników). */
    public Map<Long, List<SalesOfferComponent>> componentsByOffer() {
        return components.findAllByOrderByIdAsc().stream()
                .collect(Collectors.groupingBy(SalesOfferComponent::getSalesOfferId));
    }

    public List<SalesOfferComponent> components(Long salesOfferId) {
        return components.findBySalesOfferIdOrderByIdAsc(salesOfferId);
    }

    public List<SalesOffer> list() {
        return salesOffers.findAll();
    }

    /** Usuwa powiązanie razem z regułą ceny tej oferty (reguła nie ma sensu bez oferty sprzedażowej). */
    public void unlink(Long id) {
        tx.executeWithoutResult(status -> {
            SalesOffer offer = salesOffers.findById(id).orElseThrow(() -> new SalesOfferNotFoundException(id));
            priceRules.findBySalesOfferId(id).ifPresent(priceRules::delete);
            priceRules.flush();
            salesOffers.delete(offer);
        });
    }
}
