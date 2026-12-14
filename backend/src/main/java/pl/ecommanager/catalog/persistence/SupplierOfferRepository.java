package pl.ecommanager.catalog.persistence;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import pl.ecommanager.catalog.model.Platform;

public interface SupplierOfferRepository extends JpaRepository<SupplierOffer, Long> {
    Optional<SupplierOffer> findByPlatformAndExternalId(Platform platform, String externalId);

    boolean existsByProductId(Long productId);
}
