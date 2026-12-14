package pl.ecommanager.catalog.service;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pl.ecommanager.catalog.model.ObservationStatus;
import pl.ecommanager.catalog.model.SupplierOfferStatus;
import pl.ecommanager.catalog.persistence.OfferObservation;
import pl.ecommanager.catalog.persistence.OfferObservationRepository;
import pl.ecommanager.catalog.persistence.Product;
import pl.ecommanager.catalog.persistence.ProductRepository;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.catalog.persistence.SupplierOfferRepository;
import pl.ecommanager.integrations.source.InvalidSourceUrlException;
import pl.ecommanager.integrations.source.OfferNotFoundException;
import pl.ecommanager.integrations.source.SourceOffer;
import pl.ecommanager.integrations.source.SourceRef;
import pl.ecommanager.integrations.source.SourceTemporaryException;
import pl.ecommanager.integrations.source.SupplierSource;
import pl.ecommanager.integrations.source.SupplierSources;
import pl.ecommanager.jobs.model.ExecutionStatus;
import pl.ecommanager.jobs.model.JobType;
import pl.ecommanager.jobs.persistence.SyncExecution;
import pl.ecommanager.jobs.persistence.SyncExecutionRepository;

/** Rejestrowanie ofert dostawców po linku i odświeżanie ich danych. Zapytanie do źródła jest poza transakcją. */
@Service
public class SupplierOfferService {
    public record Registration(SupplierOffer offer, OfferObservation observation, boolean created) {
    }

    public record Refresh(SupplierOffer offer, RefreshOutcome outcome, OfferObservation latest) {
    }

    private static final int MAX_FETCH_ATTEMPTS = 3;

    private final SupplierSources sources;
    private final SupplierOfferRepository offers;
    private final ProductRepository products;
    private final OfferObservationRepository observations;
    private final SyncExecutionRepository executions;
    private final TransactionTemplate tx;
    private final long retryDelayMs;

    public SupplierOfferService(SupplierSources sources, SupplierOfferRepository offers, ProductRepository products,
            OfferObservationRepository observations, SyncExecutionRepository executions, TransactionTemplate tx,
            @Value("${source.retry-delay-ms:500}") long retryDelayMs) {
        this.retryDelayMs = retryDelayMs;
        this.sources = sources;
        this.offers = offers;
        this.products = products;
        this.observations = observations;
        this.executions = executions;
        this.tx = tx;
    }

    public Registration register(String rawUrl) {
        URI uri = parseUri(rawUrl);
        SupplierSource source = sources.resolve(uri);
        SourceRef ref = source.parse(uri);
        var existing = offers.findByPlatformAndExternalId(source.platform(), ref.externalId());
        if (existing.isPresent()) {
            SupplierOffer offer = existing.get();
            return new Registration(offer,
                    observations.findFirstBySupplierOfferIdOrderByObservedAtDesc(offer.getId()).orElse(null), false);
        }
        SourceOffer data = fetchWithRetry(source, ref.externalId());
        return tx.execute(status -> {
            Product product = new Product();
            product.setName(data.title());
            product.setEan(data.ean());
            product = products.save(product);

            SupplierOffer offer = new SupplierOffer();
            offer.setProduct(product);
            offer.setPlatform(source.platform());
            offer.setExternalId(ref.externalId());
            offer.setUrl(rawUrl.trim());
            applyData(offer, data);
            offer.setLastObservedAt(Instant.now());
            offer = offers.save(offer);
            return new Registration(offer, saveObservation(offer, data), true);
        });
    }

    public Refresh refresh(Long id) {
        SupplierOffer offer = get(id);
        SupplierSource source = sources.forPlatform(offer.getPlatform());
        Instant started = Instant.now();
        try {
            SourceOffer data = fetchWithRetry(source, offer.getExternalId());
            return tx.execute(status -> {
                SupplierOffer current = offers.findById(id).orElseThrow();
                OfferObservation last = observations.findFirstBySupplierOfferIdOrderByObservedAtDesc(id).orElse(null);
                boolean changed = last == null || last.getStatus() != ObservationStatus.OK || differs(last, data);
                applyData(current, data);
                current.setLastObservedAt(Instant.now());
                offers.save(current);
                OfferObservation latest = changed ? saveObservation(current, data) : last;
                record(id, started, ExecutionStatus.SUCCESS, 200, changed ? "Zmiana danych." : "Bez zmian.");
                return new Refresh(current, changed ? RefreshOutcome.CHANGED : RefreshOutcome.UNCHANGED, latest);
            });
        } catch (OfferNotFoundException e) {
            return tx.execute(status -> {
                SupplierOffer current = offers.findById(id).orElseThrow();
                OfferObservation last = observations.findFirstBySupplierOfferIdOrderByObservedAtDesc(id).orElse(null);
                boolean already = current.getStatus() == SupplierOfferStatus.UNAVAILABLE && last != null
                        && last.getStatus() == ObservationStatus.NOT_FOUND;
                current.setStatus(SupplierOfferStatus.UNAVAILABLE);
                current.setLastObservedAt(Instant.now());
                offers.save(current);
                OfferObservation latest = last;
                if (!already) {
                    OfferObservation o = new OfferObservation();
                    o.setSupplierOffer(current);
                    o.setObservedAt(Instant.now());
                    o.setStatus(ObservationStatus.NOT_FOUND);
                    o.setAvailable(false);
                    o.setErrorMessage(e.getMessage());
                    latest = observations.save(o);
                }
                record(id, started, ExecutionStatus.SUCCESS, 404, e.getMessage());
                return new Refresh(current, RefreshOutcome.UNAVAILABLE, latest);
            });
        } catch (SourceTemporaryException e) {
            record(id, started, ExecutionStatus.FAILED, e.httpStatus(), e.getMessage());
            throw e;
        }
    }

    /**
     * Odczyt z ponowieniami: przy chwilowym błędzie źródła (429, timeout) próbujemy do trzech razy, z rosnącą przerwą.
     * Oferta, której nie ma (OfferNotFoundException), i inne błędy nie są ponawiane. Odczyt niczego nie zmienia,
     * więc ponowienie jest bezpieczne.
     */
    private SourceOffer fetchWithRetry(SupplierSource source, String externalId) {
        for (int attempt = 1; ; attempt++) {
            try {
                return source.fetch(externalId);
            } catch (SourceTemporaryException e) {
                if (attempt >= MAX_FETCH_ATTEMPTS) {
                    throw e;
                }
                pause(attempt);
            }
        }
    }

    private void pause(int attempt) {
        if (retryDelayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(retryDelayMs * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SourceTemporaryException("Przerwano odczyt oferty źródłowej.", null);
        }
    }

    public SupplierOffer get(Long id) {
        return offers.findById(id).orElseThrow(() -> new SupplierOfferNotFoundException(id));
    }

    public List<SupplierOffer> list() {
        return offers.findAll();
    }

    public List<OfferObservation> history(Long id) {
        get(id);
        return observations.findBySupplierOfferIdOrderByObservedAtDescIdDesc(id);
    }

    public OfferObservation latest(Long id) {
        return observations.findFirstBySupplierOfferIdOrderByObservedAtDesc(id).orElse(null);
    }

    private void record(Long id, Instant started, ExecutionStatus status, Integer http, String message) {
        SyncExecution e = new SyncExecution();
        e.setJobType(JobType.SUPPLIER_REFRESH);
        e.setTargetId(id);
        e.setStatus(status);
        e.setStartedAt(started);
        e.setFinishedAt(Instant.now());
        e.setHttpStatus(http);
        e.setMessage(message);
        executions.save(e);
    }

    private boolean differs(OfferObservation last, SourceOffer data) {
        return last.getPrice() == null || data.price() == null || last.getPrice().compareTo(data.price()) != 0
                || !Objects.equals(last.getQuantity(), data.quantity())
                || !Objects.equals(last.getAvailable(), data.available())
                || !Objects.equals(last.getHandlingTimeDays(), data.handlingTimeDays())
                || !Objects.equals(last.getCurrency(), data.currency());
    }

    private void applyData(SupplierOffer offer, SourceOffer data) {
        offer.setTitle(data.title());
        offer.setSellerId(data.sellerId());
        offer.setCurrency(data.currency());
        offer.setStatus(data.available() ? SupplierOfferStatus.ACTIVE : SupplierOfferStatus.UNAVAILABLE);
    }

    private OfferObservation saveObservation(SupplierOffer offer, SourceOffer data) {
        OfferObservation o = new OfferObservation();
        o.setSupplierOffer(offer);
        o.setObservedAt(Instant.now());
        o.setStatus(ObservationStatus.OK);
        o.setPrice(data.price());
        o.setCurrency(data.currency());
        o.setAvailable(data.available());
        o.setQuantity(data.quantity());
        o.setHandlingTimeDays(data.handlingTimeDays());
        return observations.save(o);
    }

    private URI parseUri(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidSourceUrlException("Podaj adres oferty.");
        }
        try {
            URI uri = new URI(raw.trim());
            if (uri.getHost() == null || !("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme()))) {
                throw new InvalidSourceUrlException("Adres musi zaczynać się od https://.");
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new InvalidSourceUrlException("Niepoprawny adres URL.");
        }
    }
}
