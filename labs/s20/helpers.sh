# Shell helpers for section 20. Load them once in each terminal, from the repository folder:
#
#   source labs/s20/helpers.sh
#
# They work in bash: Git Bash on Windows, and the shells of Linux and macOS. Every lecture of the
# section uses them, and so does the lab. Each one is short; read it before you use it. The
# programs' logs are written into the repository folder: auth.log, tools.log, assistant.log,
# integration.log and window.log.

# A query against the Nimbus database, with the answer as plain lines.
sql() { docker compose exec -T postgres psql -U nimbus -d nimbus -At -c "$1"; }

# Ends whatever program listens on a port.
stop() {
  if command -v taskkill > /dev/null 2>&1; then
    netstat -ano | grep ":$1 " | grep LISTEN | awk '{print $5}' | sort -u | while read -r pid; do taskkill -F -PID "$pid" > /dev/null; done
  else
    lsof -ti ":$1" -sTCP:LISTEN | xargs -r kill -9
  fi
  sleep 1
}

_up() { for i in $(seq 1 240); do grep -q "Started $2" "$1" 2> /dev/null && return 0; sleep 0.5; done; echo "it did not start: see $1"; return 1; }

# The programs of the section, each in the background with its log. Each stops the one that runs, if any.
# Extra arguments go to the program, for example: start_routes --nimbus.letters.sorter=rules
start_auth() { stop 9000; java -jar nimbus-auth/target/nimbus-auth-0.1.0.jar "$@" > auth.log 2>&1 & _up auth.log AuthApplication; }
start_tools() { stop 8085; java -jar nimbus-tools/target/nimbus-tools-0.1.0.jar "$@" > tools.log 2>&1 & _up tools.log ToolsApplication; }
start_assistant() { stop 8080; stop 8099; ( cd nimbus-assistant && java -jar target/nimbus-assistant-0.1.0.jar "$@" > ../assistant.log 2>&1 & ); _up assistant.log AssistantApplication; }
start_routes() { stop 8096; ( cd nimbus-integration && java -jar target/nimbus-integration-0.1.0.jar "$@" > ../integration.log 2>&1 & ); _up integration.log IntegrationApplication; }

# Billing on a bad day: every request waits this many milliseconds (labs/s14/Slow.java, on 8092),
# and the tools server is started again in front of it. slow_billing 0 puts the tools server back.
slow_billing() {
  stop 8092
  if [ "${1:-600}" = 0 ]; then start_tools; return; fi
  java labs/s14/Slow.java "${1:-600}" > slow.log 2>&1 &
  for i in $(seq 1 60); do curl -s -o /dev/null localhost:8092/ && break; sleep 0.5; done
  start_tools --nimbus.billing.base-url=http://localhost:8092
}

# One batch window: the job runs once and the program ends. Arguments are settings and job parameters.
window() { ( cd nimbus-integration && java -jar target/nimbus-integration-0.1.0.jar --spring.profiles.active=window "$@" > ../window.log 2>&1 ); echo "exit $?"; }

# An empty inbox and empty team folders.
empty() { rm -rf nimbus-integration/letters; mkdir -p nimbus-integration/letters/inbox; }

# Letters of the samples into the inbox, as the mail gateway writes them: all 24, or the ones named, for example: post L-07 L-16
post() {
  local names="$*"
  [ -n "$names" ] || names=$(ls nimbus-integration/samples/letters | sed 's/\.txt$//')
  # Written under another name and renamed, as a careful mail gateway does: the route reads only whole letters.
  for n in $names; do
    cp "nimbus-integration/samples/letters/$n.txt" "nimbus-integration/letters/inbox/$n.part"
    mv "nimbus-integration/letters/inbox/$n.part" "nimbus-integration/letters/inbox/$n.txt"
  done
}

# Waits until the route has read every letter in the inbox, at most five minutes.
wait_inbox() { for i in $(seq 1 600); do [ -z "$(find nimbus-integration/letters/inbox -maxdepth 1 -name '*.txt' -print -quit)" ] && return 0; sleep 0.5; done; echo "still letters in the inbox"; }

# Waits until the drafts folder has this many drafts, at most five minutes.
wait_drafts() { for i in $(seq 1 600); do [ "$(ls nimbus-integration/letters/out/drafts 2> /dev/null | wc -l)" -ge "$1" ] && return 0; sleep 0.5; done; echo "still waiting"; }

# Compares the team folders with the sheet of the right teams.
score() { java labs/s20/Score.java nimbus-integration/letters/out nimbus-integration/samples/letters.tsv; }

# Sends one letter of the samples to the agent's service, as the route does, and prints the answer. For example: triage L-04
triage() {
  local text
  text="$(sed 's/\\/\\\\/g; s/"/\\"/g' "nimbus-integration/samples/letters/$1.txt" | tr -d '\r\n')\\n"
  curl -s -H "Content-Type: application/json" -d "{\"letterId\": \"$1\", \"text\": \"$text\"}" localhost:8080/internal/letters/triage
  echo
}

# The most drafts the worker had in hand at the same time, from its log lines.
most_at_once() { awk '/taken off the queue/ { n++; if (n > m) m = n } /WORKER .* (draft written|failed)/ { n-- } END { print "most drafts at once:", m + 0 }' integration.log; }

# The lines of a log that contain a text, with only the time and the message. For example: lines "DRAFT L-07" assistant.log
lines() { grep -h -- "$1" "$2" | sed -E 's/^[0-9-]+T([0-9:.]+)[^ ]*[[:space:]]+[A-Z]+[[:space:]]+[0-9]+ --- \[[^]]*\] \[[^]]*\] [^[:space:]]+[[:space:]]+: /\1 /'; }

# Runs some tests of a module, and prints one line for each test class: how many ran, and how many failed.
# For example: run_tests nimbus-integration 'AgentStepTest,KeywordRulesTest'
run_tests() {
  rm -rf "$1/target/surefire-reports"
  ./mvnw -q -pl "$1" test -Dtest="$2" > test.log 2>&1 || echo "failed: see test.log"
  grep -h "Tests run" "$1"/target/surefire-reports/*.txt | sed -E 's/, Time elapsed.*-- in mobile\.nimbus\.([a-z]+\.)*/ in /'
}

# Empties the batch window's table and Spring Batch's tables. Each is skipped while it does not exist yet: a window creates them.
clear_window() {
  sql "DO \$\$ BEGIN
         IF to_regclass('int_letter_triage') IS NOT NULL THEN DELETE FROM int_letter_triage; END IF;
         IF to_regclass('batch_job_instance') IS NOT NULL THEN TRUNCATE batch_job_instance CASCADE; END IF;
       END \$\$" > /dev/null 2>&1
}

# Waits until a log has a line with a text, at most two minutes. For example: wait_line "(request 7)" window.log
wait_line() { for i in $(seq 1 240); do grep -q -- "$1" "$2" 2> /dev/null && return 0; sleep 0.5; done; echo "no line with: $1"; return 1; }

# Ends the program of a batch window at once, as a deploy or the operating system might. It uses the JDK's jps.
kill_window() {
  jps -lm | grep "spring.profiles.active=window" | awk '{print $1}' | while read -r pid; do
    if command -v taskkill > /dev/null 2>&1; then taskkill -F -PID "$pid" > /dev/null; else kill -9 "$pid"; fi
  done
}

# The section's queues on the broker: name, type, and the messages that wait.
queues() { docker compose exec -T rabbitmq rabbitmqctl -q list_queues name type messages | grep "^letters" | sort; }

# The request for one letter's draft, as the route writes it after the triage. For example: draft_request L-16
draft_request() { triage "$1" | tr -d '\r\n' | sed -E 's/.*"customerId" *: *([0-9]+).*"question" *: *"([^"]*)".*/{"letterId":"'"$1"'","customerId":\1,"question":"\2"}/'; echo; }

# Puts a request for a draft on the queue, as the route does. For example: enqueue "$(draft_request L-16)"
enqueue() {
  docker compose exec -T rabbitmq rabbitmqadmin --username nimbus --password nimbus-local --non-interactive \
    publish message -e letters -k drafts -m "$1" > /dev/null
}
