# 0008 The agent loop is our own code, not a framework's

Status: accepted
Decided: 2026-11-27
Owner: the owner of the self-service assistant
Look again by: 2027-02-28
Supersedes: none

## The question

A ticket said that the self-service loop had grown to six hundred lines; counted in section 14,
the class had 290 and its package 1,020. Should it move onto a framework's
orchestration, and should a run that waits for a person use the framework's confirmation of a
tool call?

## What we chose

Keep the loop hand-written: the state of a run, a pure router that picks the next move, events,
and a pause that writes the whole run to PostgreSQL. Spring AI 2.1.0 has a confirmation of a tool
call, and the application still stores the stopped reply itself; it has no durable run and no
orchestration engine. LangChain4j's agents module is marked experimental by its own documentation.

## What it costs

We maintain a loop, its saved format and its tests, and since section 17 also the record of a run
before every model call, the leases and the take-over of a run that died. Section 21 added the screen, the
rules for proposals and answers, and the switches to the same loop, and section 23 its meters and traces.
A developer who joins knows the framework and not our loop. Every feature a framework adds later is a feature we either build or go without.

## What would change it

A Spring AI release with durable runs or an orchestration engine, or a second framework's agents
leaving beta. Whoever owns the loop reads the release notes of each minor version and writes here
whether this still holds.

## Held by

- person: the owner of the self-service assistant, at each Spring AI minor release, reads its notes against this record
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/loop/SavedRunTest.java#aRunThatIsLoadedKnowsEverythingItKnewWhenItWasWritten
