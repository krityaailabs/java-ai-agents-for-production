CREATE SCHEMA IF NOT EXISTS outage;

-- The text messages this worker wants sent: an outbox, as in lecture 17.7. A sender we do not build
-- reads it, and sends at least once, as every relay does; it gives the SMS gateway the row's id as
-- its idempotency key, or a customer may get one text twice. This worker promises one row a text.
CREATE TABLE IF NOT EXISTS outage.sms_out (
    id      BIGSERIAL PRIMARY KEY,
    line    VARCHAR(15) NOT NULL,
    body    TEXT        NOT NULL,
    made_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- What this worker knows about each line: its status, and the number of the event that said so.
CREATE TABLE IF NOT EXISTS outage.line_state (
    line   VARCHAR(15) PRIMARY KEY,
    tower  VARCHAR(10) NOT NULL,
    status VARCHAR(4)  NOT NULL,
    seq    INT         NOT NULL
);

-- Every event this worker has acted on. The primary key is what refuses the second time. The
-- fingerprint is a hash of what the event said, to notice an id that comes again with other content.
CREATE TABLE IF NOT EXISTS outage.seen_event (
    event_id    VARCHAR(80) PRIMARY KEY,
    fingerprint CHAR(64)    NOT NULL,
    seen_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- The events this worker could not act on, moved here from the dead-letter queue.
CREATE TABLE IF NOT EXISTS outage.dead_letter (
    id        BIGSERIAL PRIMARY KEY,
    body_hash CHAR(64)    NOT NULL UNIQUE,
    body      TEXT        NOT NULL,
    reason    VARCHAR(40) NOT NULL,
    deaths    INT         NOT NULL DEFAULT 1,
    state     VARCHAR(10) NOT NULL DEFAULT 'PARKED',
    died_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
