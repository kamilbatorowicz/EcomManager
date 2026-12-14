package pl.ecommanager.catalog.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Składnik zestawu: oferta źródłowa i liczba jej sztuk w jednym zestawie. */
@Entity
@Table(name = "sales_offer_component")
public class SalesOfferComponent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long salesOfferId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "supplier_offer_id", nullable = false)
    private SupplierOffer supplierOffer;

    @Column(nullable = false)
    private int quantity;

    public Long getId() {
        return id;
    }

    public Long getSalesOfferId() {
        return salesOfferId;
    }

    public void setSalesOfferId(Long salesOfferId) {
        this.salesOfferId = salesOfferId;
    }

    public SupplierOffer getSupplierOffer() {
        return supplierOffer;
    }

    public void setSupplierOffer(SupplierOffer supplierOffer) {
        this.supplierOffer = supplierOffer;
    }

    public int getQuantity() {
        return quantity;
    }

    public void setQuantity(int quantity) {
        this.quantity = quantity;
    }
}
