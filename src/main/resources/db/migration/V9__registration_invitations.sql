CREATE TABLE registration_invitations (
    token_hash CHAR(64) PRIMARY KEY,
    email VARCHAR(190) NOT NULL,
    account_type VARCHAR(16) NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    used_at TIMESTAMP,
    issued_by BIGINT NOT NULL,
    FOREIGN KEY (issued_by) REFERENCES accounts(id)
);
