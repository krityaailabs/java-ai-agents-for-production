# 0006 The trail is written with the change, and each entry is chained to the one before

Status: accepted
Decided: 2026-11-27
Owner: the owner of the credit agent
Look again by: 2027-03-31
Supersedes: none

## The question

Somebody will have to answer for a credit months later. What happened to it, in which order, and
who did each thing? And would we notice if a line of that story had been changed?

## What we chose

One row in `asst_credit_audit` for each thing that happens to a proposal, written in the
transaction that makes the change. Each row carries a fingerprint of itself and of the row before.
The proposal keeps the fingerprint of its last row, so a trail cut short at its end shows too. Each
fingerprint also goes to the log after commit.

## What it costs

Somebody who can write the table can rewrite everything after one row, fingerprints included; only
a comparison with the log shows it. A crash after billing wrote a credit and before our row was
written leaves the trail at the decision until the job of section 17 asks billing again under the
same name, and for good if that job gives up and no person follows. The trail keeps what the
customer wrote after the conversation is deleted.

## What would change it

A request to erase a customer's data, which this trail cannot honour yet. Or a key outside the
database for the fingerprints, which would make a rewrite show without the log.

## Held by

- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/CreditAuditTest.java#anEntryThatIsChangedAfterwardsNoLongerFits
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/CreditAuditTest.java#aTrailThatIsCutShortAtItsEndShowsToo
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/CreditAuditTest.java#whenTheEntryCannotBeWrittenTheChangeIsNotMadeEither
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/CreditAuditTest.java#whoeverRewritesTheLastEntryAndItsFingerprintIsNotCaughtByTheTableAlone
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/board/BoardRulesTest.java#onlyTheTrailItselfWritesTheTrailTable
