package pl.ecommanager.pricing.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.service.ObservationFreshness;
import pl.ecommanager.catalog.service.SalesOfferNotFoundException;
import pl.ecommanager.catalog.service.SalesOfferParts;
import pl.ecommanager.integrations.channel.SalesChannelException;
import pl.ecommanager.integrations.channel.SalesChannels;
import pl.ecommanager.pricing.persistence.PricePush;
import pl.ecommanager.pricing.persistence.PricePushRepository;

/** Wysyła wyliczoną cenę powiązania do kanału sprzedaży i zapisuje historię prób. */
@Service
public class PricePushService {
    private final PriceRuleService prices;
    private final SalesChannels channels;
    private final SalesOfferRepository salesOffers;
    private final PricePushRepository pushes;
    private final TransactionTemplate tx;
    private final ObservationFreshness freshness;
    private final SalesOfferParts parts;

    public PricePushService(PriceRuleService prices, SalesChannels channels, SalesOfferRepository salesOffers,
            PricePushRepository pushes, TransactionTemplate tx, ObservationFreshness freshness, SalesOfferParts parts) {
        this.parts = parts;
        this.freshness = freshness;
        this.prices = prices;
        this.channels = channels;
        this.salesOffers = salesOffers;
        this.pushes = pushes;
        this.tx = tx;
    }

    /**
     * Wysyła cenę z aktualnego wyliczenia. Brak wyliczenia kończy się IllegalStateException bez wywołania kanału.
     * Wywołanie kanału odbywa się poza transakcją; błąd kanału jest zapisany w historii i rzucany dalej.
     */
    public PricePush pushPrice(Long salesOfferId) {
        return push(salesOfferId, false).orElseThrow();
    }

    /** Jak pushPrice, ale nic nie wysyła (Optional.empty), gdy wyliczona cena równa się ostatniej znanej cenie oferty. */
    public java.util.Optional<PricePush> pushPriceIfChanged(Long salesOfferId) {
        return push(salesOfferId, true);
    }

    private java.util.Optional<PricePush> push(Long salesOfferId, boolean onlyIfChanged) {
        PriceRuleService.Overview overview = prices.overview(salesOfferId);
        if (overview.calculation() == null) {
            throw new IllegalStateException(overview.calculationError() != null ? overview.calculationError()
                    : "Brak wyliczonej ceny.");
        }
        SalesOffer linked = tx.execute(status -> salesOffers.findById(salesOfferId)
                .orElseThrow(() -> new SalesOfferNotFoundException(salesOfferId)));
        var sources = parts.of(linked);
        if (sources.isEmpty()) {
            freshness.require(null);
        }
        sources.forEach(part -> freshness.require(part.supplier().getLastObservedAt()));
        BigDecimal price = overview.calculation().price().setScale(2, RoundingMode.HALF_UP);
        if (onlyIfChanged && linked.getLastPrice() != null && linked.getLastPrice().compareTo(price) == 0) {
            return java.util.Optional.empty();
        }
        SalesOffer offer = tx.execute(status -> salesOffers.findById(salesOfferId)
                .orElseThrow(() -> new SalesOfferNotFoundException(salesOfferId)));
        try {
            channels.get(offer.getChannel()).updatePrice(offer.getExternalId(), price, offer.getCurrency());
        } catch (SalesChannelException e) {
            record(offer, price, PricePush.FAILED, e.getMessage(), false);
            throw e;
        }
        return java.util.Optional.of(record(offer, price, PricePush.SUCCESS, null, true));
    }

    public List<PricePush> history(Long salesOfferId) {
        if (!salesOffers.existsById(salesOfferId)) {
            throw new SalesOfferNotFoundException(salesOfferId);
        }
        return pushes.findTop50BySalesOfferIdOrderByIdDesc(salesOfferId);
    }

    private PricePush record(SalesOffer offer, BigDecimal price, String status, String error, boolean applied) {
        return tx.execute(s -> {
            PricePush push = new PricePush();
            push.setSalesOfferId(offer.getId());
            push.setPreviousPrice(offer.getLastPrice());
            push.setPrice(price);
            push.setCurrency(offer.getCurrency());
            push.setStatus(status);
            push.setError(error);
            if (applied) {
                SalesOffer managed = salesOffers.findById(offer.getId()).orElseThrow();
                managed.setLastPrice(price);
                managed.setLastPushedAt(Instant.now());
            }
            return pushes.save(push);
        });
    }
}
