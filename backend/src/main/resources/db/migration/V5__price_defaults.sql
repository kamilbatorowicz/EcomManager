-- Globalne ustawienia cen. Jeden wiersz (id = 1); puste pole oznacza "nie ustawiono".
CREATE TABLE price_defaults (
    id BIGINT PRIMARY KEY,
    additional_costs NUMERIC(19, 4) NOT NULL DEFAULT 0,
    margin_rate NUMERIC(7, 6),
    commission_rate NUMERIC(7, 6),
    floor_price NUMERIC(19, 4),
    rounding VARCHAR(16) NOT NULL DEFAULT 'NONE',
    price_basis VARCHAR(8) NOT NULL DEFAULT 'GROSS',
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_price_defaults_single CHECK (id = 1),
    CONSTRAINT ck_price_defaults_rates CHECK (
        (margin_rate IS NULL OR margin_rate >= 0) AND (commission_rate IS NULL OR commission_rate >= 0)
        AND (margin_rate IS NULL OR commission_rate IS NULL OR margin_rate + commission_rate < 1)),
    CONSTRAINT ck_price_defaults_costs CHECK (additional_costs >= 0),
    CONSTRAINT ck_price_defaults_floor CHECK (floor_price IS NULL OR floor_price >= 0)
);

INSERT INTO price_defaults (id, updated_at) VALUES (1, CURRENT_TIMESTAMP);

-- Reguła produktu to nadpisanie ustawień globalnych: puste pole oznacza "użyj wartości domyślnej".
ALTER TABLE price_rule ALTER COLUMN additional_costs DROP DEFAULT;
ALTER TABLE price_rule ALTER COLUMN additional_costs DROP NOT NULL;
ALTER TABLE price_rule ALTER COLUMN margin_rate DROP NOT NULL;
ALTER TABLE price_rule ALTER COLUMN commission_rate DROP NOT NULL;
ALTER TABLE price_rule ALTER COLUMN rounding DROP NOT NULL;
ALTER TABLE price_rule ALTER COLUMN price_basis DROP NOT NULL;
