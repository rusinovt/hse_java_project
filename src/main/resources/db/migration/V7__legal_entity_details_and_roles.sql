ALTER TABLE legal_entities ADD COLUMN tax_id VARCHAR(24) NOT NULL DEFAULT '';
ALTER TABLE legal_entities ADD COLUMN legal_address VARCHAR(300) NOT NULL DEFAULT '';
ALTER TABLE legal_entities ADD COLUMN bank_details VARCHAR(500) NOT NULL DEFAULT '';
INSERT INTO company_roles (company_id, name, permissions)
SELECT c.id, 'Руководитель', 'ORDERS_READ,ORDERS_EDIT,ORDERS_ALL,FINANCE,APPROVE_REPLACEMENT'
FROM companies c LEFT JOIN company_roles r ON r.company_id = c.id AND r.name = 'Руководитель'
WHERE c.archived = FALSE AND r.id IS NULL;
INSERT INTO company_roles (company_id, name, permissions)
SELECT c.id, 'Финансовый директор', 'ORDERS_READ,ORDERS_EDIT,ORDERS_ALL,FINANCE,APPROVE_REPLACEMENT'
FROM companies c LEFT JOIN company_roles r ON r.company_id = c.id AND r.name = 'Финансовый директор'
WHERE c.archived = FALSE AND r.id IS NULL;
