package pl.ecommanager.pricing.api;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pl.ecommanager.catalog.service.SalesOfferNotFoundException;
import pl.ecommanager.pricing.model.PriceBasis;
import pl.ecommanager.pricing.model.Rounding;
import pl.ecommanager.pricing.service.PriceCalculation;
import pl.ecommanager.pricing.service.PriceRuleService;
import pl.ecommanager.pricing.service.PriceRuleService.Overview;
import pl.ecommanager.pricing.service.PriceRuleService.Row;
import pl.ecommanager.pricing.service.PriceSettings;

/**
 * Ustawienia cen: globalne (/api/price-defaults) i nadpisania dla powiązania
 * (/api/sales-offers/{id}/price-rule). Marża i prowizja w API są w procentach (20 = 20%).
 * W nadpisaniu pole puste (null) oznacza "użyj wartości domyślnej".
 */
@RestController
class PriceRuleController {
    record SettingsBody(BigDecimal additionalCosts, BigDecimal marginPercent, BigDecimal commissionPercent,
            BigDecimal floorPrice, Rounding rounding, PriceBasis priceBasis) {
    }

    record SettingsView(BigDecimal additionalCosts, BigDecimal marginPercent, BigDecimal commissionPercent,
            BigDecimal floorPrice, Rounding rounding, PriceBasis priceBasis) {
        static SettingsView of(PriceSettings s) {
            return s == null ? null : new SettingsView(s.additionalCosts(), percent(s.marginRate()),
                    percent(s.commissionRate()), s.floorPrice(), s.rounding(), s.priceBasis());
        }
    }

    record OverviewView(SettingsView rule, SettingsView defaults, SettingsView effective, PriceCalculation calculation,
            String calculationError, BigDecimal currentPrice, Instant purchaseObservedAt,
            PriceRuleService.FxInfo fx) {
        static OverviewView of(Overview o) {
            return new OverviewView(o.overrides() != null && o.overrides().hasAnyValue()
                    ? SettingsView.of(o.overrides()) : null, SettingsView.of(o.defaults()),
                    SettingsView.of(o.effective()), o.calculation(), o.calculationError(), o.currentPrice(),
                    o.purchaseObservedAt(), o.fx());
        }
    }

    private final PriceRuleService service;

    PriceRuleController(PriceRuleService service) {
        this.service = service;
    }

    @GetMapping("/api/price-defaults")
    SettingsView defaults() {
        return SettingsView.of(service.defaults());
    }

    @PutMapping("/api/price-defaults")
    SettingsView saveDefaults(@RequestBody SettingsBody body) {
        return SettingsView.of(service.saveDefaults(toSettings(body)));
    }

    /** Przykładowa cena zakupu służy tylko do podglądu wyliczenia ustawień globalnych. */
    record SampleBody(BigDecimal additionalCosts, BigDecimal marginPercent, BigDecimal commissionPercent,
            BigDecimal floorPrice, Rounding rounding, PriceBasis priceBasis, BigDecimal purchasePrice) {
    }

    @PostMapping("/api/price-defaults/preview")
    PriceRuleService.SamplePreview previewDefaults(@RequestBody SampleBody b) {
        return service.previewDefaults(toSettings(new SettingsBody(b.additionalCosts(), b.marginPercent(),
                b.commissionPercent(), b.floorPrice(), b.rounding(), b.priceBasis())), b.purchasePrice());
    }

    @GetMapping("/api/price-rules")
    List<Row> rows() {
        return service.rows();
    }

    @GetMapping("/api/sales-offers/{salesOfferId}/price-rule")
    OverviewView get(@PathVariable Long salesOfferId) {
        return OverviewView.of(service.overview(salesOfferId));
    }

    @PutMapping("/api/sales-offers/{salesOfferId}/price-rule")
    OverviewView save(@PathVariable Long salesOfferId, @RequestBody SettingsBody body) {
        return OverviewView.of(service.save(salesOfferId, toSettings(body)));
    }

    @DeleteMapping("/api/sales-offers/{salesOfferId}/price-rule")
    OverviewView reset(@PathVariable Long salesOfferId) {
        return OverviewView.of(service.reset(salesOfferId));
    }

    @PostMapping("/api/sales-offers/{salesOfferId}/price-rule/preview")
    OverviewView preview(@PathVariable Long salesOfferId, @RequestBody SettingsBody body) {
        return OverviewView.of(service.preview(salesOfferId, toSettings(body)));
    }

    private static PriceSettings toSettings(SettingsBody b) {
        return new PriceSettings(b.additionalCosts(), rate(b.marginPercent()), rate(b.commissionPercent()),
                b.floorPrice(), b.rounding(), b.priceBasis());
    }

    private static BigDecimal rate(BigDecimal percent) {
        return percent == null ? null : percent.movePointLeft(2).setScale(6, RoundingMode.HALF_UP);
    }

    private static BigDecimal percent(BigDecimal rate) {
        if (rate == null) {
            return null;
        }
        BigDecimal value = rate.movePointRight(2).stripTrailingZeros();
        return value.scale() < 0 ? value.setScale(0) : value;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> invalid(IllegalArgumentException e) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(SalesOfferNotFoundException.class)
    ResponseEntity<Map<String, String>> unknown(SalesOfferNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Map<String, String>> conflict(IllegalStateException e) {
        return error(HttpStatus.CONFLICT, e.getMessage());
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message));
    }
}
