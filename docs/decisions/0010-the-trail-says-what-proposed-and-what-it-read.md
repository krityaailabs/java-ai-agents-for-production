# 0010 The trail says what proposed a credit and what it had read

Status: accepted
Decided: 2026-12-02
Owner: the owner of the credit agent
Look again by: 2027-03-31
Supersedes: none

## The question

The board asked to see one credit explained from end to end, after the customer had been
answered. The trail said who asked, who decided and what was written. It could not say what the
model had read before it proposed, nor which model, instructions and tools proposed it: that was
in the saved run, and the run is deleted once the customer is answered.

## What we chose

The entry for a proposal also keeps what the agent was made with (the model asked for, a
fingerprint of the instructions, each offered tool with its pin) and every tool call of the run
before the proposal, with its arguments and its result as the model was given it. The entry for an
answer that the model wrote keeps what made the model's answer too. Each lands in the chained trail
of record 0006.

## What it costs

The trail now keeps bill data as the model read it, which is personal data, for as long as the
trail is kept, and it grows with every tool call. The instructions are kept as a fingerprint: it
proves which text, only as long as the texts are kept, here in the history of the code; to find the
version, hash `CreditAgent.INSTRUCTIONS` at each commit that changed `CreditAgent.java`. The model
is the name we asked for; the provider's reply also names a model, and we do not keep that yet. The
tools are those configured, each with its pin: a tool whose words no longer fit its pin is left out of
the request, and the trail still lists it. What the loop really offered on a run is not kept yet.

## What would change it

A request to erase a customer's data, which would need the results to be kept apart from the
chain, under a key of their own. Instructions edited outside the code, which would need a store of
every version.

## Held by

- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/TrailAnswersTheBoardTest.java#whatDidTheModelLookAtBeforeItProposed
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/TrailAnswersTheBoardTest.java#whatProposedItWhichModelWhichInstructionsWhichTools
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/TrailAnswersTheBoardTest.java#whatWasTheCustomerToldAndWhatWroteIt
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/LookedAtTest.java#callsWhoseArgumentsWereNotJsonAreKeptAsSentAndCallsOfTheProposingReplyAreLeftOut
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/LookedAtTest.java#aRunThatCannotBeReadStillGivesAProposalAndTheTrailSaysWhy
