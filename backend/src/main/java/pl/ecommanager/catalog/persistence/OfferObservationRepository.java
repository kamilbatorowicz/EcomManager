package pl.ecommanager.catalog.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OfferObservationRepository extends JpaRepository<OfferObservation, Long> {
    List<OfferObservation> findBySupplierOfferIdOrderByObservedAtDescIdDesc(Long supplierOfferId);

    Optional<OfferObservation> findFirstBySupplierOfferIdOrderByObservedAtDesc(Long supplierOfferId);

    List<OfferObservation> findBySupplierOfferIdAndObservedAtGreaterThanEqualOrderByObservedAtAscIdAsc(
            Long supplierOfferId, Instant from);

    void deleteBySupplierOfferId(Long supplierOfferId);
}
