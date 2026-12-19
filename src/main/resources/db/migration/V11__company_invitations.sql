ALTER TABLE registration_invitations ADD COLUMN company_id BIGINT;
ALTER TABLE registration_invitations ADD COLUMN role_id BIGINT;
ALTER TABLE registration_invitations ADD FOREIGN KEY (company_id, role_id)
    REFERENCES company_roles(company_id, id) ON DELETE CASCADE;
