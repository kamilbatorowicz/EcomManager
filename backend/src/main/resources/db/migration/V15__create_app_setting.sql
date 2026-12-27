-- Ustawienia zmieniane z panelu (np. progi powiadomień). Brak wiersza oznacza wartość domyślną z konfiguracji (.env).
CREATE TABLE app_setting (
    setting_key VARCHAR(100) PRIMARY KEY,
    setting_value VARCHAR(255) NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
