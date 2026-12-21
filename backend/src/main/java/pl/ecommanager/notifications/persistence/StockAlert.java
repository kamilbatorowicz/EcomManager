package pl.ecommanager.notifications.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Alert o niskim stanie lub braku towaru u dostawcy; patrz migracja V14. */
@Entity
@Table(name = "stock_alert")
public class StockAlert {
    /** Poziomy rosnąco według powagi: LOW (mało towaru) < OUT (brak). */
    public enum Level {
        LOW, OUT;

        public boolean isWorseThan(Level other) {
            return other == null || ordinal() > other.ordinal();
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long supplierOfferId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Level level;

    @Column(nullable = false)
    private int stock;

    @Column(nullable = false)
    private Instant detectedAt;

    @Enumerated(EnumType.STRING)
    private Level notifiedLevel;

    private Instant notifiedAt;

    private Instant resolvedAt;

    @Column(length = 500)
    private String lastError;

    public Long getId() {
        return id;
    }

    public Long getSupplierOfferId() {
        return supplierOfferId;
    }

    public void setSupplierOfferId(Long supplierOfferId) {
        this.supplierOfferId = supplierOfferId;
    }

    public Level getLevel() {
        return level;
    }

    public void setLevel(Level level) {
        this.level = level;
    }

    public int getStock() {
        return stock;
    }

    public void setStock(int stock) {
        this.stock = stock;
    }

    public Instant getDetectedAt() {
        return detectedAt;
    }

    public void setDetectedAt(Instant detectedAt) {
        this.detectedAt = detectedAt;
    }

    public Level getNotifiedLevel() {
        return notifiedLevel;
    }

    public void setNotifiedLevel(Level notifiedLevel) {
        this.notifiedLevel = notifiedLevel;
    }

    public Instant getNotifiedAt() {
        return notifiedAt;
    }

    public void setNotifiedAt(Instant notifiedAt) {
        this.notifiedAt = notifiedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public void setResolvedAt(Instant resolvedAt) {
        this.resolvedAt = resolvedAt;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }
}
