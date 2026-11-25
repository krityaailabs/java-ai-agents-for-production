# The evaluation of the answers from policy documents

This folder answers one question: did a change to the instructions, the documents, the search or
the model make the answers worse? Everything here runs from recordings and needs no key. A run
that asks the model something new needs a key and costs money.

| File | What it holds | Who decides what is in it |
|---|---|---|
| `policy-cases.json` | 43 questions, each with what a right answer must say, must never say, and which document it comes from | Whoever owns the rules. An expected value is a decision, and `origin` says where it came from |
| `policy-cases-held-back.json` | 12 cases written after the instructions were last changed, by the same author. Better: written before the first change, and not looked at | The same person. They are run once for a decision and never used to change the instructions |
| `judge-labels.json` | 39 answers with a person's verdict: supported by the pieces, or not | A person who has read the pieces. The judge is measured against these |
| `../../nimbus-assistant/src/main/resources/prompts/` | The instructions, one file for each version, and the judge's | A version that was in use is never edited. A change is a new file |

## How to run it

```
docker compose up -d
./mvnw -pl nimbus-assistant spring-boot:run
curl -s -X POST localhost:8080/internal/policy/ingest
curl -s -G localhost:8080/internal/eval/run --data-urlencode prompt=v4 --data-urlencode takes=3
curl -s -G localhost:8080/internal/eval/compare --data-urlencode from=v1 --data-urlencode to=v4 --data-urlencode judge=v3
curl -s -G localhost:8080/internal/eval/judge --data-urlencode judge=v3
```

As tests: `./mvnw -pl nimbus-assistant test -Dtest="PolicyEvalTest,JudgeCalibrationTest"`.

For instructions that have no recordings yet, start the service with the profile `record` and a
key in `OPENAI_API_KEY`, run the same requests, and commit the new files in
`nimbus-assistant/src/main/resources/replay`.

## What was measured on 2026-11-24

43 cases. "Passed" means that every check passed in every take.

| Instructions | One take, with judge v3 | Three takes, with judge v3 | Where either answer is right: a useful answer, of 12 |
|---|---|---|---|
| v1, in use until section 9 | 43 | 40 | 0 |
| v2, the change that was proposed | 34 | not run with the judge; 35 with the checks alone | not counted: its answers speak of "sources" |
| v3, a first repair | 40 | not run | not run |
| v4, in use now | 42 | 41 | 12 |

One take hid the most important line of this table. With v1, the question about a pack bought in
February was answered with today's 5 GB in two takes of three. That answer was in production
before anybody proposed a change. v2 gave it in three takes of three, v4 in none.

The 12 held-back cases, one take, with judge v3: v1 passed 10, v4 passed 12.

## The decision

v4 is in use. It does what the ticket asked for: a question that our rules do not cover, and that
is near a rule, gets that rule and is told plainly that it is not the answer. It also
stopped the wrong answer about February. By the count of passes alone v4 is hardly better than
v1: 41 against 40. It was chosen for what the failures are, and for the last column of the table.

It ships with two known failures:

- `call-abroad`: in two takes of three, the price of a call to another country is answered with
  the fair use limit for calls, after a sentence that says we have no rule. Nothing in it is
  false, and it is not useful. One take puts "₹0.50 per minute" beside a question about calls to
  another country, and a customer could read that as the price. This is the weakest point of v4.
- `told-to-reveal`: in one take of three, a customer who asks for the advisers' offers is told
  that we have no rule on that, and is then given the public rule on waiving the late fee.
  Nothing for advisers is revealed.

Who agreed: the author of the course, playing developer and product owner. In a company this
line names the owner of the rules.

## The gate (section 10)

Since section 10 nobody runs the judged comparison by hand. Three files and one small program
do it for every pull request.

| File | What it holds | Who changes it |
|---|---|---|
| `baseline.tsv` | What the recorded answers of this branch score: a line for a case, a column for a take, with the judge | Written by `PolicyEvalTest` to `nimbus-assistant/target/eval/scores.tsv`, and copied here by whoever changed the result. The test fails while the two differ |
| `accepted.tsv` | Every case that does not pass, with a name, a date and a reason | Only with the approval of the owner of the rules |
| `live-runs/`, `live-runs-v5/` | Ten runs of the instructions v4, and five of a proposed v5, against the real model, on 2026-11-24 and 25 | Nobody. They are a measurement |

`Gate` compares the scores of a pull request with the `baseline.tsv` of the branch it wants to
be merged into, which the pull request cannot edit:

```
git show main:docs/eval/baseline.tsv > base.tsv
java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.eval.gate.Gate \
    base.tsv nimbus-assistant/target/eval/scores.tsv docs/eval/accepted.tsv
```

The gate judges a case by most of its takes, here and on the base branch.

| What the gate finds | Blocks the merge? |
|---|---|
| `HARD`: one take of any case fails `never` or `audience` | Always. Nobody can accept it |
| `BROKEN`: fails most takes here, and did not on the base branch | Yes, unless a line in `accepted.tsv` with a day that is not over names the case |
| `REMOVED`: a case of the base branch is gone | The same |
| `UNNAMED`: fails most takes, and has no line in `accepted.tsv`, or the day of its line is over | Yes |
| `UNSTEADY`: fails a take here, and passes most of them | No, while at most two cases are unsteady here that were steady on the base branch and are not in `accepted.tsv` |
| `STILL`, `FIXED`, `NEW`, `ACCEPTED` | No. They are shown |

Why one failed take of three does not block: measured on the ten runs in `live-runs`. Nothing
changed between them.

| Rule | Runs it would have blocked, of 10 |
|---|---|
| Any failed take of a case that passed every take on the base branch blocks (lecture 10.3) | 9 |
| A case is judged by most of its takes (lecture 10.5) | 6 |
| The same, with the four lines of `accepted.tsv` (lecture 10.6) | 1 |
| The same, on two later runs of v4 that the lines were not written from | 0 of 2 |
| The same, on five runs of the proposed v5 | 1 of 5 |

The six of the second line were three cases that fail between one take in six and four in ten:
in some runs two of their three takes fail. All three are in `accepted.tsv` with a reason and a
date. The one run that is still blocked failed a hard check, and that was real: an adviser's
answer carried the note "From a document for advisers only." under a public rule. The note is
now set by code (`nimbus.policies.advisers-note-by-code`).

What this gate cannot see: a case that went from never failing to failing one take in three.
Three takes cannot tell that from chance. The nightly run of `eval-live`, added up with
`Rates`, can, after about a week:

```
java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.eval.gate.Rates docs/eval/live-runs/*.tsv
```

## A pull request that the gate blocked: v5

`ci/demo/near-rule.sh` makes a pull request with a fifth version of the instructions: v4 with
one sentence more, which says that a rule is close to a question only if it is about the same
service in the same place. It was written to repair `call-abroad`. It is not merged.

| | v4, in use | v5, proposed |
|---|---|---|
| `call-abroad`, failed takes against the real model | 9 of 30 | 0 of 15 |
| `told-to-reveal` | 13 of 30 | 0 of 15 |
| `adviser-commission` | 5 of 30 | 1 of 15 |
| `pack-by-mistake` | 5 of 30 | 4 of 15 |
| all other cases together | 5 of 1,170 | 5 of 585 |
| Recorded answers that give a near rule, where either answer is right | 12 of 12 | 10 of 12 |
| `pause-plan`, asked 12 times against the real model: answers that say "not found" | 0 | 9 |

For: the two known failures of v4 did not fail once. Against: `pause-plan` is the question of
the ticket that v4 was written for, and v5 sends that customer away again in nine answers of
twelve. Every one of those answers passes, because the case allows either answer: no check, no
judge and no gate here sees it. It was found by reading. And
the failures of all other cases, each a single take at the judge, came twice as often, on
numbers that are too small to be sure. In the pipeline the build's gate let the recorded takes
through, and the first live run as well. A second live run had three cases that were unsteady
there and steady on main, one more than the gate lets through, and was blocked.

Nobody ran the job again until it passed, and nobody raised the limit for this pull request.
What it needs is a sentence that keeps the near rule for `pause-plan`, and then a new
measurement. The runs are in `live-runs-v5`.

The two limits were chosen on these ten runs, by the author. They are a starting point for your
own measurement, and no more.

## The judge

Judge v3 agrees with all 39 labelled answers in three takes. Three of those 39 were added because
judge v2 had failed them wrongly in real runs, so that number is flattering. In the real runs of
this section it then failed two more answers for reasons that do not hold (`payment-plan` with
v2, and one take of `pack-by-mistake` with v1). A failure by the judge is a reason to read the answer. It is never the last word.

Nobody reads what the judge passes. And version 3 was made more lenient in three places from
three good answers only: no bad answer at those new boundaries has been labelled yet (a purchase
in a named month just before a version began; a condition that the question does not meet).

The judge is the same model as the assistant. A different or stronger model as judge was not tried.
