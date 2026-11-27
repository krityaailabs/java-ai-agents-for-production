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
