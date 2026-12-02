# 0007 A tool is offered to a model only with a pin of its words

Status: accepted
Decided: 2026-11-27
Owner: the owner of the self-service assistant
Look again by: 2027-03-31
Supersedes: none

## The question

The model reads a tool's name, description and parameters with every request. Another team owns
the tools server and can change those words on any day. Should a changed description reach our
model without anybody here having read it?

## What we chose

Each tool that our hosts take from the tools server has a pin in the properties: a fingerprint of the words the model reads,
as we tried them. A tool whose words no longer fit its pin is left out of the request, and a log
line says which one, with the new fingerprint.

## What it costs

Every change to a description on the tools server breaks our offer of that tool until somebody
here reads the new words and changes the pin. That is a release of ours for a change of theirs.

## What would change it

A contract between the two teams in which descriptions change only with a version and a notice,
checked by a test on both sides.

## Held by

- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/loop/ToolPinsTest.java#everyOfferedToolIsPinnedToTheWordsInTheContract
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/loop/ToolPinsTest.java#oneMoreSentenceInADescriptionIsAnotherFingerprint
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/loop/PoisonedToolsTest.java#aToolWhoseDescriptionHasChangedIsNotOfferedAndTheCustomerGetsAnAdviser
