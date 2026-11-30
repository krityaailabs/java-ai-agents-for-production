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

-- Section 15. One row for every proposal of the credit agent, from the moment its run stops to
-- wait for a person. The row is the run: the column "run" holds everything the loop needs to go on.
CREATE TABLE IF NOT EXISTS asst_credit (
    -- the name of the run, which is also the reference that the customer is given
    id            VARCHAR(64)   NOT NULL PRIMARY KEY,
    customer_id   INT           NOT NULL,
    -- what the customer wrote
    request       TEXT          NOT NULL,
    -- the proposal as the tools server checked it: the charge as billing has it, and what is asked for
    bill_id       INT           NOT NULL,
    charge_code   VARCHAR(16)   NOT NULL,
    description   VARCHAR(200)  NOT NULL,
    charge_amount DECIMAL(12,2) NOT NULL,
    amount        DECIMAL(12,2) NOT NULL,
    -- the model's sentence for the person who decides
    reason        VARCHAR(400)  NOT NULL,
    status        VARCHAR(16)   NOT NULL,
    -- the run as it stopped, as JSON
    run           TEXT          NOT NULL,
    created_at    TIMESTAMP     NOT NULL
);

-- The decision on a proposal: who made it, as the advisers' screen says, the sentence that goes
-- with it, and when. The table may be there already from an earlier start, so the columns are added.
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS decided_by   VARCHAR(80);
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS decided_note VARCHAR(300);
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS decided_at   TIMESTAMP;

-- What came of an approved proposal at billing, and what the customer was told in the end.
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS applied_at   TIMESTAMP;
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS applied_note VARCHAR(400);
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS answer       TEXT;
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS answered_at  TIMESTAMP;

-- The audit trail of the credits: one row for everything that happened to a proposal, in order.
-- Rows are added and never changed. "previous" and "hash" tie each row to the one before it.
CREATE TABLE IF NOT EXISTS asst_credit_audit (
    credit_id VARCHAR(64)  NOT NULL,
    seq       INT          NOT NULL,
    -- when, as text, because it is a part of the fingerprint exactly as it is written
    happened_at VARCHAR(40) NOT NULL,
    event     VARCHAR(24)  NOT NULL,
    -- who: a part of this service, or a person as the advisers' screen named them
    actor     VARCHAR(100) NOT NULL,
    -- what exactly, as JSON
    detail    TEXT         NOT NULL,
    previous  VARCHAR(64)  NOT NULL,
    hash      VARCHAR(64)  NOT NULL,
    PRIMARY KEY (credit_id, seq)
);

-- Where the trail of a proposal ends: the number and the fingerprint of its last entry, kept on the
-- proposal itself and written with every entry. A trail that was cut short no longer agrees with it.
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS trail_entries INT;
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS trail_hash    VARCHAR(64);

-- Section 17. A request that found another proposal open for the same charge is kept as a row of
-- its own, closed at once, with the reference of the proposal that was open.
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS same_as VARCHAR(64);

-- Section 17. An approved credit that is not written yet is tried again by a job: how often it has
-- been tried, and when it may be tried next. While one instance works on it, that time is its lease.
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS tries       INT DEFAULT 0;
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS next_try_at TIMESTAMP WITH TIME ZONE;

-- Section 17. A credit that was written and has to be taken back: who asked for that, why, and when.
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS reversal_by   VARCHAR(80);
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS reversal_note VARCHAR(300);
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS reversal_at   TIMESTAMP WITH TIME ZONE;

-- Section 17. A run of the credit agent while it works, written before every model call. If the
-- instance that runs it dies, another one takes it over when the lease is over, and finishes it.
-- "owner" is the one execution that may write it: an execution that was taken over writes nothing.
CREATE TABLE IF NOT EXISTS asst_run (
    id          VARCHAR(64)  NOT NULL PRIMARY KEY,
    customer_id INT          NOT NULL,
    -- RUNNING while it works, WAITING once it waits for a person (see asst_credit), ENDED with an answer
    status      VARCHAR(16)  NOT NULL,
    -- the run as text, as it was before its last model call; emptied when it ends
    state       TEXT         NOT NULL,
    owner       VARCHAR(64)  NOT NULL,
    lease_until TIMESTAMP WITH TIME ZONE NOT NULL,
    -- how often an execution has taken this run on: the first one, and every takeover
    attempts    INT          NOT NULL,
    stop        VARCHAR(24),
    answer      TEXT,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

-- Section 17. The app's own name for a request, and a fingerprint of what the request said. The same
-- name from the same customer is the same request: one run, whatever the network did to the first.
ALTER TABLE asst_run ADD COLUMN IF NOT EXISTS request_key  VARCHAR(80);
ALTER TABLE asst_run ADD COLUMN IF NOT EXISTS request_hash VARCHAR(64);
CREATE UNIQUE INDEX IF NOT EXISTS asst_run_request_key_ux ON asst_run (customer_id, request_key);

-- Section 20. One row for every letter that the agent drafts an answer for, keyed by the mail
-- gateway's name for the letter. A second request for the same letter gets this row, not a new run.
CREATE TABLE IF NOT EXISTS asst_letter_draft (
    letter_id   VARCHAR(64)  NOT NULL PRIMARY KEY,
    -- RUNNING while one request drafts it, then DONE
    status      VARCHAR(16)  NOT NULL,
    -- the draft as JSON, once the status is DONE
    draft       TEXT,
    -- milliseconds since 1970, UTC: no time zone can move them
    started_ms  BIGINT       NOT NULL,
    finished_ms BIGINT,
    -- what was asked: a hash of the customer and the question. The same name for another request is refused
    request_hash VARCHAR(64) NOT NULL
);

-- Section 21: what the screen found in the request that looks like words for the model. Null for none.
ALTER TABLE asst_credit ADD COLUMN IF NOT EXISTS signs TEXT;

-- Section 21: a question that an answer said was passed on to an adviser. The row is written before the
-- answer leaves; one row for a run, however often the run ended.
CREATE TABLE IF NOT EXISTS asst_handover (
    id          BIGINT       GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    run_id      VARCHAR(64)  NOT NULL UNIQUE,
    customer_id INT          NOT NULL,
    question    TEXT         NOT NULL,
    answer      TEXT         NOT NULL,
    -- how the run ended: ANSWERED when the model itself said it would pass the question on
    why         VARCHAR(24)  NOT NULL,
    status      VARCHAR(8)   NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    closed_by   VARCHAR(60),
    closed_note VARCHAR(300),
    closed_at   TIMESTAMP WITH TIME ZONE
);

-- Section 21: the kill switches. A row for every time one was pressed; the last row of a name is its position.
CREATE TABLE IF NOT EXISTS asst_switch (
    id        BIGINT       GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    name      VARCHAR(40)  NOT NULL,
    turned_on BOOLEAN      NOT NULL,
    reason    VARCHAR(300) NOT NULL,
    by_whom   VARCHAR(60)  NOT NULL,
    at        TIMESTAMP    NOT NULL
);
-- A first row for each switch, on, where a switch has none. A name without a row counts as off.
INSERT INTO asst_switch (name, turned_on, reason, by_whom, at) SELECT 'model', TRUE, 'Installed.', 'schema.sql', CURRENT_TIMESTAMP
    WHERE NOT EXISTS (SELECT 1 FROM asst_switch WHERE name = 'model');
INSERT INTO asst_switch (name, turned_on, reason, by_whom, at) SELECT 'selfservice', TRUE, 'Installed.', 'schema.sql', CURRENT_TIMESTAMP
    WHERE NOT EXISTS (SELECT 1 FROM asst_switch WHERE name = 'selfservice');
INSERT INTO asst_switch (name, turned_on, reason, by_whom, at) SELECT 'credits', TRUE, 'Installed.', 'schema.sql', CURRENT_TIMESTAMP
    WHERE NOT EXISTS (SELECT 1 FROM asst_switch WHERE name = 'credits');
