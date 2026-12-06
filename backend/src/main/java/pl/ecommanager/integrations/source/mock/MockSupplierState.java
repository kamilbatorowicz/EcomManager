package pl.ecommanager.integrations.source.mock;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Zmiany nałożone na symulowane oferty (w pamięci; znikają po restarcie backendu). */
@Component
@ConditionalOnProperty(name = "supplier.mock", havingValue = "true")
public class MockSupplierState {
    public enum Mode {
        NORMAL, REMOVED, RATE_LIMITED
    }

    public record Override(BigDecimal price, Integer quantity, Integer handlingTimeDays, Mode mode, String currency) {
        static final Override NONE = new Override(null, null, null, Mode.NORMAL, null);
    }

    private final Map<String, Override> overrides = new ConcurrentHashMap<>();

    public Override get(String externalId) {
        return overrides.getOrDefault(externalId, Override.NONE);
    }

    public Override update(String externalId, BigDecimal price, Integer quantity, Integer handlingTimeDays, Mode mode) {
        return update(externalId, price, quantity, handlingTimeDays, mode, null);
    }

    public Override update(String externalId, BigDecimal price, Integer quantity, Integer handlingTimeDays, Mode mode,
            String currency) {
        return overrides.compute(externalId, (key, current) -> {
            Override base = current == null ? Override.NONE : current;
            return new Override(price != null ? price : base.price(), quantity != null ? quantity : base.quantity(),
                    handlingTimeDays != null ? handlingTimeDays : base.handlingTimeDays(),
                    mode != null ? mode : base.mode(), currency != null ? currency : base.currency());
        });
    }

    public void reset(String externalId) {
        overrides.remove(externalId);
    }
}
