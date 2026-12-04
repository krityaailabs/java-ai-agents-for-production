# Shell helpers for section 19. Load them once in each terminal, from the repository folder:
#
#   source labs/s19/helpers.sh
#
# They work in bash: Git Bash on Windows, and the shells of Linux and macOS. Every lecture of the
# section uses them, and so does the lab. Each one is short; read it before you use it. Their names
# do not meet the helpers that section 17 had you type (sql, clean): both sets can live in one terminal.
# A program is stopped with section 17's labs/s17/crash.sh, the way a power cut would stop it.

# A query against the worker's tables, with the answer as plain lines.
osql() { docker compose exec -T postgres psql -U nimbus -d nimbus -At -c "$1"; }

# The worker's queues: how many messages are ready, how many handed out and not yet acknowledged, how many readers.
queues() { docker compose exec -T rabbitmq rabbitmqctl -q list_queues -p outage name type messages_ready messages_unacknowledged consumers; }

# Starts an outage at the network team's feed, for example: feed "outage?tower=T-4117&lines=5&run=b"
feed() { curl -s -X POST "localhost:8094/feed/$1"; echo; }

# Empties the worker's tables. The worker creates them again when it starts.
reset_outage() { osql "DROP SCHEMA IF EXISTS outage CASCADE" > /dev/null; }

# Ends the program on a port, if one runs there, and waits a second for the port to be free.
_free() { labs/s17/crash.sh "$1" > /dev/null 2>&1; sleep 1; }

_up() { for i in $(seq 1 240); do grep -q "Started $2" "$1" 2> /dev/null && return 0; sleep 0.5; done; echo "it did not start: see $1"; return 1; }

# Starts the feed in the background, with its log in sim.log. Stops the one that runs, if any.
start_feed() { _free 8094; java -jar nimbus-network-sim/target/nimbus-network-sim-0.1.0.jar "$@" > sim.log 2>&1 & _up sim.log NetworkApplication; }

# Starts the worker in the background, with its log in worker.log, and returns once it reads.
# Stops the worker that runs, if any.
start_worker() {
  _free 8095
  java -jar nimbus-outage/target/nimbus-outage-0.1.0.jar "$@" > worker.log 2>&1 &
  _up worker.log OutageApplication || return 1
  case "$*" in
    *kafka*) for i in $(seq 1 60); do [ "$(grep -c 'partitions assigned: \[network.line-events-[0-9]' worker.log)" -ge 3 ] && break; sleep 1; done ;;
    *jms*) sleep 3 ;;
    *) for i in $(seq 1 60); do docker compose exec -T rabbitmq rabbitmqctl -q list_consumers -p outage queue_name | grep -q '^outage\.' && break; sleep 0.5; done ;;
  esac
}

# Starts the assistant in replay mode, with its log in assistant.log. Extra arguments go to the assistant.
start_assistant() {
  _free 8080; _free 8099
  if [ $# -gt 0 ]; then ./mvnw -q -pl nimbus-assistant spring-boot:run -Dspring-boot.run.arguments="$*" > assistant.log 2>&1 &
  else ./mvnw -q -pl nimbus-assistant spring-boot:run > assistant.log 2>&1 &
  fi
  _up assistant.log AssistantApplication
}

# Waits until the worker has taken this many events, at most five minutes.
wait_seen() { for i in $(seq 1 300); do [ "$(osql 'SELECT count(*) FROM outage.seen_event' 2> /dev/null)" -ge "$1" ] 2> /dev/null && return 0; sleep 1; done; echo "still waiting"; }

# Waits until the newest incident of a tower has told its customers, at most three minutes.
wait_told() { for i in $(seq 1 180); do osql "SELECT state FROM outage.incident WHERE tower = '$1' ORDER BY id DESC LIMIT 1" 2> /dev/null | grep -q NOTIFIED && return 0; sleep 1; done; echo "still waiting"; }

# The Kafka and Artemis command-line tools inside their containers (lectures 19.9 and 19.10).
# MSYS_NO_PATHCONV keeps Git Bash on Windows from rewriting the paths inside the container.
kafka() { MSYS_NO_PATHCONV=1 docker compose -p nimbus-brokers -f docker-compose.brokers.yml exec -T kafka "/opt/kafka/bin/$1" --bootstrap-server localhost:9092 "${@:2}"; }
artemis() { MSYS_NO_PATHCONV=1 docker compose -p nimbus-brokers -f docker-compose.brokers.yml exec -T artemis /var/lib/artemis-instance/bin/artemis "$@" --user artemis --password artemis; }

# Waits until a Kafka consumer group has no member left, at most 90 seconds. The broker removes a
# member that died only when its session runs out; until then the group cannot be moved.
wait_group_empty() { for i in $(seq 1 90); do kafka kafka-consumer-groups.sh --describe --group "$1" 2>&1 | grep -q "has no active members" && return 0; sleep 1; done; echo "still waiting"; }

# Waits until a Kafka consumer group has read every record of its partitions, at most four minutes.
wait_lag_zero() { for i in $(seq 1 120); do kafka kafka-consumer-groups.sh --describe --group "$1" 2>/dev/null | awk 'NR > 1 && NF {lag += $6} END {exit !(NR > 1 && lag == 0)}' && return 0; sleep 2; done; echo "still waiting"; }
