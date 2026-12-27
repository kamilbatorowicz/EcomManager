package pl.ecommanager.settings.service;

import java.time.Clock;
import java.time.Instant;
import java.util.OptionalInt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.ecommanager.settings.persistence.AppSetting;
import pl.ecommanager.settings.persistence.AppSettingRepository;

/**
 * Ustawienia liczbowe zmieniane z panelu. Wartość zapisana w bazie ma pierwszeństwo przed domyślną z konfiguracji
 * (.env); brak wpisu albo nieczytelna wartość oznacza wartość domyślną.
 */
@Service
public class AppSettings {
    private final AppSettingRepository repository;
    private final Clock clock;

    public AppSettings(AppSettingRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public OptionalInt getInt(String key) {
        return repository.findById(key).map(s -> {
            try {
                return OptionalInt.of(Integer.parseInt(s.getValue().trim()));
            } catch (NumberFormatException e) {
                return OptionalInt.empty();
            }
        }).orElse(OptionalInt.empty());
    }

    @Transactional
    public void putInt(String key, int value) {
        Instant now = clock.instant();
        String text = Integer.toString(value);
        repository.findById(key).ifPresentOrElse(s -> s.update(text, now),
                () -> repository.save(new AppSetting(key, text, now)));
    }
}
