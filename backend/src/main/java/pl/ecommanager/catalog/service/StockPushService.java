package pl.ecommanager.catalog.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.model.ObservationStatus;
import pl.ecommanager.catalog.persistence.OfferObservation;
import pl.ecommanager.catalog.persistence.OfferObservationRepository;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.StockPush;
import pl.ecommanager.catalog.persistence.StockPushRepository;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.integrations.channel.SalesChannelException;
import pl.ecommanager.integrations.channel.SalesChannels;
import pl.ecommanager.orders.service.OrderService;

/** Wysyła stan magazynowy oferty źródłowej do powiązanej oferty w kanale i zapisuje historię prób. */
@Service
public class StockPushService {
    private final SalesChannels channels;
    private final SalesOfferRepository salesOffers;
    private final OfferObservationRepository observations;
    private final StockPushRepository pushes;
    private final TransactionTemplate tx;
    private final ObservationFreshness freshness;
    private final SalesOfferParts parts;
    private final OrderService orders;

    public StockPushService(SalesChannels channels, SalesOfferRepository salesOffers,
            OfferObservationRepository observations, StockPushRepository pushes, TransactionTemplate tx,
            ObservationFreshness freshness, SalesOfferParts parts, OrderService orders) {
        this.orders = orders;
        this.freshness = freshness;
        this.parts = parts;
        this.channels = channels;
        this.salesOffers = salesOffers;
        this.observations = observations;
        this.pushes = pushes;
        this.tx = tx;
    }

    /**
     * Stan z ostatniej obserwacji: zniknięcie oferty źródłowej albo brak dostępności daje 0. Gdy nie da się ustalić
     * stanu (brak obserwacji, błąd odczytu, brak liczby sztuk), nic nie jest wysyłane (IllegalStateException).
     */
    public StockPush pushQuantity(Long salesOfferId) {
        return push(salesOfferId, false).orElseThrow();
    }

    /** Jak pushQuantity, ale nic nie wysyła (Optional.empty), gdy stan jest taki sam jak ostatnio znany w ofercie. */
    public java.util.Optional<StockPush> pushQuantityIfChanged(Long salesOfferId) {
        return push(salesOfferId, true);
    }

    private java.util.Optional<StockPush> push(Long salesOfferId, boolean onlyIfChanged) {
        SalesOffer offer = tx.execute(status -> salesOffers.findById(salesOfferId)
                .orElseThrow(() -> new SalesOfferNotFoundException(salesOfferId)));
        int quantity = quantityFor(offer);
        if (onlyIfChanged && offer.getLastQuantity() != null && offer.getLastQuantity() == quantity) {
            return java.util.Optional.empty();
        }
        try {
            channels.get(offer.getChannel()).updateQuantity(offer.getExternalId(), quantity);
        } catch (SalesChannelException e) {
            record(offer, quantity, StockPush.FAILED, e.getMessage(), false);
            throw e;
        }
        return java.util.Optional.of(record(offer, quantity, StockPush.SUCCESS, null, true));
    }

    public List<StockPush> history(Long salesOfferId) {
        if (!salesOffers.existsById(salesOfferId)) {
            throw new SalesOfferNotFoundException(salesOfferId);
        }
        return pushes.findTop50BySalesOfferIdOrderByIdDesc(salesOfferId);
    }

    /**
     * Stan, jaki oferta powinna mieć: dla zestawu najmniejsza całkowita liczba kompletów, jaką pozwalają złożyć
     * składniki (min z stanów podzielonych przez ilości). Brakujący składnik daje 0.
     */
    public int desiredQuantity(SalesOffer offer) {
        return quantityFor(offer);
    }

    private int quantityFor(SalesOffer offer) {
        List<SalesOfferParts.Part> sources = parts.of(offer);
        if (sources.isEmpty()) {
            throw new IllegalStateException("Oferta nie jest powiązana z ofertą źródłową.");
        }
        // Sprzedane, a jeszcze niekupione u źródła sztuki są zarezerwowane i nie wchodzą do stanu oferty.
        Map<Long, Integer> reserved = orders.reservedBySupplier();
        int result = Integer.MAX_VALUE;
        for (SalesOfferParts.Part part : sources) {
            freshness.require(part.supplier().getLastObservedAt());
            int available = Math.max(0, wantedQuantity(part.supplier()) - reserved.getOrDefault(part.supplier().getId(), 0));
            result = Math.min(result, available / part.quantity());
        }
        return result;
    }

    private int wantedQuantity(SupplierOffer supplier) {
        OfferObservation last = observations
                .findFirstBySupplierOfferIdOrderByObservedAtDesc(supplier.getId())
                .orElseThrow(() -> new IllegalStateException("Brak odczytu oferty źródłowej. Odśwież ofertę źródłową."));
        if (last.getStatus() == ObservationStatus.NOT_FOUND || last.getStatus() == ObservationStatus.UNAVAILABLE) {
            return 0;
        }
        if (last.getStatus() != ObservationStatus.OK) {
            throw new IllegalStateException("Ostatni odczyt oferty źródłowej zakończył się błędem. Odśwież ofertę źródłową.");
        }
        if (Boolean.FALSE.equals(last.getAvailable())) {
            return 0;
        }
        if (last.getQuantity() == null) {
            throw new IllegalStateException("Dostawca nie podaje liczby sztuk, więc nie można ustalić stanu.");
        }
        return Math.max(0, last.getQuantity());
    }

    private StockPush record(SalesOffer offer, int quantity, String status, String error, boolean applied) {
        return tx.execute(s -> {
            StockPush push = new StockPush();
            push.setSalesOfferId(offer.getId());
            push.setPreviousQuantity(offer.getLastQuantity());
            push.setQuantity(quantity);
            push.setStatus(status);
            push.setError(error);
            if (applied) {
                SalesOffer managed = salesOffers.findById(offer.getId()).orElseThrow();
                managed.setLastQuantity(quantity);
                managed.setLastPushedAt(Instant.now());
            }
            return pushes.save(push);
        });
    }
}
