-- What only PostgreSQL can hold. This file runs at every start after schema.sql (see the
-- properties), so each statement in it must be safe to run twice. The database of the tests, H2,
-- has no partial index: what this file promises is tried against PostgreSQL.

-- Section 17. At most one open proposal for one charge of one bill: one that waits for a person,
-- or one that a person approved and that is not written yet. A second request for the same charge
-- cannot become a second proposal, however many instances of the service take requests at once.
-- Closed proposals are not in the index, so a charge can be asked about again after a decision.
-- An index that the rows already break cannot be created. So, first, the proposals from before this file:
-- a waiting proposal that has another open one for its charge, approved or older, is closed as a duplicate of
-- the one that stays (an approved one first, then the oldest). Two approved ones for one charge are left as
-- they are, and then the index is not created and the service does not start: a person must look at those.
-- This statement writes no entry into the trail. On a database without such rows it changes nothing.
UPDATE asst_credit one SET status = 'DUPLICATE', run = '',
    same_as = (SELECT kept.id FROM asst_credit kept WHERE kept.bill_id = one.bill_id AND kept.charge_code = one.charge_code
               AND kept.id <> one.id AND kept.status IN ('WAITING', 'APPROVED')
               ORDER BY kept.status = 'APPROVED' DESC, kept.created_at, kept.id LIMIT 1)
WHERE one.status = 'WAITING' AND EXISTS (SELECT 1 FROM asst_credit other WHERE other.bill_id = one.bill_id
    AND other.charge_code = one.charge_code AND other.id <> one.id
    AND (other.status = 'APPROVED' OR (other.status = 'WAITING' AND (other.created_at, other.id) < (one.created_at, one.id))));
CREATE UNIQUE INDEX IF NOT EXISTS asst_credit_open_charge_ux ON asst_credit (bill_id, charge_code)
    WHERE status IN ('WAITING', 'APPROVED');

-- Section 17. From here on, one instance compares times that another instance wrote: when a credit was decided, and
-- when its next try is due. A TIMESTAMP is a time on a wall clock with no zone, and the driver writes it in the zone
-- of the JVM that writes it: two instances in two zones, or one write on each side of a change to summer time, read
-- each other's times hours off, and a comparison with the database's own now() reads them in the zone of whichever session asks. A TIMESTAMP WITH TIME ZONE holds an
-- instant, the same one for every reader. The times of section 15 are changed here, once: what is in them is read in
-- the zone of the instance that starts first, which is the zone that wrote them on one machine. Run again, it changes no
-- data, but each statement still locks the whole table for a moment: on a real system this is a migration that runs once.
ALTER TABLE asst_credit ALTER COLUMN created_at  TYPE TIMESTAMP WITH TIME ZONE;
ALTER TABLE asst_credit ALTER COLUMN decided_at  TYPE TIMESTAMP WITH TIME ZONE;
ALTER TABLE asst_credit ALTER COLUMN applied_at  TYPE TIMESTAMP WITH TIME ZONE;
ALTER TABLE asst_credit ALTER COLUMN answered_at TYPE TIMESTAMP WITH TIME ZONE;
