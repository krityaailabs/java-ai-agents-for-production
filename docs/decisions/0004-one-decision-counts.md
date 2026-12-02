# 0004 One decision counts, however many arrive

Status: accepted
Decided: 2026-11-27
Owner: the owner of the credit agent
Look again by: 2027-03-31
Supersedes: none

## The question

Two advisers can press a button on the same proposal at the same moment, on two instances of the
service. A proposal can also run out of time while somebody decides. Which decision counts?

## What we chose

One conditional `UPDATE` that changes the row only while it still waits and is still in time. The
database changes it for exactly one caller. The second caller gets 409 and reads who decided. The
sweep that expires proposals uses the same condition the other way round, so a proposal is decided
or expires, never both. The reversal of section 17 follows the same rule: one conditional
`UPDATE` on a credit that is still applied, and the second caller gets 409.

## What it costs

The rule lives in PostgreSQL's behaviour under Read Committed: a second `UPDATE` waits for the
first and evaluates its condition again. A test on the in-memory database of the other tests does
not prove that, so the proof needs a container.

## What would change it

A move to a database that behaves differently under concurrent updates, or decisions that need two
people. Either needs a new record and a new test against the real engine.

## Held by

- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/CreditsOnPostgresTest.java#whenTwoAdvisersDecideAtTheSameMomentExactlyOneOfThemDecides
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/CreditsOnPostgresTest.java#aProposalIsDecidedOrItExpiresAndNeverBoth
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/CreditFlowTest.java#aSecondDecisionIsToldWhoDecidedAndWritesNothing
