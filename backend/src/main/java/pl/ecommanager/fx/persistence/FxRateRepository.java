package pl.ecommanager.fx.persistence;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FxRateRepository extends JpaRepository<FxRate, Long> {
    Optional<FxRate> findFirstByCurrencyOrderByEffectiveDateDesc(String currency);

    Optional<FxRate> findByCurrencyAndEffectiveDate(String currency, LocalDate effectiveDate);
}
