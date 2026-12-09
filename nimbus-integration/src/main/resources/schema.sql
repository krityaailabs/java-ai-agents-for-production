-- The integration service's own table, created at start if it is not there.
-- What the batch window found for each letter of the backlog, keyed by the mail gateway's name for it.
CREATE TABLE IF NOT EXISTS int_letter_triage (
    letter_id   VARCHAR(64)  NOT NULL PRIMARY KEY,
    team        VARCHAR(16)  NOT NULL,
    customer_id INT,
    bill_id     INT,
    question    TEXT,
    written_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
