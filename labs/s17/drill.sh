#!/usr/bin/env bash
# A failure drill for the credit flow (section 17). It starts the programs itself, breaks things on
# purpose, gives the jobs time, and then checks what must be true (labs/s17/invariants.sql).
#   usage: bash labs/s17/drill.sh        from the top of the repository, on s17-l10-done, after
#                                        "./mvnw -q package -DskipTests" and "docker compose up -d"
# What it breaks: a request sent twice under one key; a second request for a charge that is open; the
# answer of billing to the first credit (labs/s15/Deaf.java); the cable between billing and the broker
# (labs/s17/Cable.java); and the assistant itself, killed in the middle of a run (labs/s17/crash.sh).
# It empties the credit tables first and last, and puts billing back on its direct line to the broker.
# Ports: 8080, 8085, 8092, 8099, 9000 and 5673 must be free. The passwords are the laptop values.
set -u
cd "$(dirname "$0")/../.." || exit 1
LOG=${DRILL_LOG:-$(mktemp -d)}
say() { echo "DRILL $*"; }
wait_port() { for i in $(seq 1 240); do curl -s -o /dev/null "localhost:$1/" && return 0; sleep 0.5; done; say "port $1 never came up"; exit 1; }
sql() { docker compose exec -T postgres psql -U nimbus -d nimbus "$@"; }
ask() { curl -s -m 60 -H "Content-Type: application/json" "$@"; }
clean() { sql -c "DELETE FROM bl_adj" -c "DELETE FROM bl_outbox" -c "DELETE FROM asst_credit_audit" -c "DELETE FROM asst_credit" -c "DELETE FROM asst_run" > /dev/null; }
stop_all() { for p in 8080 8085 8092 9000 5673; do bash labs/s17/crash.sh $p > /dev/null 2>&1; done; sleep 1; }
# Short times for the jobs, so that the drill ends in minutes and not in hours. The recordings answer as slowly as
# the model did, so that a run is still at work when the assistant is killed.
JOBS="--nimbus.credits.stuck.every=3s --nimbus.credits.stuck.after=15s --nimbus.credits.stuck.first-wait=3s
 --nimbus.credits.runs.lease=8s --nimbus.credits.runs.look-every=60s --nimbus.replay.recorded-speed=true"
assistant() { ( cd nimbus-assistant && java -jar target/nimbus-assistant-0.1.0.jar $JOBS > "$LOG/assistant-$1.log" 2>&1 & ); wait_port 8080; }
ROAM='{"customerId": 1042, "request": "I was charged for an international roaming pack on my last bill, but I did not travel. Please take it off."}'
HALF='{"customerId": 1042, "request": "I was charged for an international roaming pack on my last bill. I cancelled my trip after three of the seven days, so please take half of the roaming pack off."}'
LATE='{"customerId": 1105, "request": "The late payment fee on my last bill is wrong. I always pay on time. Remove it."}'
ref_of() { grep -o '[0-9a-f]\{8\}-[0-9a-f-]\{27\}' | head -1; }

stop_all
say "logs in $LOG"
# Billing reaches the broker through a cable, and the tools server reaches billing through a program that loses the
# answer to the first credit.
java labs/s17/Cable.java 5673 5672 > "$LOG/cable.log" 2>&1 &
docker compose -f docker-compose.yml -f labs/s17/billing-via-cable.yml up -d --no-deps billing > /dev/null 2>&1
for i in $(seq 1 90); do curl -s -o /dev/null -w "%{http_code}" localhost:8082/bills/90311/credits | grep -q 200 && break; sleep 1; done
clean
bash labs/s17/queue.sh make > /dev/null
java labs/s15/Deaf.java 1 > "$LOG/deaf.log" 2>&1 & wait_port 8092
java -jar nimbus-auth/target/nimbus-auth-0.1.0.jar > "$LOG/auth.log" 2>&1 & wait_port 9000
java -jar nimbus-tools/target/nimbus-tools-0.1.0.jar --nimbus.billing.base-url=http://localhost:8092 > "$LOG/tools.log" 2>&1 & wait_port 8085
assistant 1
nimbus-auth/login.sh start > "$LOG/login.txt" 2>&1
printf '%s\ny\n' "${NIMBUS_ADVISER_ASHA_PASSWORD:-asha-local}" | nimbus-auth/browser.sh asha.k "$(sed -nE 's/.*type the code ([A-Z]{4}-[A-Z]{4}).*/\1/p' "$LOG/login.txt")" > /dev/null 2>&1
TOKEN=$(nimbus-auth/login.sh token 2> /dev/null)
[ -n "$TOKEN" ] || { say "no adviser token"; exit 1; }
decide() { ask -H "Authorization: Bearer $TOKEN" -o /dev/null -w "%{http_code}" -d '{"approve": true}' "localhost:8080/internal/credits/$1/decision"; }

say "1. the same request twice under one key, and a second request for the same charge"
R1=$(ask -H "Idempotency-Key: drill-1" -d "$ROAM" localhost:8080/credits | ref_of)
R1B=$(ask -H "Idempotency-Key: drill-1" -d "$ROAM" localhost:8080/credits | ref_of)
R2=$(ask -d "$HALF" localhost:8080/credits | ref_of)
say "   $R1 and $R1B: the same reference: $([ "$R1" = "$R1B" ] && echo yes || echo NO); the request for half: $(curl -s "localhost:8080/credits/$R2?customerId=1042" | grep -o '"status" : "[A-Z]*"')"
say "2. the cable to the broker is cut, and the answer to the first credit is lost"
bash labs/s17/crash.sh 5673 > /dev/null
say "   the adviser's yes: HTTP $(decide "$R1")"
say "3. the assistant is killed in the middle of a run"
ask -H "Idempotency-Key: drill-2" -d "$LATE" localhost:8080/credits > /dev/null &
ASKED=$!
sleep 1.5
bash labs/s17/crash.sh 8080 > /dev/null
# Only the request that was cut off: the programs above run in the background too.
wait $ASKED 2> /dev/null
assistant 2
for i in $(seq 1 20); do
  STATUS=$(ask -H "Idempotency-Key: drill-2" -o "$LOG/drill-2.json" -w "%{http_code}" -d "$LATE" localhost:8080/credits)
  [ "$STATUS" = 200 ] && break; sleep 1
done
R3=$(ref_of < "$LOG/drill-2.json")
say "   the app asked again with its key: HTTP $STATUS, reference $R3"
# The job looks for unfinished runs only once a minute here, so the request that asks again is the one that finishes it.
say "   runs finished by the app's request: $(grep -c 'left half done, and this request goes on with it' "$LOG/assistant-2.log")"
say "4. the cable is back; the jobs have 30 seconds"
java labs/s17/Cable.java 5673 5672 >> "$LOG/cable.log" 2>&1 &
sleep 30
say "what must be true:"
FAILED=0
while read -r line; do
  n=${line##* }; rule=${line% *}
  if [ "$n" = 0 ]; then say "   PASS $rule"
  # A rule of the business, not of the mechanics: a person looks, and the drill does not fail for it.
  elif [ "${rule% (alert)}" != "$rule" ]; then say "   ALERT $rule: $n row(s), for a person"
  else say "   FAIL $rule: $n row(s)"; FAILED=1; fi
done < <(sql -At -F ' ' -f - < labs/s17/invariants.sql)
say "billing has $(curl -s localhost:8082/bills/90311/credits | grep -o '"adjId"' | wc -l | tr -d ' ') credit(s) on bill 90311 and $(curl -s localhost:8082/bills/90313/credits | grep -o '"adjId"' | wc -l | tr -d ' ') on bill 90313; the queue heard:"
bash labs/s17/queue.sh read | sed 's/^/DRILL    /'
stop_all
clean
bash labs/s17/queue.sh drop > /dev/null
docker compose up -d --no-deps billing > /dev/null 2>&1
[ $FAILED = 0 ] && say "every rule holds" || say "AT LEAST ONE RULE IS BROKEN"
exit $FAILED
