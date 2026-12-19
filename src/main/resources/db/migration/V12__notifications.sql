CREATE TABLE notifications (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(150) NOT NULL,
    message VARCHAR(3000) NOT NULL,
    sent_by BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (sent_by) REFERENCES accounts(id)
);

CREATE TABLE notification_recipients (
    account_id BIGINT NOT NULL,
    notification_id BIGINT NOT NULL,
    was_read BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (account_id, notification_id),
    FOREIGN KEY (account_id) REFERENCES accounts(id),
    FOREIGN KEY (notification_id) REFERENCES notifications(id)
);

CREATE INDEX notification_unread ON notification_recipients (account_id, was_read);
