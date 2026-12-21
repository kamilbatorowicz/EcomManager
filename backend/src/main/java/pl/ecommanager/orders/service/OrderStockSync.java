package pl.ecommanager.orders.service;

import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Component;
import pl.ecommanager.catalog.model.SalesOfferStatus;
import pl.ecommanager.catalog.persistence.SalesOfferComponentRepository;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.service.BundleService;
import pl.ecommanager.catalog.service.SalesOfferParts;
import pl.ecommanager.catalog.service.StockPushService;
import pl.ecommanager.integrations.channel.SalesChannelException;

/** Przeliczenie i wysłanie stanu ofert po zmianie rezerwacji (nowe zamówienie, zakup u źródła). */
@Component
public class OrderStockSync {
    public record Result(int sent, List<String> problems) {
    }

    private final SalesOfferRepository salesOffers;
    private final SalesOfferParts parts;
    private final SalesOfferComponentRepository components;
    private final StockPushService stock;
    private final BundleService bundles;

    public OrderStockSync(SalesOfferRepository salesOffers, SalesOfferParts parts, SalesOfferComponentRepository components, StockPushService stock,
            BundleService bundles) {
        this.salesOffers = salesOffers;
        this.parts = parts;
        this.components = components;
        this.stock = stock;
        this.bundles = bundles;
    }

    /** Wysyła stan ofert własnych powiązanych z podanymi ofertami źródłowymi (rezerwacja jest wspólna dla źródła). */
    public Result pushForSuppliers(Collection<Long> supplierOfferIds, Collection<Long> alsoSalesOfferIds) {
        java.util.Set<Long> ids = new java.util.LinkedHashSet<>(alsoSalesOfferIds);
        for (Long supplierId : supplierOfferIds) {
            salesOffers.findBySupplierOfferId(supplierId).forEach(o -> ids.add(o.getId()));
            components.findBySupplierOfferId(supplierId).forEach(c -> ids.add(c.getSalesOfferId()));
        }
        return push(ids);
    }

    /** Wysyła stan ofert o podanych id (zwykłe ofert przez stan, zestawy przez ich obsługę). Błąd jednej nie psuje reszty. */
    public Result push(Collection<Long> salesOfferIds) {
        int sent = 0;
        List<String> problems = new java.util.ArrayList<>();
        for (Long id : salesOfferIds) {
            var offer = salesOffers.findById(id).orElse(null);
            if (offer == null || offer.getStatus() == SalesOfferStatus.CLOSED) {
                continue;
            }
            try {
                if (parts.isBundle(id)) {
                    sent += bundles.sync(id).stockSent() ? 1 : 0;
                } else {
                    sent += stock.pushQuantityIfChanged(id).isPresent() ? 1 : 0;
                }
            } catch (IllegalStateException | SalesChannelException e) {
                problems.add("oferta #" + id + ": " + e.getMessage());
            }
        }
        return new Result(sent, problems);
    }
}
