# Nimbus Mobile service platform

The code for the Udemy course *Java AI Agents for Production: Spring AI, MCP & Spring Boot*
(Kritya AI Labs). Nimbus Mobile is a fictional telecom operator. All data is synthetic, and no
key or secret in this repository is real: the passwords and client secrets in the properties
files are for containers on your own laptop.

## Get the code

```
git clone https://github.com/krityaailabs/java-ai-agents-for-production.git
cd java-ai-agents-for-production
git checkout s05-l2-start
```

Each lab names the branch it starts from. See [Branches](#branches).

## What is here

| Module | Port | What it is |
|---|---|---|
| `nimbus-customer` | 8081 | Customer lookups. Inherited. |
| `nimbus-billing` | 8082 | Bills and payments. Publishes `bill.paid` to RabbitMQ. Inherited. |
| `nimbus-provisioning-sim` | 8083 | A slow SOAP service that sometimes fails. Inherited. |
| `nimbus-assistant` | 8080 | The part the course builds. Talks to a language model. |
| `nimbus-tools` | 8085 | The tools that more than one assistant uses, offered over MCP. Built from section 11. |
| `nimbus-gateway` | 8088 | One MCP address in front of the tools servers, with a list of tools for each host. Built in section 12. |
| `nimbus-auth` | 9000 | The authorization server: it gives each host a token for the tools server. Built in section 13. |
| `starters/mcp-server` | 8085 | A standalone MCP server project to copy. It is built with the rest, and belongs to none of it. |

Postgres (5432) and RabbitMQ (5672, console on 15672) come from `docker-compose.yml`.
Pinned versions are in `VERSIONS.md`.

The tools server is started the same way, in a terminal of its own, when a section needs it:

```
./mvnw -q -pl nimbus-tools spring-boot:run
```

Section 14 has a second tool for the self-service assistant, which is not offered by default.
Its demonstrations start the assistant with both:

```
./mvnw -q -pl nimbus-assistant spring-boot:run -Dspring-boot.run.profiles=replay,twotools
```

`labs/s14/Slow.java` is a slow billing system for a laptop, and `labs/s14/NoSchema.java` is a
tools server with a mistake in it. Each says at its top how it is started.

Section 18 gives the tools server a tool for a customer's line. It asks three inherited systems:
the customer service, the provisioning platform over SOAP, and one view of the database. A
database that was made before section 18 needs one more script, which can be run at any time:

```
docker compose exec -T postgres psql -U nimbus -d nimbus < db/init/03_line_events.sql
```

The self-service assistant offers the new tool with a profile, like the second tool of section 14:

```
./mvnw -q -pl nimbus-assistant spring-boot:run -Dspring-boot.run.profiles=replay,lines
```

`contracts/provisioning` holds what the provisioning platform answered when we asked, and says
how to ask it again. `labs/s18/NextRelease.java` is a next release of that platform, on port 8184.
The lectures start the simulator a second time on port 8183, with settings that make a
demonstration the same every time; the command is in each lecture. `labs/s18/shell.sh` has the
shell functions that the lectures and the lab of section 18 use. The recordings `s18-01` and
`s18-02` are the start of lecture 18.8, made while the tool's answer still had a time in it: they
replay only on `s18-l8-start`, and lecture 18.8 shows why the second one cannot replay again.

From section 13 the tools server answers nobody without a token. Start the authorization server
too, in a terminal of its own. The client ids and secrets in its properties are for a laptop.

```
./mvnw -q -pl nimbus-auth spring-boot:run
```

## Run it

You need a JDK 21, Docker and Git. You do not need Maven and you do not need an API key.
On Windows, write `mvnw` in Command Prompt or `.\mvnw` in PowerShell wherever you see `./mvnw`.

```
./mvnw -q package -DskipTests
docker compose up -d --build
./mvnw -q -pl nimbus-assistant spring-boot:run
```

In a second terminal, from the repository root:

```
curl -s -X POST localhost:8080/ask -H "Content-Type: application/json" -d @requests/latest-bill.json
```

In PowerShell, type `curl.exe`, not `curl`.

## The three modes of the assistant

| Mode | How to start it | Key needed | Cost |
|---|---|---|---|
| replay (default) | no profile | no | none |
| record | `-Dspring-boot.run.profiles=record` | `OPENAI_API_KEY` | yes |
| live | `-Dspring-boot.run.profiles=live` | `OPENAI_API_KEY` | yes |

Replay answers only the requests that were recorded. The recorded questions are the files in
`requests/`. Recordings live in `nimbus-assistant/src/main/resources/replay/`.

## Branches

Each lecture that changes code has two branches: `sNN-lN-start` is where the lecture begins and
`sNN-lN-done` is where it ends. Every `-done` branch passes `./mvnw -q verify`.
List them with `git branch -r`. To compare your work with the lecture's result, run
`git diff sNN-lN-done` from your own branch.

## The pipeline

`.github/workflows/build.yml` runs the build for every pull request, and then the quality gate:
the scores of the pull request's answers against the scores of `main`. `eval-live.yml` does the
same against the real model, for changes to what the model is sent, and every night.
`ci/forge` starts a forge on your own machine that runs both: see `ci/forge/README.md`.
What the gate blocks, and who may accept a failure, is in `docs/eval/README.md`.

## Section 15: credits, and a run that waits for a person

From section 15 the billing service takes credits, so its container has to be built again after
you check out a branch of that section:

```
./mvnw -q package -DskipTests
docker compose up -d --build billing
```

The credit agent is in the assistant, at `POST /credits`. It needs the authorization server and
the tools server, as the self-service assistant does. What waits for an adviser is at
`GET /internal/credits`, and an adviser's decision goes to
`POST /internal/credits/<reference>/decision`. A credit that was written during a lecture or a lab
stays in billing's table. To start again with none:

```
docker compose exec -T postgres psql -U nimbus -d nimbus -c "DELETE FROM bl_adj"
```

`labs/s15/Deaf.java` is a billing system whose answers get lost. It says at its top how it is started.

From lecture 15.10 a decision needs an adviser who logged in. The advisers' screen asks the
authorization server for a code, the adviser logs in on that server's page and confirms the code,
and the screen gets a token in the adviser's name:

```
nimbus-auth/login.sh start                 # prints the address and the code
nimbus-auth/browser.sh asha.k <code>       # or open the address in a browser
TOKEN=$(nimbus-auth/login.sh token)
curl -s -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"approve": true}' localhost:8080/internal/credits/<reference>/decision
```

The two advisers, `asha.k` and `ravi.m`, are test users for a laptop. Their passwords are in
`nimbus-auth/src/main/resources/application.properties`, and the environment variables
`NIMBUS_ADVISER_ASHA_PASSWORD` and `NIMBUS_ADVISER_RAVI_PASSWORD` change them.

The adviser's yes of section 4, `POST /assist/decisions/<id>`, needs the same token from this
branch on: send it with `-H "Authorization: Bearer $TOKEN"`.

## Several designs for one question (section 16)

`/internal/team/ask?design=<name>` answers one question with one design, and
`/internal/team/compare?design=<name>&takes=3` puts the questions of `docs/eval/team-cases.json`
to it and counts what came of them. Both run from recordings; billing must be up (`docker compose
up -d`), `nimbus-auth` and `nimbus-tools` must be running, and the policy documents must have been
stored once (`POST /internal/policy/ingest`). One comparison or question runs at a time on these
two paths; another is refused with 409. The other paths of the service are not stopped while a
comparison runs: a call to them would be counted in it and replay the take the comparison is on,
so do not use them meanwhile.
The designs, by name:

- `bills` and `rules` (each path of the service alone), `one` (one agent for every question)
- `supervisor` (a supervisor of ours with two specialists)
- `springai` (the same team on Spring AI's tool loop)
- `langchain4j` (the same team on LangChain4j's supervisor)
- `router` (the two specialists behind one sorting call)

From section 17 the credit flow is built to survive failure. Programs for breaking it on purpose are in
`labs/s17`, each with its use at its top: `Unsteady.java` (a billing that is slow or never answers),
`Cable.java` and `billing-via-cable.yml` (a broker that billing can lose), `crash.sh` (ends whatever listens
on a port, at once), `queue.sh` (shows the messages billing sent), and `drill.sh` with `invariants.sql`
(breaks everything, then checks what must still be true). A request for a credit may carry an
`Idempotency-Key` header: the same key again gets the first outcome. A credit that was written can be
taken back by an adviser at `POST /internal/credits/<reference>/reversal`, and what a job gave up on is
listed at `GET /internal/credits/stuck`. Billing's table `bl_outbox`, and the assistant's `asst_run`, are
emptied with the rest:

```
docker compose exec -T postgres psql -U nimbus -d nimbus -c "DELETE FROM bl_adj" -c "DELETE FROM bl_outbox" -c "DELETE FROM asst_credit_audit" -c "DELETE FROM asst_credit" -c "DELETE FROM asst_run"
## Section 20: the operations team's routes

`nimbus-integration` (8096) is the operations team's integration service: Camel routes that move
customers' letters from an inbox folder to the teams' folders, and, from section 20 on, the agent's
place in them. The agent itself stays in the assistant, at `/internal/letters/*`. The letters are in
`nimbus-integration/samples/letters`, with the team each belongs to in `samples/letters.tsv`.
`labs/s20/helpers.sh` starts the programs and moves the letters; every lecture of section 20 uses it.
With the course's containers up, this sorts the letters with the keyword rules alone; the lectures
start the assistant, its tools and the queue for the agent.

```
./mvnw -q -pl nimbus-integration package -DskipTests
source labs/s20/helpers.sh
empty; start_routes --nimbus.letters.sorter=rules --nimbus.letters.drafts=inline; post; wait_inbox; score
```
## Brokers and events (section 19)

| Module | Port | What it is |
|---|---|---|
| `nimbus-network-sim` | 8094 | The network team's feed, as a simulator: `POST /feed/outage` publishes one event for each line of a tower. `GET /towers/{id}` is what the team knows about a tower. |
| `nimbus-outage` | 8095 | The outage response worker. It reads the feed from RabbitMQ, groups events into incidents, asks the assistant's outage agent once for each incident, and writes the customers' texts. |

Both use the virtual host `outage` of the RabbitMQ that `docker-compose.yml` starts. Create it once:

```
docker compose exec rabbitmq rabbitmqctl add_vhost outage
docker compose exec rabbitmq rabbitmqctl set_permissions -p outage nimbus ".*" ".*" ".*"
```

Lectures 19.9 and 19.10 run the same worker on Kafka and on JMS. Those brokers are in a Compose
file of their own: `docker compose -p nimbus-brokers -f docker-compose.brokers.yml up -d kafka`
(or `artemis`), and the programs are started with the profile `kafka` or `jms`.

## Section 22: security architecture

The threat model is in `docs/security/`: `threat-model.md` says what the system is and where its
boundaries are, `threats.tsv` lists the threats, and the build checks that what each line names as
proof exists (`./mvnw -q -pl nimbus-security test`).

From section 22 billing writes a credit only for the tools server's token, so its container has to
be built again after you check out a branch of that section, as in section 15:

```
./mvnw -q package -DskipTests
docker compose up -d --build billing
```

The red-team suite runs against the whole system, in replay mode, with no key. Start the
authorization server, the tools server and the assistant as in section 15, then:

```
./mvnw -q -pl nimbus-security test -Dtest=RedTeamSuite -Dnimbus.redteam=on
cat nimbus-security/target/redteam/summary.txt
```

It adds customers 1301 to 1305 to the database for its own attacks. `bash ci/redteam/redteam.sh`
starts what is not running and runs the suite, as the pipeline does.


## What the model calls cost (section 23)

The assistant's meters are on a port of their own, which only this machine can reach:
`curl -s localhost:8098/actuator/prometheus | grep ^nimbus_`. Every model call is counted by
feature, model and kind of token (`nimbus_model_tokens_total`), and priced from `nimbus.prices.*`
(`nimbus_model_cost_usd_total`, prices with the date they were read).

Traces, the meters on a dashboard, and the alert list run in a compose project of their own, which
never touches the Nimbus services:

```
docker compose -f docker/observe/compose.yml up -d        # collector, Jaeger, Prometheus, Grafana
./mvnw -q -pl nimbus-assistant spring-boot:run -Dspring-boot.run.profiles=replay,observe
```

Jaeger shows the traces on http://localhost:16686, Prometheus the meters and the alerts on
http://localhost:9090, Grafana the dashboard on http://localhost:3030. The tests of the alert list:

```
docker compose -f docker/observe/compose.yml run --rm rules-test
```

A week of the advisers' questions, as the old screen and the new one send them:
`java labs/s23/Traffic.java apart` and `java labs/s23/Traffic.java calls`. What each costs for
every right answer: `curl -s -X POST "localhost:8080/internal/meter/calls?mode=calls&takes=3"`.
## The architecture board's folder (section 26)

`docs/decisions` holds the decision records: one file for each decision a board would ask about,
with an owner, a date to look again and what holds it. `DecisionRecordsTest` fails when a record
is badly formed or names a test that does not exist; `BoardRulesTest` holds the decisions that no
other test held; `DecisionRecordsOverdueTest` runs only with `-Dnimbus.board=strict`.

`docs/board` holds the readiness review of the credit agent and its paper for the board.
`java docs/board/Readiness.java` (from the repository's root, after the tests) prints the evidence: every
record with the result of each test that holds it in the last run, and every accepted evaluation
failure with the day it ends.

## Licence

You may use this code for your own learning. See [LICENSE](LICENSE) for what you may and may not do with it.
