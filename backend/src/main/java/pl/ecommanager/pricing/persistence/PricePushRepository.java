package pl.ecommanager.pricing.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PricePushRepository extends JpaRepository<PricePush, Long> {
    List<PricePush> findTop50BySalesOfferIdOrderByIdDesc(Long salesOfferId);
}
