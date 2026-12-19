ALTER TABLE trips ADD COLUMN exchange_rate DECIMAL(20, 10);
ALTER TABLE trips ADD COLUMN exchange_from VARCHAR(3);
ALTER TABLE trips ADD COLUMN exchange_to VARCHAR(3);
ALTER TABLE trips ADD COLUMN exchange_source VARCHAR(150);
ALTER TABLE trips ADD COLUMN exchange_recorded_at DATETIME;
ALTER TABLE trips ADD COLUMN vat_percent DECIMAL(7, 4);
ALTER TABLE trips ADD COLUMN income_tax_percent DECIMAL(7, 4);
ALTER TABLE trips ADD COLUMN finance_note VARCHAR(500);
