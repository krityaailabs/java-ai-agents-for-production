#!/usr/bin/env bash
# The incident stack: a database and a broker of their own, beside the ones of docker compose, so that
# a broken branch never writes into the database that your other labs use.
#
#   bash labs/s25/stack.sh up        PostgreSQL on 55432 and RabbitMQ on 55672, with the data of db/init
#   bash labs/s25/stack.sh billing   billing of this checkout on 8182, on that database and broker
#   bash labs/s25/stack.sh stop      billing of the incident stack is stopped
#   bash labs/s25/stack.sh reset     the data of db/init again (billing is stopped first)
#   bash labs/s25/stack.sh down      everything of the incident stack is removed
#
# Run it from the root of the repository. Logs go to labs/s25/run/.
cd "$(git rev-parse --show-toplevel)" || exit 1
RUN=labs/s25/run
mkdir -p $RUN
DB="--spring.datasource.url=jdbc:postgresql://localhost:55432/nimbus"
MQ="--spring.rabbitmq.port=55672"

stop_billing() {
  if [ -f $RUN/billing.pid ]; then
    kill "$(cat $RUN/billing.pid)" 2>/dev/null
    rm -f $RUN/billing.pid
    sleep 2
  fi
}

load_data() {
  docker exec s25-postgres psql -q -U nimbus -d nimbus -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;" > /dev/null
  for f in db/init/*.sql; do
    docker exec -i s25-postgres psql -q -U nimbus -d nimbus < "$f" > /dev/null || { echo "loading $f failed"; exit 1; }
  done
}

case "$1" in
  up)
    docker run -d --name s25-postgres -e POSTGRES_DB=nimbus -e POSTGRES_USER=nimbus -e POSTGRES_PASSWORD=nimbus-local \
      -p 55432:5432 pgvector/pgvector:0.8.1-pg17 > /dev/null || exit 1
    docker run -d --name s25-rabbitmq -e RABBITMQ_DEFAULT_USER=nimbus -e RABBITMQ_DEFAULT_PASS=nimbus-local \
      -p 55672:5672 rabbitmq:4.2-management > /dev/null || exit 1
    for i in $(seq 1 120); do docker exec s25-postgres pg_isready -q -U nimbus -d nimbus 2> /dev/null && break; sleep 1; done
    docker exec s25-postgres pg_isready -q -U nimbus -d nimbus || { echo "PostgreSQL of the incident stack did not start in 120 s"; docker logs --tail 5 s25-postgres; exit 1; }
    sleep 2
    load_data
    for i in $(seq 1 60); do docker exec s25-rabbitmq rabbitmq-diagnostics -q ping > /dev/null 2>&1 && break; sleep 2; done
    docker exec s25-rabbitmq rabbitmq-diagnostics -q ping > /dev/null 2>&1 || { echo "RabbitMQ of the incident stack did not start in 120 s"; docker logs --tail 5 s25-rabbitmq; exit 1; }
    echo "incident stack up: PostgreSQL on 55432, RabbitMQ on 55672"
    ;;
  billing)
    stop_billing
    ./mvnw -q -pl nimbus-billing package -DskipTests || exit 1
    java -jar nimbus-billing/target/nimbus-billing-0.1.0.jar --server.port=8182 $DB $MQ > $RUN/billing.log 2>&1 &
    echo $! > $RUN/billing.pid
    for i in $(seq 1 120); do curl -s -o /dev/null localhost:8182/bills/90311 && break; sleep 1; done
    curl -s -o /dev/null localhost:8182/bills/90311 || { echo "billing did not answer on 8182 in 120 s:"; tail -5 $RUN/billing.log; stop_billing; exit 1; }
    echo "billing of $(git rev-parse --abbrev-ref HEAD) on 8182, log in $RUN/billing.log"
    ;;
  stop)
    stop_billing
    ;;
  reset)
    stop_billing
    load_data
    echo "incident stack: data of db/init loaded again; start billing again"
    ;;
  down)
    stop_billing
    docker rm -f s25-postgres s25-rabbitmq > /dev/null 2>&1
    echo "incident stack removed"
    ;;
  *)
    echo "usage: bash labs/s25/stack.sh up | billing | stop | reset | down"; exit 2
    ;;
esac
