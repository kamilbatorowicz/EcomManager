package pl.ecommanager.catalog.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.catalog.model.SalesOfferStatus;

@Entity
@Table(name = "sales_offer")
public class SalesOffer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supplier_offer_id")
    private SupplierOffer supplierOffer;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Platform channel;

    @Column(nullable = false)
    private String externalId;

    private String title;

    @Column(nullable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SalesOfferStatus status = SalesOfferStatus.ACTIVE;

    private BigDecimal lastPrice;

    private Integer lastQuantity;

    private Instant lastPushedAt;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    // Zestawy: wznawianie oferty zakończonej przez system.
    @Column(nullable = false)
    private boolean autoResume;

    @Column(nullable = false)
    private int resumeStreak;

    @Column(nullable = false)
    private boolean endedBySystem;

    @Column(nullable = false, precision = 5, scale = 4)
    private java.math.BigDecimal bundleDiscountRate = java.math.BigDecimal.ZERO;

    public java.math.BigDecimal getBundleDiscountRate() {
        return bundleDiscountRate;
    }

    public void setBundleDiscountRate(java.math.BigDecimal bundleDiscountRate) {
        this.bundleDiscountRate = bundleDiscountRate;
    }

    public boolean isAutoResume() {
        return autoResume;
    }

    public void setAutoResume(boolean autoResume) {
        this.autoResume = autoResume;
    }

    public int getResumeStreak() {
        return resumeStreak;
    }

    public void setResumeStreak(int resumeStreak) {
        this.resumeStreak = resumeStreak;
    }

    public boolean isEndedBySystem() {
        return endedBySystem;
    }

    public void setEndedBySystem(boolean endedBySystem) {
        this.endedBySystem = endedBySystem;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Product getProduct() {
        return product;
    }

    public void setProduct(Product product) {
        this.product = product;
    }

    public SupplierOffer getSupplierOffer() {
        return supplierOffer;
    }

    public void setSupplierOffer(SupplierOffer supplierOffer) {
        this.supplierOffer = supplierOffer;
    }

    public Platform getChannel() {
        return channel;
    }

    public void setChannel(Platform channel) {
        this.channel = channel;
    }

    public String getExternalId() {
        return externalId;
    }

    public void setExternalId(String externalId) {
        this.externalId = externalId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public SalesOfferStatus getStatus() {
        return status;
    }

    public void setStatus(SalesOfferStatus status) {
        this.status = status;
    }

    public BigDecimal getLastPrice() {
        return lastPrice;
    }

    public void setLastPrice(BigDecimal lastPrice) {
        this.lastPrice = lastPrice;
    }

    public Integer getLastQuantity() {
        return lastQuantity;
    }

    public void setLastQuantity(Integer lastQuantity) {
        this.lastQuantity = lastQuantity;
    }

    public Instant getLastPushedAt() {
        return lastPushedAt;
    }

    public void setLastPushedAt(Instant lastPushedAt) {
        this.lastPushedAt = lastPushedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
