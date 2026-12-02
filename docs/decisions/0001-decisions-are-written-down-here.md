# 0001 Decisions are written down here, and each names what holds it

Status: accepted
Decided: 2026-12-02
Owner: the architecture board's contact in the platform team
Look again by: 2027-06-30
Supersedes: none

## The question

The architecture board asked for the decisions behind the credit agent. Until now they were in
lecture scripts, pull request descriptions and a handout. None of those is next to the code, and
none of them fails when the code changes.

## What we chose

One Markdown file for each decision, in `docs/decisions`, numbered, never renumbered. Each has a
status, a date, an owner (a role, not a person), a date by which somebody looks at it again, and a
list of what holds it. A holder is a test that fails when the code stops doing what the record
says, or a person who checks it by the date. A record that is replaced stays, with the status
"superseded by" and the number of its successor.

## What it costs

Somebody writes a record for each decision that the board would ask about, and keeps the list in
the README. A test that is renamed breaks the build until the record is changed too. That is
the point, and it is also a cost every time somebody tidies up test names.

## What would change it

The company adopting a tool for records, such as a wiki the board already reads. Then keep the
"held by" lines and the test that checks them, and move the text.

## Held by

- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/board/DecisionRecordsTest.java#everyRecordHasItsFieldsAndItsParts
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/board/DecisionRecordsTest.java#everyTestThatARecordNamesExists
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/board/DecisionRecordsTest.java#theListInTheReadmeIsTheListOfRecordsWithTheirStatus
