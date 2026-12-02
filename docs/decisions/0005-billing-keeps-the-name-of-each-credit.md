# 0005 Each credit has a name, and billing keeps it

Status: accepted
Decided: 2026-11-27
Owner: the owner of billing
Look again by: 2027-03-31
Supersedes: none

## The question

The desk asks billing to write an approved credit and no answer comes back. Was it written? If the
desk asks again, is the customer credited twice?

## What we chose

The credit's name is the reference of the proposal. It goes with every request to write it, and
billing keeps it under a unique index: the same name twice is one credit. Billing also holds the
limit for a charge, under a lock on the charge line, so two credits under two names cannot
together pass the charge.

## What it costs

Billing changed: a table, an index, and its endpoints for credits. Every caller that writes a
credit must send a name, and a credit without one is refused. Since section 17 the desk asks again
by itself under the same name: three tries, then a job that tries up to eight times. After that a
person does, from the list of credits that got stuck.

## What would change it

Billing being replaced by a system that cannot keep a caller's name. Then the name has to be kept
on our side, with a way to ask that system what it already has.

## Held by

- test: nimbus-billing/src/test/java/mobile/nimbus/billing/BillingControllerTest.java#theSameReferenceTwiceIsOneCreditAndOneMessage
- test: nimbus-billing/src/test/java/mobile/nimbus/billing/BillingControllerTest.java#twentyRequestsAtTheSameMomentUnderOneReferenceWriteOneCredit
- test: nimbus-billing/src/test/java/mobile/nimbus/billing/BillingControllerTest.java#twoCreditsForTheWholeOfOneLineAtTheSameMomentUnderTwoReferencesWriteOne
- test: nimbus-tools/src/test/java/mobile/nimbus/tools/CreditToolsTest.java#aCreditWithoutAReferenceOfItsOwnIsNotWritten
