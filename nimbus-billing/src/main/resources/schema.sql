-- Credits. The 2019 dump has no table for them: until now a credit was a ticket to the billing
-- team. One row is one credit against one charge line of one bill, in paise. Billing puts the
-- rows of a customer on the next bill. The amount of the bill that was credited is not changed.
CREATE TABLE IF NOT EXISTS bl_adj (
    adj_id  SERIAL       PRIMARY KEY,
    bl_id   INT          NOT NULL,
    ln_no   INT          NOT NULL,
    amt     INT          NOT NULL,
    rsn     VARCHAR(200) NOT NULL,
    -- who asked billing for it: a name that the caller gives
    crt_by  VARCHAR(80)  NOT NULL,
    crt_ts  TIMESTAMP    NOT NULL
);

-- The caller's own name for a credit. The same name twice is the same credit, and is written once:
-- the index is what makes that true, also for two requests that arrive at the same moment.
-- The table may be there already from an earlier start, so the column is added.
ALTER TABLE bl_adj ADD COLUMN IF NOT EXISTS ref VARCHAR(64);
CREATE UNIQUE INDEX IF NOT EXISTS bl_adj_ref_ux ON bl_adj (ref);

-- Section 17. The outbox: a message that billing owes the rest of Nimbus, written in the same
-- transaction as the change it is about. A relay sends it to the broker and notes when the broker
-- confirmed it. A message that was sent and not noted is sent again: whoever reads these messages
-- must take the same message id twice as one message.
CREATE TABLE IF NOT EXISTS bl_outbox (
    id         SERIAL       PRIMARY KEY,
    -- the routing key, such as bill.credited
    topic      VARCHAR(40)  NOT NULL,
    body       VARCHAR(400) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    -- when the broker confirmed it; NULL while it waits to be sent
    sent_at    TIMESTAMP WITH TIME ZONE
);
-- The relay looks only for what is not sent yet.
CREATE INDEX IF NOT EXISTS bl_outbox_unsent_ix ON bl_outbox (id) WHERE sent_at IS NULL;

-- Section 17. A credit is never deleted or changed. One that should not have been given is taken
-- back by a row of its own: the opposite amount, on the same line, under a reference of its own,
-- with the credit it takes back in rev_of. One reversal for one credit, held by the index.
ALTER TABLE bl_adj ADD COLUMN IF NOT EXISTS rev_of INT;
CREATE UNIQUE INDEX IF NOT EXISTS bl_adj_rev_of_ux ON bl_adj (rev_of);
