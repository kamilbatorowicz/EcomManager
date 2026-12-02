-- Domyślne zaokrąglenie cen to X,99. Koszty dodatkowe i cena minimalna są ustawiane tylko dla produktu.
ALTER TABLE price_defaults ALTER COLUMN rounding SET DEFAULT 'X_99';
UPDATE price_defaults SET rounding = 'X_99' WHERE rounding = 'NONE';
UPDATE price_defaults SET additional_costs = 0, floor_price = NULL;
