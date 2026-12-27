package pl.ecommanager.notifications.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import pl.ecommanager.forecast.service.ForecastService;
import pl.ecommanager.forecast.service.ForecastService.SourceForecast;
import pl.ecommanager.notifications.persistence.StockAlert;
import pl.ecommanager.notifications.persistence.StockAlert.Level;
import pl.ecommanager.notifications.persistence.StockAlertRepository;
import pl.ecommanager.settings.service.AppSettings;

/**
 * Powiadomienia o niskim stanie u dostawcy. Po każdej synchronizacji sprawdza prognozę zapasu źródeł, z których
 * korzystają Twoje oferty, i wysyła jeden zbiorczy e-mail o nowych alertach. Ten sam alert nie jest wysyłany drugi raz;
 * wraca dopiero po uzupełnieniu zapasu i ponownym spadku (albo gdy z niskiego stanu zrobił się brak towaru).
 */
@Service
public class StockAlertService {
    public record Result(boolean enabled, String disabledReason, int open, int sent, String error) {
    }

    public record Settings(int lowStockUnits) {
    }

    /** Klucz ustawienia progu sztuk, zmienianego z panelu. */
    public static final String LOW_STOCK_KEY = "notifications.low-stock-units";
    public static final int MAX_LOW_STOCK_UNITS = 100_000;
    public static final int MAX_RISK_DAYS = 365;

    private static final int MAX_ERROR = 500;
    private static final Duration RECENT = Duration.ofDays(7);

    private final ForecastService forecasts;
    private final StockAlertRepository alerts;
    private final NotificationSender sender;
    private final Clock clock;
    private final Settings settings;
    private final AppSettings appSettings;

    public StockAlertService(ForecastService forecasts, StockAlertRepository alerts, NotificationSender sender,
            Clock clock, AppSettings appSettings, @Value("${notifications.low-stock-units:3}") int lowStockUnits) {
        if (lowStockUnits < 0) {
            throw new IllegalArgumentException("Próg niskiego stanu nie może być ujemny.");
        }
        this.forecasts = forecasts;
        this.alerts = alerts;
        this.sender = sender;
        this.clock = clock;
        this.appSettings = appSettings;
        this.settings = new Settings(lowStockUnits);
    }

    /** Próg sztuk: wartość z panelu albo domyślna z konfiguracji. */
    public Settings settings() {
        int units = appSettings.getInt(LOW_STOCK_KEY).orElse(settings.lowStockUnits());
        return new Settings(units < 0 ? settings.lowStockUnits() : units);
    }

    /** Zapisuje progi powiadomień z panelu: liczbę sztuk (0 = wyłączony) i liczbę dni zapasu uznawaną za wysokie ryzyko. */
    public void updateSettings(int lowStockUnits, int riskDays) {
        if (lowStockUnits < 0 || lowStockUnits > MAX_LOW_STOCK_UNITS) {
            throw new IllegalArgumentException("Próg sztuk musi mieścić się w zakresie 0-" + MAX_LOW_STOCK_UNITS + ".");
        }
        if (riskDays < 1 || riskDays > MAX_RISK_DAYS) {
            throw new IllegalArgumentException("Liczba dni zapasu musi mieścić się w zakresie 1-" + MAX_RISK_DAYS + ".");
        }
        appSettings.putInt(LOW_STOCK_KEY, lowStockUnits);
        appSettings.putInt(ForecastService.RISK_DAYS_KEY, riskDays);
    }

    public int riskDays() {
        return forecasts.settings().riskDays();
    }

    public NotificationSender sender() {
        return sender;
    }

    /**
     * Poziom alertu dla źródła (LOW przy wysokim ryzyku braku) albo null, gdy stan jest w normie lub nieznany. Liczy się stan po odjęciu sztuk
     * zarezerwowanych przez sprzedaże, których jeszcze nie kupiłeś u źródła. Źródła bez powiązanych ofert pomijamy:
     * nic na nich nie sprzedajesz.
     */
    Level levelOf(SourceForecast f) {
        if (f.stock() == null || f.linked().isEmpty()) {
            return null;
        }
        int available = Math.max(0, f.stock() - f.reserved());
        if (available <= 0) {
            return Level.OUT;
        }
        // Wysokie ryzyko braku z prognozy (zapas na nie więcej niż forecast.risk-days); opcjonalnie też stały próg w sztukach.
        int lowStockUnits = settings().lowStockUnits();
        boolean floor = lowStockUnits > 0 && available <= lowStockUnits;
        if (f.risk() == ForecastService.Risk.HIGH || floor) {
            return Level.LOW;
        }
        return null;
    }

    /** Przelicza alerty i wysyła zaległe powiadomienia. Błąd wysyłki jest zgłaszany w wyniku, a alert zostaje do ponowienia. */
    public Result evaluate() {
        if (!sender.enabled()) {
            return new Result(false, sender.disabledReason(), 0, 0, null);
        }
        Instant now = clock.instant();
        Map<Long, StockAlert> open = new HashMap<>();
        for (StockAlert alert : alerts.findByResolvedAtIsNullOrderByDetectedAtDesc()) {
            open.put(alert.getSupplierOfferId(), alert);
        }

        List<SourceForecast> all = forecasts.forecastAll();
        Map<Long, SourceForecast> byId = new HashMap<>();
        for (SourceForecast f : all) {
            byId.put(f.supplierOfferId(), f);
            Level level = levelOf(f);
            StockAlert alert = open.get(f.supplierOfferId());
            if (level == null) {
                if (alert != null) {
                    alert.setResolvedAt(now);
                    alerts.save(alert);
                    open.remove(f.supplierOfferId());
                }
                continue;
            }
            int available = Math.max(0, f.stock() - f.reserved());
            if (alert == null) {
                alert = new StockAlert();
                alert.setSupplierOfferId(f.supplierOfferId());
                alert.setDetectedAt(now);
                open.put(f.supplierOfferId(), alert);
            } else if (alert.getLevel().isWorseThan(level) && alert.getNotifiedLevel() != null
                    && alert.getNotifiedLevel().isWorseThan(level)) {
                // Stan się poprawił (np. brak -> mało): kolejne pogorszenie ma znowu dać powiadomienie.
                alert.setNotifiedLevel(level);
            }
            alert.setLevel(level);
            alert.setStock(available);
            alerts.save(alert);
        }
        // Źródło usunięte z listy prognoz nie ma już alertu do utrzymania.
        for (StockAlert alert : new ArrayList<>(open.values())) {
            if (!byId.containsKey(alert.getSupplierOfferId())) {
                alert.setResolvedAt(now);
                alerts.save(alert);
                open.remove(alert.getSupplierOfferId());
            }
        }

        List<StockAlert> pending = open.values().stream()
                .filter(a -> a.getLevel().isWorseThan(a.getNotifiedLevel()))
                .sorted(Comparator.comparing(StockAlert::getLevel).reversed()
                        .thenComparing(StockAlert::getDetectedAt))
                .toList();
        if (pending.isEmpty()) {
            return new Result(true, null, open.size(), 0, null);
        }
        try {
            sender.send(subject(pending), body(pending, byId));
        } catch (NotificationException e) {
            String error = e.getMessage() == null ? "nieznany błąd" : e.getMessage();
            String shortError = error.length() > MAX_ERROR ? error.substring(0, MAX_ERROR) : error;
            for (StockAlert alert : pending) {
                alert.setLastError(shortError);
                alerts.save(alert);
            }
            return new Result(true, null, open.size(), 0, error);
        }
        for (StockAlert alert : pending) {
            alert.setNotifiedLevel(alert.getLevel());
            alert.setNotifiedAt(now);
            alert.setLastError(null);
            alerts.save(alert);
        }
        return new Result(true, null, open.size(), pending.size(), null);
    }

    private static String subject(List<StockAlert> pending) {
        boolean anyOut = pending.stream().anyMatch(a -> a.getLevel() == Level.OUT);
        return "EcomManager: " + (anyOut ? "brak towaru u dostawcy" : "zapas u dostawcy się kończy") + " ("
                + pending.size() + ")";
    }

    private String body(List<StockAlert> pending, Map<Long, SourceForecast> byId) {
        StringBuilder text = new StringBuilder("Wykryto problemy ze stanem u dostawcy:\n");
        appendGroup(text, "BRAK TOWARU", Level.OUT, pending, byId);
        appendGroup(text, "ZAPAS SIĘ KOŃCZY", Level.LOW, pending, byId);
        text.append("\nSzczegóły: panel EcomManager, zakładka Prognozy. ")
                .append("Ten alert wysyłamy raz. Kolejny przyjdzie po uzupełnieniu zapasu i ponownym spadku ")
                .append("albo gdy niski stan zamieni się w brak towaru.\n");
        return text.toString();
    }

    private void appendGroup(StringBuilder text, String title, Level level, List<StockAlert> pending,
            Map<Long, SourceForecast> byId) {
        List<StockAlert> group = pending.stream().filter(a -> a.getLevel() == level).toList();
        if (group.isEmpty()) {
            return;
        }
        text.append('\n').append(title).append('\n');
        for (StockAlert alert : group) {
            SourceForecast f = byId.get(alert.getSupplierOfferId());
            text.append("- ").append(f.title() == null ? f.externalId() : f.title())
                    .append(" (oferta źródłowa ").append(f.externalId()).append("): ").append(describe(f, level))
                    .append('\n');
            String linked = String.join(", ", f.linked().stream()
                    .map(l -> l.title() == null ? l.externalId() : l.title()).toList());
            text.append("  Twoje oferty: ").append(linked).append('\n');
        }
    }

    private static String describe(SourceForecast f, Level level) {
        if (level == Level.OUT) {
            return f.stock() <= 0 ? "dostawca nie ma towaru."
                    : "cały zapas (" + f.stock() + " szt.) jest zarezerwowany przez sprzedaże, których nie kupiłeś "
                            + "jeszcze u źródła.";
        }
        int available = Math.max(0, f.stock() - f.reserved());
        String text = "dostępne " + available + " szt.";
        if (f.reserved() > 0) {
            text += " (u dostawcy " + f.stock() + ", zarezerwowane " + f.reserved() + ")";
        }
        if (f.daysToStockout() != null) {
            text += String.format(Locale.forLanguageTag("pl-PL"), ", starczy na ok. %.1f dni", f.daysToStockout());
        }
        return text + ".";
    }

    /** Wysyła wiadomość próbną, żeby sprawdzić konfigurację poczty. */
    public void sendTest() {
        if (!sender.enabled()) {
            throw new IllegalStateException(sender.disabledReason());
        }
        sender.send("EcomManager: wiadomość próbna",
                "To jest wiadomość próbna z EcomManager. Jeśli ją widzisz, powiadomienia e-mail działają.\n");
    }

    public List<StockAlert> openAlerts() {
        return alerts.findByResolvedAtIsNullOrderByDetectedAtDesc();
    }

    public List<StockAlert> recentlyResolved() {
        return alerts.findByResolvedAtGreaterThanEqualOrderByResolvedAtDesc(clock.instant().minus(RECENT));
    }
}
