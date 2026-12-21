-- Rabat zestawu: ułamek (0 do mniej niż 1), o który obniżamy wyliczoną cenę, bez zejścia poniżej progu opłacalności.
ALTER TABLE sales_offer ADD COLUMN bundle_discount_rate NUMERIC(5, 4) NOT NULL DEFAULT 0;
