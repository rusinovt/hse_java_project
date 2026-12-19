CREATE TABLE counterparties (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    company_id BIGINT NOT NULL,
    kind VARCHAR(16) NOT NULL,
    legal_name VARCHAR(150) NOT NULL,
    tax_id VARCHAR(24) NOT NULL,
    phone VARCHAR(40) NOT NULL DEFAULT '',
    UNIQUE (company_id, id),
    UNIQUE (company_id, kind, tax_id),
    FOREIGN KEY (company_id) REFERENCES companies(id)
);
ALTER TABLE transport_orders ADD COLUMN client_tax_id VARCHAR(24) NOT NULL DEFAULT '';
ALTER TABLE transport_orders ADD COLUMN client_id BIGINT;
ALTER TABLE transport_orders ADD FOREIGN KEY (company_id, client_id) REFERENCES counterparties(company_id, id);
ALTER TABLE trips ADD COLUMN carrier_tax_id VARCHAR(24) NOT NULL DEFAULT '';
ALTER TABLE trips ADD COLUMN carrier_id BIGINT;
ALTER TABLE trips ADD FOREIGN KEY (company_id, carrier_id) REFERENCES counterparties(company_id, id);
ALTER TABLE trips ADD COLUMN documents_received DATE;
ALTER TABLE trips ADD COLUMN documents_sent DATE;
ALTER TABLE trips ADD COLUMN carrier_due_date DATE;
ALTER TABLE trips ADD COLUMN customer_due_date DATE;
ALTER TABLE trips ADD COLUMN carrier_bank_days INT;
ALTER TABLE trips ADD COLUMN customer_bank_days INT;
ALTER TABLE trips ADD COLUMN carrier_paid BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE trips ADD COLUMN customer_paid BOOLEAN NOT NULL DEFAULT FALSE;
