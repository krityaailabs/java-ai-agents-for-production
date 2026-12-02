# 0011 The self-service host never reads a bill's detail lines

Status: accepted
Decided: 2026-11-27
Owner: the owner of the self-service assistant
Look again by: 2027-03-31
Supersedes: none

## The question

Section 13 gave each host the scopes its job needs. The adviser's assistant reads a bill's detail
lines with the scope `bills:detail`. Should the customer's self-service host read them too?

## What we chose

No. The self-service host asks for `bills:read`, and with the profile `lines` of section 18 for
`lines:read`. The authorization server gives its client those two scopes and no scope for detail
lines. The tools server refuses the tool `bill` to a token without `bills:detail`.

## What it costs

A customer who asks about one line of a bill gets the bill's summary and, for the line, an
adviser. Some questions take longer to answer.

## What would change it

A tool for detail lines that answers for the caller's own customer only, checked on the tools
server, with a test that a token of one customer cannot read another's lines.

## Held by

- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/board/SelfServiceScopeRuleTest.java#theSelfServiceHostCannotAskForBillDetail
- test: nimbus-tools/src/test/java/mobile/nimbus/tools/WhoMayCallTest.java#aCallWithoutTheToolsScopeIsForbiddenAndToldWhichScopeIsMissing
