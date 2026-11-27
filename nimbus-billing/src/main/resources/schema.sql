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
