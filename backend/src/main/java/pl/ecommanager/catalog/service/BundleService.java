package pl.ecommanager.catalog.service;

import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.model.SalesOfferStatus;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferComponentRepository;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.StockPush;
import pl.ecommanager.catalog.persistence.StockPushRepository;
import pl.ecommanager.integrations.channel.SalesChannelException;
import pl.ecommanager.integrations.channel.SalesChannels;
import pl.ecommanager.pricing.service.PricePushService;

/**
 * Zestawy: gdy brakuje któregokolwiek składnika, oferta jest kończona w kanale (a nie ustawiana na stan 0);
 * wznawiamy ją ręcznie albo automatycznie po {@value #RESUME_AFTER_RUNS} kolejnych przebiegach synchronizacji, w których
 * wszystkie składniki są dostępne. Wznawiamy wyłącznie oferty, które sam zakończyliśmy.
 */
@Service
public class BundleService {
    /** Tyle kolejnych przebiegów z dostępnymi składnikami musi minąć przed automatycznym wznowieniem. */
    public static final int RESUME_AFTER_RUNS = 2;

    /** Wynik obsługi jednego zestawu w przebiegu synchronizacji. */
    public record SyncOutcome(boolean ended, boolean resumed, boolean priceSent, boolean stockSent, boolean held) {
        static final SyncOutcome NOTHING = new SyncOutcome(false, false, false, false, false);
    }

    private final SalesChannels channels;
    private final SalesOfferRepository salesOffers;
    private final SalesOfferComponentRepository components;
    private final StockPushRepository pushes;
    private final StockPushService stock;
    private final PricePushService prices;
    private final SalesOfferParts parts;
    private final TransactionTemplate tx;

    public BundleService(SalesChannels channels, SalesOfferRepository salesOffers,
            SalesOfferComponentRepository components, StockPushRepository pushes, StockPushService stock,
            PricePushService prices, SalesOfferParts parts, TransactionTemplate tx) {
        this.channels = channels;
        this.salesOffers = salesOffers;
        this.components = components;
        this.pushes = pushes;
        this.stock = stock;
        this.prices = prices;
        this.parts = parts;
        this.tx = tx;
    }

    public List<Long> bundleIds() {
        return components.bundleIds();
    }

    /** Ręczne wysłanie stanu: zwykła oferta jak dotąd, zestaw bez składnika zostaje zakończony. */
    public StockPush pushQuantity(Long id) {
        SalesOffer offer = load(id);
        if (!parts.isBundle(id)) {
            return stock.pushQuantity(id);
        }
        int quantity = stock.desiredQuantity(offer);
        if (offer.isEndedBySystem()) {
            throw new IllegalStateException(quantity > 0
                    ? "Oferta zestawu jest zakończona. Użyj przycisku „Wznów”."
                    : "Oferta zestawu jest już zakończona, bo brakuje składnika.");
        }
        return quantity == 0 ? end(offer) : stock.pushQuantity(id);
    }

    /** Ręczne wznowienie oferty zakończonej przez system: aktywacja w kanale i ustawienie stanu. */
    public StockPush resume(Long id) {
        SalesOffer offer = load(id);
        if (!parts.isBundle(id) || !offer.isEndedBySystem()) {
            throw new IllegalStateException("Ta oferta nie została zakończona z powodu braku składnika.");
        }
        int quantity = stock.desiredQuantity(offer);
        if (quantity == 0) {
            throw new IllegalStateException("Brakuje składnika zestawu, więc nie można wznowić oferty.");
        }
        try {
            channels.get(offer.getChannel()).activateOffer(offer.getExternalId());
        } catch (SalesChannelException e) {
            record(offer, StockPush.ACTIVATE, quantity, StockPush.FAILED, e.getMessage(), false);
            throw e;
        }
        StockPush activation = record(offer, StockPush.ACTIVATE, quantity, StockPush.SUCCESS, null, true);
        stock.pushQuantity(id);
        return activation;
    }

    /** Rabat zestawu (ułamek od 0 do mniej niż 1); cena i tak nie spadnie poniżej progu opłacalności. */
    public SalesOffer setDiscount(Long id, java.math.BigDecimal rate) {
        java.math.BigDecimal discount = SalesOfferService.validDiscount(rate);
        return tx.execute(status -> {
            SalesOffer offer = salesOffers.findById(id).orElseThrow(() -> new SalesOfferNotFoundException(id));
            if (!parts.isBundle(id)) {
                throw new IllegalStateException("Rabat można ustawić tylko dla zestawu.");
            }
            offer.setBundleDiscountRate(discount);
            return offer;
        });
    }

    public SalesOffer setAutoResume(Long id, boolean enabled) {
        return tx.execute(status -> {
            SalesOffer offer = salesOffers.findById(id).orElseThrow(() -> new SalesOfferNotFoundException(id));
            offer.setAutoResume(enabled);
            offer.setResumeStreak(0);
            return offer;
        });
    }

    /**
     * Obsługa zestawu w przebiegu z włączoną wysyłką. Brak albo nieaktualne dane wstrzymują działania (held), a błąd
     * kanału jest rzucany dalej. Cenę i stan wysyłamy tylko wtedy, gdy zmieniły się od ostatniej wysyłki.
     */
    public SyncOutcome sync(Long id) {
        SalesOffer offer = load(id);
        int quantity;
        try {
            quantity = stock.desiredQuantity(offer);
        } catch (IllegalStateException e) {
            return new SyncOutcome(false, false, false, false, true);
        }
        if (offer.isEndedBySystem()) {
            if (quantity == 0 || !offer.isAutoResume()) {
                if (offer.getResumeStreak() != 0) {
                    setStreak(id, 0);
                }
                return SyncOutcome.NOTHING;
            }
            int streak = offer.getResumeStreak() + 1;
            if (streak >= RESUME_AFTER_RUNS) {
                resume(id);
                return new SyncOutcome(false, true, false, true, false);
            }
            setStreak(id, streak);
            return SyncOutcome.NOTHING;
        }
        if (quantity == 0) {
            end(offer);
            return new SyncOutcome(true, false, false, false, false);
        }
        boolean held = false;
        boolean priceSent = false;
        boolean stockSent = false;
        try {
            priceSent = prices.pushPriceIfChanged(id).isPresent();
        } catch (IllegalStateException e) {
            held = true;
        }
        try {
            stockSent = stock.pushQuantityIfChanged(id).isPresent();
        } catch (IllegalStateException e) {
            held = true;
        }
        return new SyncOutcome(false, false, priceSent, stockSent, held);
    }

    private StockPush end(SalesOffer offer) {
        try {
            channels.get(offer.getChannel()).endOffer(offer.getExternalId());
        } catch (SalesChannelException e) {
            record(offer, StockPush.END, 0, StockPush.FAILED, e.getMessage(), false);
            throw e;
        }
        return record(offer, StockPush.END, 0, StockPush.SUCCESS, null, true);
    }

    private SalesOffer load(Long id) {
        return tx.execute(status -> salesOffers.findById(id).orElseThrow(() -> new SalesOfferNotFoundException(id)));
    }

    private void setStreak(Long id, int streak) {
        tx.executeWithoutResult(status -> salesOffers.findById(id).orElseThrow().setResumeStreak(streak));
    }

    private StockPush record(SalesOffer offer, String action, int quantity, String result, String error,
            boolean applied) {
        return tx.execute(status -> {
            StockPush push = new StockPush();
            push.setSalesOfferId(offer.getId());
            push.setAction(action);
            push.setPreviousQuantity(offer.getLastQuantity());
            push.setQuantity(quantity);
            push.setStatus(result);
            push.setError(error);
            if (applied) {
                SalesOffer managed = salesOffers.findById(offer.getId()).orElseThrow();
                managed.setLastPushedAt(Instant.now());
                managed.setResumeStreak(0);
                if (StockPush.END.equals(action)) {
                    managed.setEndedBySystem(true);
                    managed.setStatus(SalesOfferStatus.CLOSED);
                    managed.setLastQuantity(0);
                } else {
                    managed.setEndedBySystem(false);
                    managed.setStatus(SalesOfferStatus.ACTIVE);
                    managed.setLastQuantity(0);
                }
            }
            return pushes.save(push);
        });
    }
}
