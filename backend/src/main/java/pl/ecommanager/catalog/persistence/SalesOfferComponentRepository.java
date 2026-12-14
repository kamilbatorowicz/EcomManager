package pl.ecommanager.catalog.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface SalesOfferComponentRepository extends JpaRepository<SalesOfferComponent, Long> {
    @EntityGraph(attributePaths = "supplierOffer")
    List<SalesOfferComponent> findBySalesOfferIdOrderByIdAsc(Long salesOfferId);

    @EntityGraph(attributePaths = "supplierOffer")
    List<SalesOfferComponent> findAllByOrderByIdAsc();

    boolean existsBySalesOfferId(Long salesOfferId);

    @EntityGraph(attributePaths = "supplierOffer")
    List<SalesOfferComponent> findBySupplierOfferId(Long supplierOfferId);

    @Query("select distinct c.salesOfferId from SalesOfferComponent c order by c.salesOfferId")
    List<Long> bundleIds();
}
