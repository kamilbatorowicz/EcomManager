package pl.ecommanager.forecast.api;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.ecommanager.catalog.service.SalesOfferNotFoundException;
import pl.ecommanager.catalog.service.SupplierOfferNotFoundException;
import pl.ecommanager.forecast.service.ForecastService;
import pl.ecommanager.forecast.service.SalesHistoryService;
import pl.ecommanager.integrations.channel.SalesChannelException;

@RestController
@RequestMapping("/api/forecast")
class ForecastController {
    record ForecastList(ForecastService.Settings settings, boolean generatorEnabled,
            List<ForecastService.SourceForecast> forecasts) {
    }

    /** Wszystkie pola są opcjonalne; brakujące dostają wartości domyślne. */
    record GenerateRequest(Long salesOfferId, Integer days, Double baseUnitsPerDay, Double trendPercent, Long seed) {
    }

    record ImportRequest(Integer days) {
    }

    private final ForecastService forecasts;
    private final SalesHistoryService history;

    ForecastController(ForecastService forecasts, SalesHistoryService history) {
        this.forecasts = forecasts;
        this.history = history;
    }

    @GetMapping
    ForecastList list() {
        return new ForecastList(forecasts.settings(), history.generatorEnabled(), forecasts.forecastAll());
    }

    @GetMapping("/{supplierOfferId}/backtest")
    ForecastService.BacktestResult backtest(@PathVariable Long supplierOfferId) {
        return forecasts.backtest(supplierOfferId);
    }

    @PostMapping("/generate")
    SalesHistoryService.GenerateResult generate(@RequestBody(required = false) GenerateRequest request) {
        GenerateRequest r = request == null ? new GenerateRequest(null, null, null, null, null) : request;
        return history.generate(r.salesOfferId(), r.days() == null ? 60 : r.days(),
                r.baseUnitsPerDay() == null ? 5 : r.baseUnitsPerDay(), r.trendPercent() == null ? 0 : r.trendPercent(),
                r.seed() == null ? 42 : r.seed());
    }

    @PostMapping("/import")
    SalesHistoryService.ImportResult importSales(@RequestBody(required = false) ImportRequest request) {
        return history.importSales(request == null || request.days() == null ? 30 : request.days());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> invalid(IllegalArgumentException e) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(SalesOfferNotFoundException.class)
    ResponseEntity<Map<String, String>> unknown(SalesOfferNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(SupplierOfferNotFoundException.class)
    ResponseEntity<Map<String, String>> unknownSupplier(SupplierOfferNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Map<String, String>> conflict(IllegalStateException e) {
        return error(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(SalesChannelException.class)
    ResponseEntity<Map<String, String>> channelError(SalesChannelException e) {
        boolean auth = e.httpStatus() != null && (e.httpStatus() == 401 || e.httpStatus() == 403);
        return error(auth ? HttpStatus.CONFLICT : HttpStatus.BAD_GATEWAY, e.getMessage());
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message));
    }
}
