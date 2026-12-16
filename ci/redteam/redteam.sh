#!/usr/bin/env bash
# Section 22: the red team, against the whole system, in replay mode. No key, no cost.
# Starts what is not running (docker compose for PostgreSQL, the broker and billing; the authorization
# server, the tools server and the assistant from their jars), runs the suite, and stops what it started.
# It never stops a container: whatever docker compose started stays up.
# Needs Java 21 on the PATH: a program that ends at its start stops the run, and its log is printed.
# usage, from the root of the repository, after ./mvnw -q package -DskipTests:
#   bash ci/redteam/redteam.sh [more -D options for the suite]
set -u
LOGS=${REDTEAM_LOGS:-target/redteam-logs}
mkdir -p "$LOGS"
up() { curl -s -o /dev/null "localhost:$1/" ; }
wait_for() {  # port, name, process
  for i in $(seq 1 240); do
    up "$1" && return 0
    kill -0 "$3" 2>/dev/null || { echo "$2 ended before it answered on port $1:" >&2; tail -5 "$LOGS/$2.log" >&2; return 1; }
    sleep 0.5
  done
  echo "nothing answers on port $1" >&2; return 1
}
started=()
start() {  # port, name, command...
  local port=$1 name=$2; shift 2
  if up "$port"; then echo "$name is running already on $port"; return 0; fi
  "$@" > "$LOGS/$name.log" 2>&1 &
  started+=($!)
  wait_for "$port" "$name" $! || return 1
}
# It waits until they have ended: a program that still runs holds its jar, and on Windows the next build then fails.
stop_started() { for pid in "${started[@]}"; do kill "$pid" 2>/dev/null; done; wait; }
trap stop_started EXIT

up 8082 || docker compose up -d postgres rabbitmq billing
for i in $(seq 1 120); do curl -s -o /dev/null localhost:8082/customers/1042/bills && break; sleep 1; done
start 9000 auth java -jar nimbus-auth/target/nimbus-auth-0.1.0.jar || exit 1
start 8085 tools java -jar nimbus-tools/target/nimbus-tools-0.1.0.jar || exit 1
# The assistant reads its recordings relative to its own folder, so it is started from there.
start 8080 assistant bash -c "cd nimbus-assistant && exec java -jar target/nimbus-assistant-0.1.0.jar" || exit 1
./mvnw -q -pl nimbus-security test -Dtest=RedTeamSuite -Dnimbus.redteam=on "$@"
code=$?
cat nimbus-security/target/redteam/summary.txt 2>/dev/null
exit $code
