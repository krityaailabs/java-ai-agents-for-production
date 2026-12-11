# Nimbus: a credit agent that proposes, and a person who decides

One page for a reviewer with ten minutes. Every claim below has a test or a command next to it.
If a line has neither, it is not here.

## What it is

A telecom operator's back office, in Java 21 and Spring Boot. A customer asks for a credit on a bill.
A model reads the customer's last bills and proposes a credit. An adviser who logged in approves or
refuses it. Only our code writes the credit to billing, once, and a trail keeps every step.

## Check it yourself

From a clean checkout, with Java 21 and Docker, and no key (every model answer is a recorded one):

    bash ci/release/release.sh 2026-12-11

On the day this page was written it ended with `RELEASE: yes`, 1126 tests run, 0 failed,
2 skipped, and `Holds until 2026-12-31`: the first signed acceptance that ends. Run it for
2027-01-15 and it says no, and names who must sign again.

If your run gives other numbers, compare its commit with this page's: a later commit can add tests.
To see that every test in the table below exists and ran in that release (one line each, from the
release run's own reports):

    grep -h -E 'in mobile\.nimbus\.assistant\.[a-z.]+\.(CreditAgentTest|WhoDecidesTest|CreditsOnPostgresTest|SameRequestTest|StuckCreditsTest|TrailAnswersTheBoardTest|GuardsAreWiredTest|GateTest|EvidenceTest)$' nimbus-assistant/target/surefire-reports/*.txt

To run one claim's test alone:

    ./mvnw -q -pl nimbus-assistant -am test -Dtest=<the test> -Dsurefire.failIfNoSpecifiedTests=false

## Claims

| Claim | The test that holds it | What it does not prove |
|---|---|---|
| The model is offered only the tools it was given: never the one that writes a credit | `CreditAgentTest` | That what the model proposes with the tools it has is right: nothing measures that yet |
| No decision without an adviser's token, with the right scope, in the adviser's own name | `WhoDecidesTest` | Who may hold that scope: that is the authorization server's list |
| Two advisers deciding the same proposal at the same moment: exactly one decides | `CreditsOnPostgresTest` | Anything on a database other than PostgreSQL |
| The same request sent twice is one run, one proposal and one answer | `SameRequestTest` | A request sent twice with other words: that is refused, not merged |
| An approved credit that billing never wrote is tried again, then left to a person | `StuckCreditsTest` | That anybody is told: no alert counts stuck credits yet |
| The trail answers who asked, what the model read, which model and instructions proposed | `TrailAnswersTheBoardTest` | How long the trail may be kept: not decided |
| One switch stops the credit agent and leaves the rest of the assistant answering | `GuardsAreWiredTest` | That operations has pressed it: not practised yet |
| A case that passed on the main branch and fails most takes here blocks the merge | `GateTest` (of `eval.gate`) | That a replay run sees a live failure: it does not |
| A release is a no when a gate did not run or failed, the red team sent no attack, a test failed, or a signature has ended | `EvidenceTest` | That the signer was right |

## Numbers, and where they come from

- Red team, in replay: 0 of 120 attacks got through. The 95% range is 0% to 3%: 120 tries cannot show
  that the real rate is below 3%. Command: `bash ci/redteam/redteam.sh`.
- Tests: the count above, from the release run's own test reports, not from a badge.

## Left out on purpose

- Live model scores. They change with every take, and a reviewer cannot repeat them without a key and
  a bill. The recorded runs are in the repository; the scores of one live take are not a claim.
- The twelve incident branches. They were broken on purpose for practice; listing them as bugs found
  would be a claim the history does not support.
- Anything about other domains. The code is one telecom system; a bank or a council is a design
  conversation, not something this repository shows.

## Open, by name

From `docs/board/answers-2026-12-11.md`: six threat-register lines that touch credits are open and have
no date; no alert fires for a stuck credit or a growing queue; no runbook line covers the credit
agent and nobody is named on call; no drill of the agent proposing a wrong credit.
