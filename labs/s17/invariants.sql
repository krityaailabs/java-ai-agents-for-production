-- What must be true of the credit flow after any failure, once the jobs have had their time (section 17).
-- Each query returns one row: the name of the rule, and how many rows break it. 0 is a pass.
-- usage: docker compose exec -T postgres psql -U nimbus -d nimbus -At -F ' ' -f - < labs/s17/invariants.sql

-- 1. A reference is written into billing once. (Billing's unique index holds this; the check says that nobody went around it.)
SELECT 'one billing row for each reference', count(*) FROM (
    SELECT ref FROM bl_adj WHERE ref IS NOT NULL GROUP BY ref HAVING count(*) > 1) twice;

-- 2. Every credit in billing belongs to a proposal that a person approved, and every written proposal has its credit.
-- Only the credits that the desk wrote: billing's own staff write credits too, and those have no proposal.
SELECT 'no credit without an approved proposal', count(*) FROM bl_adj adj
    WHERE adj.amt > 0 AND adj.crt_by LIKE 'credit-desk for %' AND NOT EXISTS (SELECT 1 FROM asst_credit c WHERE c.id = adj.ref
        AND c.status IN ('APPLIED', 'REVERSING', 'REVERSED'));
SELECT 'no written proposal without its credit', count(*) FROM asst_credit c
    WHERE c.status IN ('APPLIED', 'REVERSING', 'REVERSED') AND NOT EXISTS (SELECT 1 FROM bl_adj adj WHERE adj.ref = c.id);

-- 3. A reversal for every proposal that says it was taken back, and for no other.
SELECT 'a reversal exactly where one was asked for', count(*) FROM asst_credit c
    WHERE (c.status = 'REVERSED') <> EXISTS (SELECT 1 FROM bl_adj adj WHERE adj.ref = c.id || '/reversal');

-- 4. At most one open proposal for one charge.
SELECT 'one open proposal for each charge', count(*) FROM (
    SELECT bill_id, charge_code FROM asst_credit WHERE status IN ('WAITING', 'APPROVED')
    GROUP BY bill_id, charge_code HAVING count(*) > 1) open;

-- 5. Every credit and every reversal has its message in the outbox, once, and the broker has confirmed it.
SELECT 'one message for each row of billing', count(*) FROM bl_adj adj
    WHERE adj.ref IS NOT NULL AND (SELECT count(*) FROM bl_outbox o WHERE o.body ~ ('"adjId":' || adj.adj_id || '[,}]')) <> 1;
SELECT 'every message confirmed', count(*) FROM bl_outbox WHERE sent_at IS NULL;

-- 6. Nothing is left half done: no run still working, no approved credit that nobody writes.
SELECT 'no run left working', count(*) FROM asst_run WHERE status = 'RUNNING';
SELECT 'no approved credit left unwritten', count(*) FROM asst_credit WHERE status IN ('APPROVED', 'REVERSING');

-- 7. The ticket of lecture 17.1, as a rule of the business, not of the mechanics: one charge credited by two proposals
--    that are both still in force. It may be meant (a second mistake on the same line); a person decides. So a count
--    above 0 here is an alert for a person, not a broken mechanic: its name ends in "(alert)", and the drill says ALERT.
SELECT 'no charge credited by two proposals (alert)', count(*) FROM (
    SELECT bill_id, charge_code FROM asst_credit WHERE status IN ('APPLIED', 'REVERSING')
    GROUP BY bill_id, charge_code HAVING count(*) > 1) twice;
