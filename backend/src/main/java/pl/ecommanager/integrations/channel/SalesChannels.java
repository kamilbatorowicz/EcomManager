package pl.ecommanager.integrations.channel;

import java.util.List;
import org.springframework.stereotype.Component;
import pl.ecommanager.catalog.model.Platform;

/**
 * Wszystkie kanały sprzedaży aplikacji i wybór kanału po platformie. Nowy marketplace to kolejna implementacja
 * {@link SalesChannel} zarejestrowana jako bean; serwisy nie wymagają zmian.
 */
@Component
public class SalesChannels {
    /** Kanał używany, gdy żądanie nie wskazuje innego. */
    public static final Platform DEFAULT = Platform.ALLEGRO;

    private final List<SalesChannel> channels;

    public SalesChannels(List<SalesChannel> channels) {
        this.channels = List.copyOf(channels);
    }

    public SalesChannel get(Platform platform) {
        return channels.stream().filter(c -> c.platform() == platform).findFirst()
                .orElseThrow(() -> new IllegalStateException("Brak obsługi kanału sprzedaży: " + platform + "."));
    }

    public List<SalesChannel> all() {
        return channels;
    }
}
