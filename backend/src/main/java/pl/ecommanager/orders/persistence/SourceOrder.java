package pl.ecommanager.orders.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Sprzedaż w kanale, którą trzeba kupić u dostawcy; do czasu zakupu rezerwuje jego towar. */
@Entity
@Table(name = "source_order")
public class SourceOrder {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String externalLineId;

    @Column(nullable = false)
    private Long salesOfferId;

    @Column(nullable = false)
    private Instant orderedAt;

    @Column(nullable = false)
    private int quantity;

    private Instant purchasedAt;

    public Long getId() {
        return id;
    }

    public String getExternalLineId() {
        return externalLineId;
    }

    public void setExternalLineId(String externalLineId) {
        this.externalLineId = externalLineId;
    }

    public Long getSalesOfferId() {
        return salesOfferId;
    }

    public void setSalesOfferId(Long salesOfferId) {
        this.salesOfferId = salesOfferId;
    }

    public Instant getOrderedAt() {
        return orderedAt;
    }

    public void setOrderedAt(Instant orderedAt) {
        this.orderedAt = orderedAt;
    }

    public int getQuantity() {
        return quantity;
    }

    public void setQuantity(int quantity) {
        this.quantity = quantity;
    }

    public Instant getPurchasedAt() {
        return purchasedAt;
    }

    public void setPurchasedAt(Instant purchasedAt) {
        this.purchasedAt = purchasedAt;
    }
}
