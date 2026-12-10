# Incident labs (section 25)

Twelve branches, each the Nimbus system on a bad day. Each one is broken in one way that really
happens, and each one still builds and passes the tests it has: the bug got past them. Your job is
the on-call engineer's: start from what somebody saw, find the cause, prove it with a test that
fails, make the smallest change that fixes it, and keep the test.

| Branch | The page you get |
|---|---|
| `incident-01` | [Fine after a restart](pages/01.md) |
| `incident-02` | [A number nobody billed](pages/02.md) |
| `incident-03` | [A credit bigger than its line](pages/03.md) |
| `incident-04` | [An offer for advisers only](pages/04.md) |
| `incident-05` | [Billing's address in a request to the provider](pages/05.md) |
| `incident-06` | [The tools server fills up](pages/06.md) |
| `incident-07` | [Same question, other answer](pages/07.md) |
| `incident-08` | [Answers nobody reads](pages/08.md) |
| `incident-09` | [The other customer's conversation](pages/09.md) |
| `incident-10` | [One adviser's credits never land](pages/10.md) |
| `incident-11` | [A message about a credit that is not there](pages/11.md) |
| `incident-12` | [Red one build in five](pages/12.md) |

## How to work one

1. `git checkout incident-NN` and read `labs/s25/pages/NN.md`. Read nothing else yet: not the
   diff, not the test of the fix. On a real night you start from the page too.
2. Reproduce what the page describes. The scripts below start what you need.
3. Narrow it down until you can say, in one sentence, which line does what wrong.
4. Write a test that fails for that reason, and only for it. Run it: it must fail.
5. Fix it with the smallest change you can defend. Run your test: it must pass.
6. Run ours: `bash labs/s25/check.sh NN`. It copies the regression test of `incident-NN-fixed` in,
   runs it, and puts your files back.
7. Write the incident down with the playbook's template (`handouts/s25_incident_playbook.md`).

The fixed branch of each incident is `incident-NN-fixed`. Compare yours with it afterwards:
`git diff incident-NN-fixed -- '*/src/main/*'`.

## Scripts

| Command | What it does |
|---|---|
| `bash labs/s25/run.sh build` | Packages the assistant, the tools server, the authorization server and billing of this checkout |
| `bash labs/s25/run.sh auth`, `tools`, `assistant` | Starts one of them (9000, 8085, 8080), each with its log in `labs/s25/run/`. Extra arguments go to the program |
| `bash labs/s25/run.sh stop` | Stops what listens on 8080, 8085, 8099 and 9000 |
| `bash labs/s25/stack.sh up` | The incident stack: PostgreSQL on 55432 and RabbitMQ on 55672, apart from docker compose |
| `bash labs/s25/stack.sh billing` | Billing of this checkout on 8182, on the incident stack |
| `T=$(bash labs/s25/token.sh)` | A token for billing in the tools server's name (five minutes). Billing writes no credit without one; send it as `-H "Authorization: Bearer $T"`. Starts the authorization server on 9000 if none answers |
| `bash labs/s25/stack.sh reset`, `down` | The data of `db/init` again; everything of the incident stack removed |
| `bash labs/s25/check.sh NN` | Our regression test of incident NN, on what you have checked out |
| `java -cp <amqp-client jar> labs/s25/Texts.java` | Incident 11: a stand-in for the service that texts customers about credits |

Everything runs in replay mode: no key, no cost. `docker compose up -d` must be running for the
shared billing service on 8082, which the tools server reads.

## Clean-up

```
bash labs/s25/run.sh stop
bash labs/s25/stack.sh down
git checkout -f main
```
