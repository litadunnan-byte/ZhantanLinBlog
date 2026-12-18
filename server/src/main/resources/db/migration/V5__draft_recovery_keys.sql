CREATE TABLE draft_recovery_keys (
    owner_id BIGINT NOT NULL PRIMARY KEY,
    key_bytes BINARY(32) NOT NULL,
    FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;
