package pl.ecommanager.orders.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.service.SalesOfferParts;
import pl.ecommanager.integrations.channel.ChannelOrderLine;
import pl.ecommanager.integrations.channel.SalesChannel;
import pl.ecommanager.integrations.channel.SalesChannels;
import pl.ecommanager.integrations.channel.OptionalChannel;
import pl.ecommanager.integrations.channel.SalesChannelException;
import pl.ecommanager.orders.persistence.SourceOrder;
import pl.ecommanager.orders.persistence.SourceOrderRepository;

/**
 * Sprzedaże do zakupu u dostawcy. Sprzedana, a jeszcze niezamówiona u źródła sztuka jest zarezerwowana: stan oferty
 * to stan dostawcy minus rezerwacje. Rezerwację zdejmuje oznaczenie zakupu albo upływ okna rezerwacji.
 */
@Service
public class OrderService {
    public enum State { PENDING, PURCHASED, EXPIRED }

    public record ImportResult(int fetched, int added, int removed, int unknownOffers, List<String> problems) {
    }

    public record ComponentView(Long supplierOfferId, String title, String externalId, String url, int units) {
    }

    public record OrderView(Long id, Long salesOfferId, Platform channel, String title, String externalId, int quantity,
            Instant orderedAt, Instant expiresAt, Instant purchasedAt, State state, List<ComponentView> components) {
    }

    /** Tyle czasu wstecz zamówienia są wczytywane i pokazywane. */
    private static final Duration SHOWN = Duration.ofDays(14);

    private final SalesChannels channels;
    private final SalesOfferRepository salesOffers;
    private final SourceOrderRepository orders;
    private final SalesOfferParts parts;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Duration window;

    public OrderService(SalesChannels channels, SalesOfferRepository salesOffers, SourceOrderRepository orders,
            SalesOfferParts parts, TransactionTemplate tx, Clock clock,
            @Value("${orders.reservation-hours:24}") int reservationHours) {
        if (reservationHours < 1) {
            throw new IllegalArgumentException("Okno rezerwacji musi mieć co najmniej godzinę.");
        }
        this.channels = channels;
        this.salesOffers = salesOffers;
        this.orders = orders;
        this.parts = parts;
        this.tx = tx;
        this.clock = clock;
        this.window = Duration.ofHours(reservationHours);
    }

    public Duration reservationWindow() {
        return window;
    }

    /** Okres, z którego pobieramy zamówienia: okno rezerwacji z zapasem na opóźnione zmiany (np. anulowania). */
    private Instant lookbackStart() {
        return clock.instant().minus(window).minus(Duration.ofDays(2));
    }

    /**
     * Pobiera zamówienia z kanału i zapisuje nowe pozycje swoich ofert. Pozycje, które zniknęły z odpowiedzi
     * (zamówienie anulowane), a nie zostały oznaczone jako kupione, są usuwane, więc rezerwacja się zwalnia.
     * Ponowny import niczego nie dubluje: pozycję rozpoznaje identyfikator z kanału.
     */
    public ImportResult importOrders() {
        Instant since = lookbackStart();
        Map<Platform, List<ChannelOrderLine>> fetched = new EnumMap<>(Platform.class);
        List<String> problems = new ArrayList<>();
        RuntimeException failure = null;
        for (SalesChannel channel : channels.all()) {
            if (channel instanceof OptionalChannel optional && !optional.configured()) {
                continue;
            }
            try {
                fetched.put(channel.platform(), channel.listOrders(since));
            } catch (SalesChannelException | IllegalStateException e) {
                // Błąd jednego sklepu nie blokuje pozostałych.
                failure = failure == null ? e : failure;
                problems.add(channel.platform() + ": " + e.getMessage());
            }
        }
        if (fetched.isEmpty() && failure != null) {
            throw failure;
        }
        return tx.execute(status -> {
            List<SalesOffer> all = salesOffers.findAll();
            Map<String, SourceOrder> existing = orders
                    .findByOrderedAtGreaterThanEqualOrderByOrderedAtDescIdDesc(since).stream()
                    .collect(Collectors.toMap(SourceOrder::getExternalLineId, Function.identity(), (a, b) -> a));
            Set<String> seen = new HashSet<>();
            int added = 0;
            int unknown = 0;
            int total = 0;
            for (var entry : fetched.entrySet()) {
                // Numer oferty jest unikalny tylko w obrębie kanału, więc dopasowujemy osobno dla każdego.
                Map<String, SalesOffer> byExternalId = all.stream().filter(o -> o.getChannel() == entry.getKey())
                        .collect(Collectors.toMap(SalesOffer::getExternalId, Function.identity(), (a, b) -> a));
                for (ChannelOrderLine line : entry.getValue()) {
                    total++;
                    seen.add(line.lineId());
                    SalesOffer offer = byExternalId.get(line.externalId());
                    if (offer == null) {
                        unknown++;
                        continue;
                    }
                    if (existing.containsKey(line.lineId())) {
                        continue;
                    }
                    SourceOrder order = new SourceOrder();
                    order.setExternalLineId(line.lineId());
                    order.setSalesOfferId(offer.getId());
                    order.setOrderedAt(line.orderedAt());
                    order.setQuantity(line.quantity());
                    orders.save(order);
                    added++;
                }
            }
            // Pozycji z kanału, którego nie udało się odczytać, nie ruszamy.
            Set<Long> notRead = all.stream().filter(o -> !fetched.containsKey(o.getChannel())).map(SalesOffer::getId)
                    .collect(Collectors.toSet());
            int removed = 0;
            for (SourceOrder old : existing.values()) {
                if (!seen.contains(old.getExternalLineId()) && old.getPurchasedAt() == null
                        && !notRead.contains(old.getSalesOfferId())) {
                    orders.delete(old);
                    removed++;
                }
            }
            return new ImportResult(total, added, removed, unknown, problems);
        });
    }

    /** Sztuki towaru dostawcy zarezerwowane przez niezamówione jeszcze sprzedaże (zestaw razy ilość składnika). */
    public Map<Long, Integer> reservedBySupplier() {
        Instant cutoff = clock.instant().minus(window);
        Map<Long, Integer> result = new HashMap<>();
        for (SourceOrder order : orders.findByPurchasedAtIsNullAndOrderedAtGreaterThanEqual(cutoff)) {
            salesOffers.findById(order.getSalesOfferId()).ifPresent(offer -> {
                for (SalesOfferParts.Part part : parts.of(offer)) {
                    result.merge(part.supplier().getId(), order.getQuantity() * part.quantity(), Integer::sum);
                }
            });
        }
        return result;
    }

    public int reservedUnits(Long supplierOfferId) {
        return reservedBySupplier().getOrDefault(supplierOfferId, 0);
    }

    /**
     * Dostawcy, których stan trzeba przeliczyć po zmianie rezerwacji: wszyscy, którzy mieli zamówienia w oknie
     * pobierania (także te, których rezerwacja dopiero wygasła).
     */
    public Set<Long> recentSupplierIds() {
        Set<Long> result = new HashSet<>();
        for (SourceOrder order : orders.findByOrderedAtGreaterThanEqualOrderByOrderedAtDescIdDesc(lookbackStart())) {
            salesOffers.findById(order.getSalesOfferId())
                    .ifPresent(offer -> parts.of(offer).forEach(p -> result.add(p.supplier().getId())));
        }
        return result;
    }

    public List<OrderView> list() {
        Instant from = clock.instant().minus(SHOWN);
        List<SourceOrder> lines = orders.findByOrderedAtGreaterThanEqualOrderByOrderedAtDescIdDesc(from);
        // findById wczytuje ofertę źródłową razem z ofertą (EntityGraph), czego findAllById nie robi.
        Map<Long, SalesOffer> offers = new HashMap<>();
        for (Long id : lines.stream().map(SourceOrder::getSalesOfferId).collect(Collectors.toSet())) {
            salesOffers.findById(id).ifPresent(o -> offers.put(id, o));
        }
        List<OrderView> result = new ArrayList<>();
        for (SourceOrder order : lines) {
            result.add(view(order, offers.get(order.getSalesOfferId())));
        }
        return result;
    }

    public OrderView purchased(Long id, boolean purchased) {
        SourceOrder order = orders.findById(id).orElseThrow(() -> new OrderNotFoundException(id));
        if (purchased && order.getPurchasedAt() == null) {
            order.setPurchasedAt(clock.instant());
        } else if (!purchased) {
            order.setPurchasedAt(null);
        }
        orders.save(order);
        return view(order, salesOffers.findById(order.getSalesOfferId()).orElse(null));
    }

    private OrderView view(SourceOrder order, SalesOffer offer) {
        Instant expires = order.getOrderedAt().plus(window);
        State state = order.getPurchasedAt() != null ? State.PURCHASED
                : (expires.isAfter(clock.instant()) ? State.PENDING : State.EXPIRED);
        List<ComponentView> components = offer == null ? List.of() : parts.of(offer).stream()
                .map(p -> new ComponentView(p.supplier().getId(), p.supplier().getTitle(),
                        p.supplier().getExternalId(), p.supplier().getUrl(), order.getQuantity() * p.quantity()))
                .toList();
        return new OrderView(order.getId(), order.getSalesOfferId(), offer == null ? null : offer.getChannel(),
                offer == null ? null : offer.getTitle(),
                offer == null ? null : offer.getExternalId(), order.getQuantity(), order.getOrderedAt(), expires,
                order.getPurchasedAt(), state, components);
    }
}
