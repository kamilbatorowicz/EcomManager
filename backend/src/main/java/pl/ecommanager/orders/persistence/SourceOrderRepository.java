package pl.ecommanager.orders.persistence;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SourceOrderRepository extends JpaRepository<SourceOrder, Long> {
    List<SourceOrder> findByOrderedAtGreaterThanEqualOrderByOrderedAtDescIdDesc(Instant from);

    List<SourceOrder> findByPurchasedAtIsNullAndOrderedAtGreaterThanEqual(Instant from);
}
