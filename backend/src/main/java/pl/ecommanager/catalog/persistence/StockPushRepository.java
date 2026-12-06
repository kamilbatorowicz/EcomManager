package pl.ecommanager.catalog.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockPushRepository extends JpaRepository<StockPush, Long> {
    List<StockPush> findTop50BySalesOfferIdOrderByIdDesc(Long salesOfferId);
}
