package pl.ecommanager.catalog.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Jedna próba wysłania stanu magazynowego do kanału sprzedaży. */
@Entity
@Table(name = "stock_push")
public class StockPush {
    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";

    /** Rodzaj wysyłki: stan magazynowy, zakończenie oferty albo jej wznowienie. */
    public static final String QUANTITY = "QUANTITY";
    public static final String END = "END";
    public static final String ACTIVATE = "ACTIVATE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long salesOfferId;

    private Integer previousQuantity;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false)
    private String status;

    private String error;

    @Column(nullable = false)
    private String action = QUANTITY;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() {
        return id;
    }

    public Long getSalesOfferId() {
        return salesOfferId;
    }

    public void setSalesOfferId(Long salesOfferId) {
        this.salesOfferId = salesOfferId;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public Integer getPreviousQuantity() {
        return previousQuantity;
    }

    public void setPreviousQuantity(Integer previousQuantity) {
        this.previousQuantity = previousQuantity;
    }

    public int getQuantity() {
        return quantity;
    }

    public void setQuantity(int quantity) {
        this.quantity = quantity;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error != null && error.length() > 1000 ? error.substring(0, 1000) : error;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
