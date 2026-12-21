package pl.ecommanager.catalog.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import pl.ecommanager.catalog.model.Platform;

public interface SalesOfferRepository extends JpaRepository<SalesOffer, Long> {
    // Oferta źródłowa jest wczytywana razem z powiązaniem, bo widoki API korzystają z niej poza transakcją.
    @EntityGraph(attributePaths = "supplierOffer")
    Optional<SalesOffer> findByChannelAndExternalId(Platform channel, String externalId);

    Optional<SalesOffer> findFirstBySupplierOfferId(Long supplierOfferId);

    boolean existsByProductId(Long productId);

    @EntityGraph(attributePaths = "supplierOffer")
    List<SalesOffer> findBySupplierOfferId(Long supplierOfferId);

    @Override
    @EntityGraph(attributePaths = "supplierOffer")
    List<SalesOffer> findAll();

    @Override
    @EntityGraph(attributePaths = "supplierOffer")
    Optional<SalesOffer> findById(Long id);
}
