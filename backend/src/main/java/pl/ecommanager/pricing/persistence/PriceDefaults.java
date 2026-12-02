package pl.ecommanager.pricing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import pl.ecommanager.pricing.model.PriceBasis;
import pl.ecommanager.pricing.model.Rounding;

/** Globalne ustawienia cen (jeden wiersz o id 1). Marża i prowizja są puste, dopóki użytkownik ich nie ustawi. */
@Entity
@Table(name = "price_defaults")
public class PriceDefaults {
    public static final long ID = 1L;

    @Id
    private Long id = ID;

    @Column(nullable = false)
    private BigDecimal additionalCosts = BigDecimal.ZERO;

    private BigDecimal marginRate;

    private BigDecimal commissionRate;

    private BigDecimal floorPrice;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Rounding rounding = Rounding.X_99;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PriceBasis priceBasis = PriceBasis.GROSS;

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() {
        return id;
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

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
