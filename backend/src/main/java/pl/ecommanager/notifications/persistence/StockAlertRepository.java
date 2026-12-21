package pl.ecommanager.notifications.persistence;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockAlertRepository extends JpaRepository<StockAlert, Long> {
    List<StockAlert> findByResolvedAtIsNullOrderByDetectedAtDesc();

    List<StockAlert> findByResolvedAtGreaterThanEqualOrderByResolvedAtDesc(Instant from);
}
