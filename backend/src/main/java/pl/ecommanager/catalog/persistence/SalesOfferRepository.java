package pl.ecommanager.catalog.persistence;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import pl.ecommanager.catalog.model.Platform;

public interface SalesOfferRepository extends JpaRepository<SalesOffer, Long> {
    Optional<SalesOffer> findByChannelAndExternalId(Platform channel, String externalId);
}
