package pl.ecommanager.pricing.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceDefaultsRepository extends JpaRepository<PriceDefaults, Long> {
}
