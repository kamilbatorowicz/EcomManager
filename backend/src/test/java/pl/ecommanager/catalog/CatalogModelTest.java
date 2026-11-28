package pl.ecommanager.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;
import pl.ecommanager.catalog.model.ObservationStatus;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.catalog.persistence.OfferObservation;
import pl.ecommanager.catalog.persistence.OfferObservationRepository;
import pl.ecommanager.catalog.persistence.Product;
import pl.ecommanager.catalog.persistence.ProductRepository;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.catalog.persistence.SalesOfferRepository;
import pl.ecommanager.catalog.persistence.SupplierOffer;
import pl.ecommanager.catalog.persistence.SupplierOfferRepository;
import pl.ecommanager.jobs.model.ExecutionStatus;
import pl.ecommanager.jobs.model.JobType;
import pl.ecommanager.jobs.persistence.SyncExecution;
import pl.ecommanager.jobs.persistence.SyncExecutionRepository;
import pl.ecommanager.pricing.persistence.PriceRule;
import pl.ecommanager.pricing.persistence.PriceRuleRepository;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:catalog;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000"
})
@Transactional
class CatalogModelTest {
    @Autowired ProductRepository products;
    @Autowired SupplierOfferRepository supplierOffers;
    @Autowired SalesOfferRepository salesOffers;
    @Autowired PriceRuleRepository priceRules;
    @Autowired OfferObservationRepository observations;
    @Autowired SyncExecutionRepository executions;

    private Product product() {
        Product product = new Product();
        product.setName("Poziomica laserowa");
        product.setEan("5908249840485");
        return products.saveAndFlush(product);
    }

    private SupplierOffer supplierOffer(Product product, String externalId) {
        SupplierOffer offer = new SupplierOffer();
        offer.setProduct(product);
        offer.setPlatform(Platform.ALLEGRO);
        offer.setExternalId(externalId);
        offer.setUrl("https://allegro.pl.allegrosandbox.pl/oferta/x-" + externalId);
        return supplierOffers.saveAndFlush(offer);
    }

    private SalesOffer salesOffer(Product product, SupplierOffer supplier, String externalId) {
        SalesOffer offer = new SalesOffer();
        offer.setProduct(product);
        offer.setSupplierOffer(supplier);
        offer.setChannel(Platform.ALLEGRO);
        offer.setExternalId(externalId);
        offer.setCurrency("PLN");
        return salesOffers.saveAndFlush(offer);
    }

    private PriceRule rule(SalesOffer offer, String margin, String commission) {
        PriceRule rule = new PriceRule();
        rule.setSalesOffer(offer);
        rule.setMarginRate(new BigDecimal(margin));
        rule.setCommissionRate(new BigDecimal(commission));
        return rule;
    }

    @Test
    void savesProductWithLinkedOffersAndFindsThemByExternalId() {
        Product product = product();
        SupplierOffer supplier = supplierOffer(product, "7782585809");
        SalesOffer sales = salesOffer(product, supplier, "9000000001");

        assertThat(product.getId()).isNotNull();
        assertThat(supplierOffers.findByPlatformAndExternalId(Platform.ALLEGRO, "7782585809"))
                .get().extracting(SupplierOffer::getId).isEqualTo(supplier.getId());
        assertThat(salesOffers.findByChannelAndExternalId(Platform.ALLEGRO, "9000000001"))
                .get().extracting(SalesOffer::getId).isEqualTo(sales.getId());
    }

    @Test
    void rejectsDuplicateSupplierOfferOnTheSamePlatform() {
        Product product = product();
        supplierOffer(product, "111");

        assertThatThrownBy(() -> supplierOffer(product, "111")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void storesPriceRuleWithDefaultsAndRejectsRatesSummingToOneOrMore() {
        Product product = product();
        SalesOffer sales = salesOffer(product, null, "9000000002");

        PriceRule saved = priceRules.saveAndFlush(rule(sales, "0.150000", "0.100000"));
        assertThat(priceRules.findBySalesOfferId(sales.getId())).get().extracting(PriceRule::getId)
                .isEqualTo(saved.getId());
        assertThat(saved.getAdditionalCosts()).isEqualByComparingTo("0");
        assertThat(saved.isEnabled()).isTrue();

        SalesOffer other = salesOffer(product, null, "9000000003");
        assertThatThrownBy(() -> priceRules.saveAndFlush(rule(other, "0.600000", "0.400000")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void returnsLatestObservationAndKeepsMoneyScale() {
        SupplierOffer supplier = supplierOffer(product(), "222");
        Instant now = Instant.parse("2026-11-24T12:00:00Z");
        observe(supplier, now.minusSeconds(3600), "10.50");
        observe(supplier, now, "11.99");

        OfferObservation latest = observations.findFirstBySupplierOfferIdOrderByObservedAtDesc(supplier.getId())
                .orElseThrow();
        assertThat(latest.getPrice()).isEqualByComparingTo("11.99");
        assertThat(latest.getStatus()).isEqualTo(ObservationStatus.OK);
    }

    @Test
    void storesSyncExecutionHistory() {
        SyncExecution execution = new SyncExecution();
        execution.setJobType(JobType.SUPPLIER_REFRESH);
        execution.setTargetId(1L);
        execution.setStatus(ExecutionStatus.FAILED);
        execution.setHttpStatus(429);
        execution.setMessage("Too Many Requests");

        SyncExecution saved = executions.saveAndFlush(execution);

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getAttempt()).isEqualTo(1);
        assertThat(executions.findById(saved.getId())).get().extracting(SyncExecution::getHttpStatus).isEqualTo(429);
    }

    private void observe(SupplierOffer supplier, Instant at, String price) {
        OfferObservation observation = new OfferObservation();
        observation.setSupplierOffer(supplier);
        observation.setObservedAt(at);
        observation.setStatus(ObservationStatus.OK);
        observation.setPrice(new BigDecimal(price));
        observation.setCurrency("PLN");
        observations.saveAndFlush(observation);
    }
}
