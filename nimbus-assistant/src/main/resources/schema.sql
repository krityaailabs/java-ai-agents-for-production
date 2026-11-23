-- The assistant's own table. It is created at start if it is not there.
-- One row for every proposal of the model that needs the adviser's yes or no.
CREATE TABLE IF NOT EXISTS asst_decision (
    id                VARCHAR(64)  NOT NULL PRIMARY KEY,
    conversation      VARCHAR(255) NOT NULL,
    -- WAITING for the adviser, RUNNING while one request carries it out, then DONE or FAILED
    status            VARCHAR(16)  NOT NULL,
    prompt_tokens     INT          NOT NULL,
    completion_tokens INT          NOT NULL,
    -- what the adviser decided, and when a request began to carry it out
    allowed           BOOLEAN,
    claimed_at        TIMESTAMP,
    -- the answer that was given, as JSON, once the status is DONE
    outcome           TEXT,
    created_at        TIMESTAMP    NOT NULL
);
