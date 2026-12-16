# For the architecture board: the credit agent

Ticket NIM-1027, "Present this to the architecture board". Date of the paper: 2026-12-02. Presented
by the owner of the credit agent.

## What we ask the board to decide

Approve a pilot of the credit agent for a first group of 2,000 customers, at a first volume of at most
40 proposals a day, with the advisers' desk deciding every proposal, on the six conditions below. Growing beyond the
first group comes back to the board. We do not ask for approval to
serve all customers.

## What it does, in one paragraph

A customer asks in the app for a charge to be taken back. A model reads the customer's bills and
proposes a credit; it cannot write one. An adviser who has logged in approves or declines. Our code
writes an approved credit into billing, once, under the proposal's reference, and tries again under
that reference when billing does not answer. The model then writes the customer's answer, and our
code checks its amounts. An adviser can take a written credit back, with a reason. Every step is in
a chained audit trail.

## What it can cost at most

One wrong credit: ₹500, never more than the charge, and all credits on a charge together at most the
charge. All wrong credits of a day together: no limit in code. Only an approved proposal is written; if the
desk keeps to the pilot's 40 a day, about ₹20,000 if every one were wrong. Nothing in code stops a
forty-first approval, or a customer outside the first group: the head of the advisers' desk holds both
limits, and the first condition sets the volume from a measured time. A wrong credit can be taken back,
by an adviser who logged in and by nothing else: one reversal for a credit, an opposite row in billing.
The customer has had the answer by then.

## The decisions behind it

Ten records in `docs/decisions`, each with an owner, a date to look again and the tests that hold it.
The four that carry the risk: the model only proposes (0002); a logged-in person decides (0003);
one decision counts (0004); the trail says what proposed a credit and what it had read (0010).
The decisions made since those were written have tests and no record yet, the reversal first; the
readiness review gives them an owner and a date.

## The evidence, on commit of the review

The whole build passed. Every test that a record names passed. One credit was explained from end to
end from the trail alone. Readiness review: `docs/board/readiness-credit-agent.md`.

## What we have not shown

How many proposals an adviser can decide with care; how long the trail is kept and how a customer's
data is erased from it; that customers know an AI system wrote their reply; that anybody outside the advisers' desk can stop the agent, or is told when it is stopped; that counsel agrees with our reading of the rules. Each is a condition below. Two more stay open until the next review: whether advisers
approve without reading, and the effect on groups of customers.

The readiness review, part 6, lists what the sections that built the agent left open, and where each
point goes: into a condition, or open by name. The first of them: no customer logs in.

## Conditions of the pilot

| Condition | Owner | By |
|---|---|---|
| The pilot's volume set from a measured time for one decision | Head of the advisers' desk | 2027-01-31 |
| Retention and erasure of the trail, the saved runs and the keys decided, and who may read them | Data protection officer, owner of the credit agent | 2027-02-28 |
| Customers told when a reply was written by an AI system, and how to reach a person and complain; somebody is told when a question passed on to an adviser waits | Owner of the credit agent | 2027-01-15 |
| Operations has a scope of its own for the switch of the credit agent and has practised one press; who is told of a press, and of a credit left for a person, decided | Owner of the credit agent, with operations | 2027-01-15 |
| The two accepted evaluation failures that end on 2026-12-31 decided | Their owners | 2026-12-31 |
| The reading of the rules below confirmed, and anything else that applies named | Counsel, with the owner of the credit agent | 2027-01-15 |

The board looks again on 2027-03-01.

## Rules we read

The credit agent is run by a telecom operator in India and decides on small credits for its own
customers. Our reading, on 2026-12-02, which is not legal advice:

- The EU AI Act (Regulation (EU) 2024/1689) reaches providers who place a system on the Union's market or put
  it into service there, wherever they are (Article 2(1)(a)), deployers in the Union (2(1)(b)), and providers and
  deployers elsewhere whose system's output is used in the Union (2(1)(c)). We offer the service in India, not
  in the Union, and we assume that no output of it is used in the Union. A customer who asks for a credit
  while roaming in the Union is the case
  that would test that assumption.
- India's Digital Personal Data Protection Act, 2023 covers the processing of digital personal
  data in India (section 3). It comes into force in phases, and so do its Rules (G.S.R. 846(E),
  13 November 2025): most obligations, Rules 3, 5 to 16, 22 and 23, from 13 May 2027.

Not read for this paper: the telecom regulator's rules on billing complaints and their redress.

Counsel to confirm both readings, and to name what else applies, before the pilot.
