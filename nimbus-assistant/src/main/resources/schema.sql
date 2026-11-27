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
