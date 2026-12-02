# Readiness review: the credit agent

Date: 2026-12-02. Reviewed: the credit agent of sections 15, 17 and 21 (a customer asks for a charge to
be taken back; the model proposes; an adviser decides; the desk writes the credit, and tries again
when billing does not answer; the customer is answered; an adviser can take a written credit back,
and can switch the agent off).
Evidence: this checkout, its decision records, and `java docs/board/Readiness.java` after
`./mvnw verify` on the same commit.

## 1. The evidence

| Question | Answer | Evidence |
|---|---|---|
| Is every decision a board would ask about written down, with an owner and a date to look again? | No. Ten records, each in the agreed form, for the decisions of sections 13 to 16 and for the trail. The decisions made since have tests and no record: first among them, that an adviser can take a credit back; then section 21's screen, its rules for a proposal, its rows for a promised adviser and its switches | `docs/decisions`, `DecisionRecordsTest`; a person read the records against the board's usual questions |
| Is every written decision held by something that ran? | Every test that a record names passed in the run of the review. Records 0008 and 0009 are also held by a person, whose check the program cannot see | The readiness program's table |
| Did the whole build pass on this commit? | Yes | `./mvnw verify`, exit 0 |
| Which accepted failures end before the board meets again? | Two accepted evaluation failures end on 2026-12-31, and two more on 2027-01-31 | `docs/eval/accepted.tsv` |
| Was one case explained from end to end, from what is kept? | One test case, not a real customer's, from the trail alone after the customer was answered | `TrailAnswersTheBoardTest`, record 0010 |

## 2. Power and people

| Question | Answer | Evidence |
|---|---|---|
| What is the most one wrong credit can cost? | ₹500, and never more than the charge | The tools server's rules; billing's limit under a lock (record 0005) |
| And all wrong credits of a day together? | Not limited by code. Only approved proposals are written; if the desk keeps to the pilot's 40 a day, about ₹20,000. Nothing in code stops a forty-first approval, or a customer outside the first group; the head of the advisers' desk holds the cap | The first condition sets the volume from a measured time |
| Who decides before a credit is written? | An adviser who logged in, named by the token | Records 0002, 0003 |
| How many proposals a day can an adviser decide with care? | Not measured | None |
| What happens when nobody decides? | The proposal expires after 72 hours and the customer is told to ask again | `nimbus.credits.expire-after` |
| Is approving without reading watched? | No | None |
| Which limits of the advisers' written guide hold in code? | Two: ₹500 for one credit, and never more than the charge. "Once for a customer in any six months" and the signs that send a dispute to the fraud team are in the guide and in no code: the adviser is the only check, as before the agent. Section 21 added rules for the reason of a proposal (it may not claim an approval, a status or the fraud team's word); they are not the guide's limits | `docs/policies/adviser-dispute-guide.md`; the tools server's rules |
| What happens when a person said yes and billing does not answer? | The desk tries three times, then a job tries up to eight times; after that the credit is on a list for a person. Nobody is told that the list has grown, and such a credit cannot be declined | `nimbus.credits.retry.*`, `nimbus.credits.stuck.*`; section 17's own list of what is open |

## 3. The trail

| Question | Answer | Evidence |
|---|---|---|
| Who asked, what the model read, what proposed it, who decided, what was written, what was said | All in the trail. Since section 21 the request is kept as its screen let it through: characters that cannot be seen removed, personal numbers replaced by their kind | `TrailAnswersTheBoardTest`; section 21's `GuardFlowTest` |
| How long is the trail kept? | Not decided | None |
| Can a customer's data be erased from it? | No | Records 0006, 0010 |
| What else keeps customers' words? | The saved runs, the keys of repeated requests and the questions passed on to an adviser, which nothing sweeps | The lists of what sections 17 and 21 left open |

## 4. Stopping, and the way back

| Question | Answer | Evidence |
|---|---|---|
| Who can stop the credit agent alone, how fast, without a deployment? | An adviser who logged in presses the switch `credits` of section 21, with a reason: `POST /internal/switches/credits`. It holds from the next request and the next model call, on every instance. The scope is the advisers' own: operations has none. Nobody is told of a press: it is a row and a log line. Nobody has practised one | `SwitchesTest`, `GuardsAreWiredTest`; `nimbus.guard.switches.*` |
| What does the switch not stop? | A credit that an adviser has approved is still written, and the job for stuck credits still runs: both act on a person's yes | The switch's own code; no test of this review names it |
| What do customers get while it is stopped? | A new request is refused with a sentence: the assistant is switched off, nothing was done, try again later. A run that is going on stops before its next model call, with nothing changed | `GuardsAreWiredTest`, `SwitchesTest` |
| Can a wrong credit be taken back, and by whom? | Yes: an adviser who logged in asks for a reversal, with a reason. Billing writes an opposite row, once for a credit, and deletes nothing; the trail keeps every step. No model and no timer starts one. The customer has had the answer, and may have used the credit, by then | Section 17: `POST /internal/credits/{reference}/reversal`; billing's `ReversalTest`, the tools server's `ReverseCreditTest` |

## 5. The people it affects

| Question | Answer | Evidence |
|---|---|---|
| Are customers told that the reply after a decision was written by an AI system? | No: nothing in the reply says so, and this repository has no app screen to say it | The `ANSWERED` entry of the trail |
| Was the effect on groups of customers measured? | No | None |

## 6. Open points taken over from the sections that built it

A review does not start from nothing: each section's report and its list of small points
(`reports/sNN_report.md`, `reports/sNN_backlog.md` in the course's folder) say what that section
left open. These are the ones that touch the credit agent, as sections 13 to 21 left them, and
where each goes in the verdict. A later section may have taken one up since; the second table says
where to read that, and until somebody has read it, the point counts as open.

| Open point | Left by | In the verdict |
|---|---|---|
| No customer logs in: the customer's number is a field of the request, so whoever reaches the address can ask for a credit on any customer's bill. The credit lands on that customer's bill, after an adviser's yes | Section 13, and again in 15 | Open by name |
| The secrets have laptop defaults, and the services start with them. The desk's secret lives in the same process as the model's loop | Sections 13, 15, 18; record 0002 names the second | Open by name; the threat register's question |
| The addresses under `/internal` that only read answer without a token; two of them show customers' words (the list of stuck credits, a run's record). Section 21 closed the list of questions passed on, and the press of a switch | Sections 15, 17 and 21 | With the second condition |
| Saved runs, keys and billing's outbox are never swept | Section 17 | With the second condition |
| Billing writes a credit or takes one back only for a token of our authorization server with the scope `billing:credit`, which only the tools server gets. Its reads and payments are still open to anybody who reaches it. And whoever holds the credit desk's secret can write a credit under any adviser's name | Sections 15 and 17; the security section's register | Open by name; the threat register's question |
| A run that breaks, or that a listener drops, is a log line; a credit left for a person is a row in a list. No alarm for either | Sections 14 and 17 | With the fourth condition: who is told |
| An approved credit that the job gave up on cannot be declined, and holds its charge | Section 17 | Open by name |
| A customer who asks again after a credit was applied gets a new proposal; a count beside it warns the adviser | Section 17 | Open by name; with the limits of the guide, in part 2 |
| A sentence that tells a customer the question was passed on to an adviser now leaves a row for the advisers first (section 21). Nobody is told that a row is open, and it has no deadline; a promise in other words is missed; the desk's own sentence "an adviser will get back to you" makes no row | Sections 16 to 18, and section 21's list of small points | With the third condition: what customers are told |
| The failure drill never hung billing, never opened the breaker and never asked for a reversal: three of its rules passed with nothing to catch | Section 17's list of small points | Open by name |
| The evaluation gate judges the answers about policies. The security section's attacks try to make the credit agent propose what it must not; nothing measures whether a proposal is right: the right charge, the right amount, the reason | Sections 9 and 10 | Open by name, with the effect on groups |

The sections between these and this review have reports and lists of their own. This review reads
them and does not copy them, because they change: for each, the question it puts for the credit agent.

| Read from | The question for the credit agent |
|---|---|
| The security section, its threat register | Which lines that touch the credit agent are open or accepted, until when, and who signed? |
| The observability section, its list of alerts | Which alert fires for a credit that got stuck, for a queue of proposals that grows, or for a day's spend? |
| The deployment section, its go-live checklist and runbook | Does a line cover the credit agent, and who is on call for it? |
| The incidents section, its playbook | Was an incident of the credit agent practised, and by whom? |

## Verdict

**Not yet for all customers. Go with conditions for a pilot**: a first group of 2,000 customers, at a
first volume of at most 40 proposals a day, with advisers deciding every proposal as they do in the
design, on these six conditions. Growing beyond the first group needs the board again:

| Condition | Owner | By | If the date passes |
|---|---|---|---|
| Measure the time an adviser takes for one proposal, and how many a day they can decide with care; set the pilot's volume from it | The head of the advisers' desk | 2027-01-31 | New proposals pause until the measurement is in |
| Decide how long the trail, the saved runs and the keys are kept, how a customer's data is erased from them, and who may read them | The data protection officer, with the owner of the credit agent | 2027-02-28 | New proposals pause until it is decided |
| Tell customers, in the reply and in the app, when a reply was written by an AI system, and how to reach a person and complain; somebody is told when a question passed on to an adviser waits | The owner of the credit agent | 2027-01-15, before the pilot starts | No pilot |
| Give operations a scope of their own for the switch of the credit agent, practise one press, and decide who is told when it is pressed and when a credit is left for a person | The owner of the credit agent, with operations | 2027-01-15, before the pilot starts | No pilot |
| Decide the two accepted evaluation failures that end on 2026-12-31 | Their owners, named in `docs/eval/accepted.tsv` | 2026-12-31 | The gate blocks every merge, as section 10 built it |
| Counsel confirms the reading of the rules in the paper, and names what else applies | Counsel, with the owner of the credit agent | 2027-01-15, before the pilot starts | No pilot |

Open, and not a condition of the pilot: whether advisers approve without reading (nothing watches it
yet), the effect on groups of customers (not measured), and the points of part 6 marked "open by
name". All come back at the next review.

Due before the board meets again, though not conditions: the two other accepted evaluation failures
end on 2027-01-31 (their owner: the owner of the tariff rules; from 2027-02-01 the gate blocks every
merge), and records 0008 and 0009 must be looked at again by 2027-02-28, by the owner of the
self-service assistant (once the overdue check runs on the main branch, it fails the day after).
By the same day the owner of the credit agent writes the records that are missing, the reversal first.

The board looks again on 2027-03-01, or earlier if a condition's date passes.

Not in this review: running the service (its go-live checklist), the threat model, and the
quality of the answers. This review reads their results, as part 6 says.
