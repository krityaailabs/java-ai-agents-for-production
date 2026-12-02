# 0003 A person decides on a credit, and the token names the person

Status: accepted
Decided: 2026-11-30
Owner: the owner of the credit agent, with the owner of the authorization server
Look again by: 2027-03-31
Supersedes: none

## The question

Until lecture 15.10 the advisers' screen sent the approver's name in the request, and anybody who
could reach the address could approve in any name. Who may decide, and how do we know who did?

## What we chose

The decision needs an access token with the scope `credits:decide`. Only the advisers' screen can
get that scope, and only through a person's login with the device authorization grant. The
approver is the token's subject. A request that names an approver in its body is refused with 422.

## What it costs

Every adviser logs in again every five minutes, the life of the token, because there is no
refresh. Every person the authorization server knows counts as an adviser, with no limit for
each adviser. Section 21 put the list of questions passed on to an adviser, and the press of a switch, behind the same token. The internal addresses that only read still need no token. Since section 17 an adviser can
also take a written credit back; that address asks for the same scope, and no test of this record
calls it without a token yet.

## What would change it

The company's directory taking over the logins, or a limit for each adviser. Either changes who
gets the scope, and this record is replaced.

## Held by

- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/WhoDecidesTest.java#withoutATokenNobodyDecidesAndTheRefusalSaysWhatIsMissing
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/WhoDecidesTest.java#anAdviserCannotDecideInSomebodyElsesName
- test: nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/WhoDecidesTest.java#theAdviserWhoLoggedInIsWhoDecidedInTheAnswerInWhatGoesToTheToolsServerAndInTheTrail
- test: nimbus-auth/src/test/java/mobile/nimbus/auth/TokensTest.java#noHostThatAsksInItsOwnNameCanGetTheScopeForDecidingOnACredit
- test: nimbus-auth/src/test/java/mobile/nimbus/auth/TokensTest.java#theAdvisersScreenCannotGetATokenInItsOwnName
