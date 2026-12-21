package pl.ecommanager.pricing.persistence;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceRuleRepository extends JpaRepository<PriceRule, Long> {
    Optional<PriceRule> findBySalesOfferId(Long salesOfferId);
}
