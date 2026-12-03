-- LINE EVENT LOG. Written every night by a job of the provisioning platform. It was in the 2019
-- dump with the rest. Nobody wrote down what the codes mean.
--
-- A database that was created before section 18 does not have this table: the scripts in this
-- folder run only when the database is made. This file can be run again at any time:
--   docker compose exec -T postgres psql -U nimbus -d nimbus < db/init/03_line_events.sql
CREATE TABLE IF NOT EXISTS ln_evt (
    evt_id  INT PRIMARY KEY,
    msisdn  VARCHAR(15) NOT NULL,
    evt_cd  CHAR(2)     NOT NULL,
    rsn_cd  CHAR(2),
    evt_ts  TIMESTAMP   NOT NULL,
    usr_id  VARCHAR(12) NOT NULL,
    rmk     VARCHAR(200)
);

CREATE INDEX IF NOT EXISTS ln_evt_msisdn_ix ON ln_evt (msisdn, evt_ts);

-- Synthetic data. No real customers.
INSERT INTO ln_evt (evt_id, msisdn, evt_cd, rsn_cd, evt_ts, usr_id, rmk) VALUES
 (7001, '+915550101288', 'BR', 'CR', '2025-12-01 11:02:00', 'CC0090',  'going abroad 1 yr, wants no charges'),
 (7002, '+915550101288', 'UB', NULL, '2026-01-15 10:20:00', 'CC0090',  'acct closed on request, line released'),
 (7003, '+915550101163', 'BR', 'LS', '2026-06-02 09:14:00', 'CC0417',  'cust rptd handset stolen at station. sounded drunk, verify ID twice'),
 (7004, '+915550101163', 'UB', NULL, '2026-06-09 16:40:00', 'CC0417',  'new SIM issued, id checked'),
 (7005, '+915550101105', 'BR', 'NP', '2026-10-21 02:10:00', 'BATCH',   'auto bar, bl 90216 unpaid 16d')
ON CONFLICT (evt_id) DO NOTHING;

-- What the assistants' tools server may read of that table, and nothing more: no user ids and no
-- remarks. The view belongs to the owner of the table, so it can read the table. The role below
-- can read the view, and cannot read the table.
CREATE OR REPLACE VIEW line_events_for_tools AS
    SELECT evt_id, msisdn, evt_cd, rsn_cd, evt_ts FROM ln_evt;

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'nimbus_tools_ro') THEN
        -- A password for a laptop, like the one in docker-compose.yml.
        CREATE ROLE nimbus_tools_ro LOGIN PASSWORD 'tools-local';
    END IF;
END
$$;

GRANT SELECT ON line_events_for_tools TO nimbus_tools_ro;
-- Since PostgreSQL 15 nobody but the owner may create tables in the schema public. Everybody may
-- create temporary tables, unless that is taken away: from this database it is. The database is
-- named by the server, because the tests make it under another name.
DO $$
BEGIN
    EXECUTE format('REVOKE TEMPORARY ON DATABASE %I FROM PUBLIC', current_database());
END
$$;
