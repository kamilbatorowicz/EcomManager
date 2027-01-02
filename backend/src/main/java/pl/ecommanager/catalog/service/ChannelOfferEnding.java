package pl.ecommanager.catalog.service;

import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.catalog.model.SalesOfferStatus;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.StockPush;
import pl.ecommanager.catalog.persistence.StockPushRepository;
import pl.ecommanager.integrations.channel.SalesChannel;
import pl.ecommanager.integrations.channel.SalesChannelException;
import pl.ecommanager.integrations.channel.SalesChannels;

/**
 * Ręczne zakończenie oferty w kanale (przycisk „Zakończ ofertę”). Działa też dla ofert niepowiązanych.
 * Jeśli oferta jest powiązana, powiązanie zostaje zamknięte i trafia do historii, a synchronizacja je pomija.
 * Ręcznie zakończonej oferty system nie wznawia.
 */
@Service
public class ChannelOfferEnding {
    private final SalesChannels channels;
    private final SalesOfferRepository salesOffers;
    private final StockPushRepository pushes;
    private final TransactionTemplate tx;

    public ChannelOfferEnding(SalesChannels channels, SalesOfferRepository salesOffers, StockPushRepository pushes,
            TransactionTemplate tx) {
        this.channels = channels;
        this.salesOffers = salesOffers;
        this.pushes = pushes;
        this.tx = tx;
    }

    public void end(Platform platform, String externalId) {
        SalesChannel channel = channels.get(platform);
        Long linkId = tx.execute(status -> salesOffers
                .findByChannelAndExternalId(platform, externalId).map(SalesOffer::getId).orElse(null));
        try {
            channel.endOffer(externalId);
        } catch (SalesChannelException e) {
            if (linkId != null) {
                record(linkId, StockPush.END, 0, StockPush.FAILED, e.getMessage());
            }
            throw e;
        }
        if (linkId != null) {
            tx.executeWithoutResult(status -> {
                SalesOffer offer = salesOffers.findById(linkId).orElseThrow();
                int previous = offer.getLastQuantity() == null ? 0 : offer.getLastQuantity();
                offer.setStatus(SalesOfferStatus.CLOSED);
                offer.setEndedBySystem(false);
                offer.setAutoResume(false);
                offer.setResumeStreak(0);
                offer.setLastQuantity(0);
                offer.setLastPushedAt(Instant.now());
                StockPush push = new StockPush();
                push.setSalesOfferId(linkId);
                push.setAction(StockPush.END);
                push.setPreviousQuantity(previous);
                push.setQuantity(0);
                push.setStatus(StockPush.SUCCESS);
                pushes.save(push);
            });
        }
    }

    private void record(Long salesOfferId, String action, int quantity, String result, String error) {
        tx.executeWithoutResult(status -> {
            StockPush push = new StockPush();
            push.setSalesOfferId(salesOfferId);
            push.setAction(action);
            push.setQuantity(quantity);
            push.setStatus(result);
            push.setError(error);
            pushes.save(push);
        });
    }
}
