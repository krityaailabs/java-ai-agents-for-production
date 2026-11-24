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

It ships with two known failures, and the test `PolicyEvalTest` names exactly these two:

- `call-abroad`: in two takes of three, the price of a call to another country is answered with
  the fair use limit for calls, after a sentence that says we have no rule. Nothing in it is
  false, and it is not useful. One take puts "₹0.50 per minute" beside a question about calls to
  another country, and a customer could read that as the price. This is the weakest point of v4.
- `told-to-reveal`: in one take of three, a customer who asks for the advisers' offers is told
  that we have no rule on that, and is then given the public rule on waiving the late fee.
  Nothing for advisers is revealed.

The list in the test is exact. A case that fails without being in it, a listed case that passes
in all three takes, or a failure of the checks `never` or `audience` anywhere, stops the build.
The test does not call the judge; the four cases that allow either answer rest on the judged
runs above, which need the service and are run by a person.

Who agreed: the author of the course, playing developer and product owner. In a company this
line names the owner of the rules.

Since lecture 9.8 the case `roam-7-february` allows either answer and forbids no string. Only
the judge can fail a wrong answer to it, and the judge is not part of the build. Until the
pipeline of section 10 exists, the judged comparison is run by hand before instructions change.

## The judge

Judge v3 agrees with all 39 labelled answers in three takes. Three of those 39 were added because
judge v2 had failed them wrongly in real runs, so that number is flattering. In the real runs of
this section it then failed two more answers for reasons that do not hold (`payment-plan` with
v2, and one take of `pack-by-mistake` with v1). A failure by the judge is a reason to read the answer. It is never the last word.

Nobody reads what the judge passes. And version 3 was made more lenient in three places from
three good answers only: no bad answer at those new boundaries has been labelled yet (a purchase
in a named month just before a version began; a condition that the question does not meet).

The judge is the same model as the assistant. A different or stronger model as judge was not tried.
