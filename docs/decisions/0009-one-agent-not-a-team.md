# 0009 Self-service stays one agent, not a supervisor with specialists

Status: accepted
Decided: 2026-11-28
Owner: the owner of the self-service assistant
Look again by: 2027-02-28
Supersedes: none

## The question

"One agent is doing too much." Should the self-service agent be split into a supervisor with a
bills specialist and a rules specialist, on our loop or on a framework?

## What we chose

One agent. It gets the policy extracts as data, so that its answer check can read their amounts.
Measured in section 16 on 26 questions, three takes each: right on 77 of 78, with fewer model
calls and a lower price than every split design that was as good. The property
`nimbus.team.one.pieces=data` is the change; the course's code keeps the old default so that its
recordings stay valid.

## What it costs

One agent holds every tool, so a mistake in one job's instructions can reach the other job. The
evidence is one customer, one model and one set of questions.

## What would change it

A third job joining the agent; separate owners for billing and policy; jobs that need different
models or different checks; a second set of questions written before the run.

## Held by

- person: the owner of the self-service assistant, when a job is added or an owner changes, runs the comparison of section 16 again
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/team/OneAgentWithDataTest.java#theOneAgentWithExtractsAsDataAnswersTheRuleThatItHeldBackAsWords
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/team/OneAgentWithDataTest.java#theOneAgentWithExtractsAsDataAnswersBothHalvesOfAQuestion
