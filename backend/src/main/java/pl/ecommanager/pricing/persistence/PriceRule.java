package pl.ecommanager.pricing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import pl.ecommanager.catalog.persistence.SalesOffer;
import pl.ecommanager.pricing.model.PriceBasis;
import pl.ecommanager.pricing.model.Rounding;

@Entity
@Table(name = "price_rule")
public class PriceRule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sales_offer_id", nullable = false, unique = true)
    private SalesOffer salesOffer;

    @Column(nullable = false)
    private BigDecimal additionalCosts = BigDecimal.ZERO;

    @Column(nullable = false)
    private BigDecimal marginRate;

    @Column(nullable = false)
    private BigDecimal commissionRate;

    private BigDecimal floorPrice;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Rounding rounding = Rounding.NONE;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PriceBasis priceBasis = PriceBasis.GROSS;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public SalesOffer getSalesOffer() {
        return salesOffer;
    }

    public void setSalesOffer(SalesOffer salesOffer) {
        this.salesOffer = salesOffer;
    }

    public BigDecimal getAdditionalCosts() {
        return additionalCosts;
    }

    public void setAdditionalCosts(BigDecimal additionalCosts) {
        this.additionalCosts = additionalCosts;
    }

    public BigDecimal getMarginRate() {
        return marginRate;
    }

    public void setMarginRate(BigDecimal marginRate) {
        this.marginRate = marginRate;
    }

    public BigDecimal getCommissionRate() {
        return commissionRate;
    }

    public void setCommissionRate(BigDecimal commissionRate) {
        this.commissionRate = commissionRate;
    }

    public BigDecimal getFloorPrice() {
        return floorPrice;
    }

    public void setFloorPrice(BigDecimal floorPrice) {
        this.floorPrice = floorPrice;
    }

    public Rounding getRounding() {
        return rounding;
    }

    public void setRounding(Rounding rounding) {
        this.rounding = rounding;
    }

    public PriceBasis getPriceBasis() {
        return priceBasis;
    }

    public void setPriceBasis(PriceBasis priceBasis) {
        this.priceBasis = priceBasis;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }
}
