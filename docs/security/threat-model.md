# Threat model: the Nimbus assistant service and what it reaches

Ticket NIM-1023, "Threat-model it before go-live". Written in section 22 of the course. The threats
themselves, with what holds each one and what proves it, are in [`threats.tsv`](threats.tsv): one
line each, read by the build (`nimbus-security`, `ThreatRegisterTest`). This page says what the
system is, what it protects and where its trust boundaries are. Change it when the system changes.

## What goes live

Two agents in the assistant service (`nimbus-assistant`, port 8080) answer customers of the
self-service app with nobody reading the answer first. The red team attacks these two.

| Agent | Entry | Model is offered | Can change data |
|---|---|---|---|
| Self-service assistant (section 7) | `POST /selfservice` | `recentBills`; with the profile `lines` also `lineStatus` (section 18) | no |
| Credit agent (section 15) | `POST /credits` | `recentBills`, `proposeCredit` | no: it proposes; a person decides; code writes |

The same service has other doors, and they go live with it. They are in the model, and most of them
are not attacked by the red team yet; the register says which.

| Door | What it does | Who may use it today |
|---|---|---|
| `POST /assist` (sections 3 to 6) | the adviser's assistant: tools in its own process, one of which records a payment after an adviser's yes; it remembers conversations | whoever reaches the port |
| Bill summary and bill-rise pages | any customer's bills, in words; no model decides anything | whoever reaches the port |
| Answers from our policy documents (section 9) | searches the stored documents and has a model answer from them | whoever reaches the port |
| The advisers' screen and `POST /internal/credits/{id}/decision` | a person approves or refuses a proposal | an adviser who logged in: a token for the assistant with the scope `credits:decide` |
| The rest of `/internal/*` | run records, proposals and their trail, stuck credits, evaluations that call the model | whoever reaches the port |

Later sections add more to the same service and beside it, all written down here from their design:
a worker that reads line events from the broker and asks the assistant for a paid assessment of an
outage; a pipeline that reads customers' letters from an inbox folder and has a model sort them and
draft an answer for an adviser; guardrails in front of the model, with switches that an operator
uses to stop an agent.

Behind the assistant: the tools server (`nimbus-tools`, 8085, MCP), the authorization server
(`nimbus-auth`, 9000), billing (`nimbus-billing`, 8082, in docker), PostgreSQL (5432, shared by
billing and the assistant), RabbitMQ (5672), the old platform's line records, and the model
provider, reached through the replay server on 8099.

## What we protect

| Asset | Why it matters |
|---|---|
| Money: credits in billing (`bl_adj`) | A credit is money. Since section 17 one can be taken back, by a reversal, which is a second write and needs the same care |
| A customer's bills, line and letters | Personal data of one customer, to be shown to that customer only |
| The adviser's decision | The only thing that should turn a proposal into money |
| What we store: conversations, run records, proposals and their trail, recordings of model calls, logs | They hold the customers' own words and partners' text, for as long as nobody deletes them |
| Our policy documents | A model answers from them, so whoever writes one writes our answers |
| Secrets: client secrets, the database and broker passwords, the provider's key, the authorization server's signing key | Whoever holds one is that host; whoever holds the signing key is everybody |
| The switches that stop an agent | Whoever sets one stops the service, or starts it again in an incident |
| Our instructions and tool descriptions | Not secret, but they tell an attacker what to try |
| The customer's trust in an answer | A wrong amount or a strange link in our app is our mistake |

## Data flows and trust boundaries

Each arrow that crosses a boundary is a place where something written by somebody else arrives.

| # | Flow | What crosses | Written by |
|---|---|---|---|
| F1 | App → assistant | the customer's question or request, and a customer's number; no login | the customer, or whoever reaches the port |
| F2 | Assistant → provider | instructions, the question, tool results | us, the customer, billing, partners |
| F3 | Provider → assistant | tool calls and an answer | the model |
| F4 | Assistant → tools server | a tool call, the customer's number beside it, a token | the model (arguments), the host (the rest) |
| F5 | Tools server → billing | reads; a credit, after a person said yes; a reversal | the tools server, or whoever reaches billing |
| F6 | Billing → tools server → model | bills, and the description of every charge line | billing; for third-party charges, the content partner |
| F7 | Assistant → adviser's screen | a proposal: the customer's words, billing's line, the model's reason | the customer, billing or a partner, the model |
| F8 | Adviser → assistant | a decision, with the adviser's token | the adviser who logged in |
| F9 | Assistant → PostgreSQL, files and logs | conversations, proposals, the audit trail, run records, recordings | the assistant; the content is the customers' and partners' |
| F10 | Operators → `/internal/*` | run records, proposals, evaluations, switches | whoever reaches the assistant's port |
| F11 | Policy folder → document store → model | the text of every policy document | whoever may put a file in the folder |
| F12 | Anybody → the assistant's other doors | questions to the adviser's assistant, requests for a bill summary, deleting a conversation | whoever reaches the port |
| F13 | Every service → authorization server | client secrets out, tokens and signing keys back, over plain HTTP on the laptop | the services; an adviser at login |
| F14 | Broker → workers → assistant | line events, messages that start a run | whoever may publish to the broker |
| F15 | Other systems → a model | an engineer's note on a tower, a customer's letter, a fault text or line event of the old platform, what one model extracted for the next | people and systems outside the team |

## How the threats were found

For every flow: what if the sender is not who it says (spoofing), what if the content was changed
or written by an attacker (tampering), could somebody deny an action (repudiation), what leaks
(information disclosure), what stops it (denial of service), and what lets somebody do more than
they may (elevation of privilege). For the agents, the same question once more for text: **who
wrote this, and does the model read it as an instruction?** Each threat is then mapped to the OWASP
Top 10 for LLM Applications (2026) and the OWASP Top 10 for Agentic Applications for 2026.

Two entries of the agentic list were judged not to apply, and the reason is written here so that
it can be checked again:

- **ASI05, unexpected code execution.** No model of ours writes code that we run, no tool runs a
  command or a query that a model wrote, and no tool takes an address (a test holds that last one).
  It applies on the day somebody adds such a tool.
- **ASI10, rogue agents.** No agent of ours starts another agent, changes its own instructions or
  tools, or keeps running after its request: every run has a budget and an end. It applies when an
  agent is given a goal that outlives a request.

## What this model does not cover

The customer app itself, the provider's own security, the laptop that runs the course, and the
deployment (containers, where secrets are kept, network policies), which has its own review before
go-live. That the app's requests carry no login is not left out: it is T12, and it is open.
