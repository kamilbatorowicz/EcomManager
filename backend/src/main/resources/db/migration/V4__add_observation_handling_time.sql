-- Czas realizacji u dostawcy (dni robocze do wysyłki), zapisywany przy każdej zmianie obserwacji.
ALTER TABLE offer_observation ADD COLUMN handling_time_days INTEGER;
ALTER TABLE offer_observation ADD CONSTRAINT ck_offer_observation_handling CHECK (handling_time_days IS NULL OR handling_time_days >= 0);
