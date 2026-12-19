CREATE TABLE accounts (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(190) NOT NULL UNIQUE,
    full_name VARCHAR(150) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    global_admin BOOLEAN NOT NULL DEFAULT FALSE,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    must_change_password BOOLEAN NOT NULL DEFAULT FALSE,
    credential_version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE companies (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    owner_id BIGINT NOT NULL UNIQUE,
    FOREIGN KEY (owner_id) REFERENCES accounts(id)
);

CREATE TABLE company_roles (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    company_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    permissions VARCHAR(300) NOT NULL,
    UNIQUE (company_id, name),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id) REFERENCES companies(id)
);

CREATE TABLE company_members (
    company_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY (company_id, account_id),
    FOREIGN KEY (company_id, role_id) REFERENCES company_roles(company_id, id),
    FOREIGN KEY (account_id) REFERENCES accounts(id)
);

CREATE TABLE transport_orders (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    company_id BIGINT NOT NULL,
    created_by BIGINT NOT NULL,
    client VARCHAR(150) NOT NULL,
    origin VARCHAR(150) NOT NULL,
    destination VARCHAR(150) NOT NULL,
    cargo VARCHAR(250) NOT NULL,
    load_date DATE NOT NULL,
    delivery_date DATE NOT NULL,
    income DECIMAL(15, 2) NOT NULL,
    status VARCHAR(32) NOT NULL,
    cancellation_reason VARCHAR(250),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id) REFERENCES companies(id),
    FOREIGN KEY (created_by) REFERENCES accounts(id),
    CHECK (income >= 0),
    CHECK (delivery_date >= load_date)
);

CREATE TABLE trips (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    company_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    origin VARCHAR(150) NOT NULL,
    destination VARCHAR(150) NOT NULL,
    carrier VARCHAR(150) NOT NULL,
    driver VARCHAR(150) NOT NULL,
    vehicle VARCHAR(40) NOT NULL,
    cost DECIMAL(15, 2) NOT NULL,
    FOREIGN KEY (company_id, order_id) REFERENCES transport_orders(company_id, id),
    CHECK (cost >= 0)
);

CREATE TABLE order_history (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    company_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    detail VARCHAR(500) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (company_id, order_id) REFERENCES transport_orders(company_id, id),
    FOREIGN KEY (actor_id) REFERENCES accounts(id)
);
