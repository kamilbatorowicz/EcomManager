package pl.ecommanager.forecast.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SalesDailyRepository extends JpaRepository<SalesDaily, Long> {
    List<SalesDaily> findBySalesOfferIdAndDayGreaterThanEqualOrderByDayAsc(Long salesOfferId, LocalDate from);

    Optional<SalesDaily> findBySalesOfferIdAndDay(Long salesOfferId, LocalDate day);
}
