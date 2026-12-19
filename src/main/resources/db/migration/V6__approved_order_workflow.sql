ALTER TABLE trips ADD COLUMN exchange_locked BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE trips ADD COLUMN domestic BOOLEAN;
ALTER TABLE trips ADD COLUMN customer_plan_kzt DECIMAL(15, 2);
ALTER TABLE transport_orders ADD COLUMN documents_issued BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE transport_orders ADD COLUMN replaces_order_id BIGINT;
ALTER TABLE transport_orders ADD FOREIGN KEY (company_id, replaces_order_id) REFERENCES transport_orders(company_id, id);
CREATE TABLE trip_adjustments (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    category VARCHAR(20) NOT NULL,
    customer_amount DECIMAL(15, 2) NOT NULL,
    carrier_amount DECIMAL(15, 2) NOT NULL,
    explanation VARCHAR(300) NOT NULL,
    FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
);
CREATE TABLE trip_payments (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    direction VARCHAR(16) NOT NULL,
    amount_kzt DECIMAL(15, 2) NOT NULL,
    FOREIGN KEY (trip_id) REFERENCES trips(id) ON DELETE CASCADE
);
CREATE TABLE order_delegations (
    company_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    PRIMARY KEY (company_id, order_id, account_id),
    FOREIGN KEY (company_id, order_id) REFERENCES transport_orders(company_id, id),
    FOREIGN KEY (account_id) REFERENCES accounts(id)
);
