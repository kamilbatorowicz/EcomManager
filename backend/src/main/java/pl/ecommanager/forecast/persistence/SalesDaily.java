package pl.ecommanager.forecast.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;

/** Sprzedaż jednej oferty własnej w jednym dniu. */
@Entity
@Table(name = "sales_daily")
public class SalesDaily {
    public static final String IMPORT = "IMPORT";
    public static final String GENERATED = "GENERATED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long salesOfferId;

    @Column(name = "sale_date", nullable = false)
    private LocalDate day;

    @Column(nullable = false)
    private int units;

    private Integer stockLevel;

    @Column(nullable = false)
    private String source;

    public Long getId() {
        return id;
    }

    public Long getSalesOfferId() {
        return salesOfferId;
    }

    public void setSalesOfferId(Long salesOfferId) {
        this.salesOfferId = salesOfferId;
    }

    public LocalDate getDay() {
        return day;
    }

    public void setDay(LocalDate day) {
        this.day = day;
    }

    public int getUnits() {
        return units;
    }

    public void setUnits(int units) {
        this.units = units;
    }

    public Integer getStockLevel() {
        return stockLevel;
    }

    public void setStockLevel(Integer stockLevel) {
        this.stockLevel = stockLevel;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }
}
