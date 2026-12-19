CREATE TABLE legal_entities (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    company_id BIGINT NOT NULL,
    name VARCHAR(150) NOT NULL,
    UNIQUE (company_id, name),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id) REFERENCES companies(id)
);
ALTER TABLE trips ADD COLUMN payer_id BIGINT;
ALTER TABLE trips ADD COLUMN carrier_account VARCHAR(34);
ALTER TABLE trips ADD COLUMN carrier_swift VARCHAR(11);
ALTER TABLE trips ADD COLUMN payment_plan_kzt DECIMAL(15, 2);
ALTER TABLE trips ADD FOREIGN KEY (company_id, payer_id) REFERENCES legal_entities(company_id, id);
