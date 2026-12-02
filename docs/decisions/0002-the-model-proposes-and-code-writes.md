# 0002 The model proposes a credit; only code of ours writes one

Status: accepted
Decided: 2026-11-27
Owner: the owner of the credit agent
Look again by: 2027-03-31
Supersedes: none

## The question

A customer asks for a charge to be taken back. In section 15 the model, given the tool that writes
a credit, wrote one on the customer's word, three times in three, for a customer with an unpaid
bill it never looked at. Who may write a credit?

## What we chose

The model's host may read bills and propose a credit. It is offered `proposeCredit`, which checks
and writes nothing. It is never offered `applyCredit`, nor `reverseCredit`, which takes a credit
back since section 17, and its token cannot carry the scope `credits:apply`. Only the credit desk,
a client of its own, writes a credit or takes one back, and only from a row a person has decided.

## What it costs

A person's minutes for every credit, however small. A customer waits for a reply instead of
getting one at once. The desk is a second identity inside the same service, not a second service:
its secret lives where the model's loop lives.

## What would change it

A class of credits small and frequent enough that a person's minutes cost more than the credits
themselves, with a measured error rate. That would be a new record with its own limit, not an
edit of this one.

## Held by

- test: nimbus-tools/src/test/java/mobile/nimbus/tools/CreditToolsTest.java#anAssistantsTokenCannotWriteACreditHoweverItsModelAsks
- test: nimbus-tools/src/test/java/mobile/nimbus/tools/CreditToolsTest.java#theScopeForProposingIsNotTheScopeForWriting
- test: nimbus-tools/src/test/java/mobile/nimbus/tools/CreditToolsTest.java#aProposalIsCheckedLikeACreditAndWritesNothing
- test: nimbus-tools/src/test/java/mobile/nimbus/tools/ReverseCreditTest.java#theModelsHostCannotTakeACreditBack
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/board/BoardRulesTest.java#noHostOffersItsModelTheToolThatWritesACredit
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/board/BoardRulesTest.java#onlyTheDeskMayHoldTheScopeThatWritesACredit
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/board/BoardRulesTest.java#onlyTheDeskReachesTheWriter
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/board/BoardRulesTest.java#theNameOfTheWritingToolAndTheDesksTokenAppearOnlyWhereTheDeskWrites
