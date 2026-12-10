#!/usr/bin/env bash
# Builds and starts the Nimbus programs of this checkout for an incident, each with its log in labs/s25/run/.
#
#   bash labs/s25/run.sh build                  package assistant, tools server, authorization server, billing
#   bash labs/s25/run.sh auth      [--name=value ...]   authorization server on 9000
#   bash labs/s25/run.sh tools     [--name=value ...]   tools server on 8085
#   bash labs/s25/run.sh assistant [--name=value ...]   assistant on 8080, replaying the recorded model
#   bash labs/s25/run.sh stop                   stops whatever listens on 8080, 8085, 8099 and 9000
#
# A program that is started again is stopped first. Run it from the root of the repository.
cd "$(git rev-parse --show-toplevel)" || exit 1
RUN=$(pwd)/labs/s25/run
mkdir -p "$RUN"

stop_port() {
  if command -v taskkill > /dev/null 2>&1; then
    netstat -ano | grep ":$1 " | grep LISTEN | awk '{print $5}' | sort -u | while read -r pid; do taskkill //F //PID "$pid" > /dev/null 2>&1; done
  else
    lsof -ti tcp:"$1" -sTCP:LISTEN 2> /dev/null | xargs -r kill
  fi
}

wait_port() {
  for i in $(seq 1 240); do curl -s -o /dev/null "localhost:$1/" && return 0; sleep 0.5; done
  echo "nothing answers on $1: see the log in labs/s25/run" >&2
  return 1
}

what=$1
shift
case "$what" in
  build)
    for p in 8080 8085 8099 9000; do stop_port $p; done
    ./mvnw -q -pl nimbus-assistant,nimbus-tools,nimbus-auth,nimbus-billing package -DskipTests > "$RUN/build.log" 2>&1 \
      || { echo "the build failed: see labs/s25/run/build.log"; exit 1; }
    echo "built $(git rev-parse --abbrev-ref HEAD)"
    ;;
  auth)
    stop_port 9000
    java -jar nimbus-auth/target/nimbus-auth-0.1.0.jar "$@" > "$RUN/auth.log" 2>&1 &
    wait_port 9000
    ;;
  tools)
    stop_port 8085
    java -jar nimbus-tools/target/nimbus-tools-0.1.0.jar "$@" > "$RUN/tools.log" 2>&1 &
    wait_port 8085
    ;;
  assistant)
    stop_port 8080
    stop_port 8099
    sleep 1
    # The assistant reads its recordings and its policy documents relative to its own folder.
    # Since section 22 the assistant connects only to the places on its list. The incident stack's database (55432)
    # is not on it, so it is added here; everything else on the list stays as the checkout has it.
    ( cd nimbus-assistant && exec java ${S25_JVM:-} -jar target/nimbus-assistant-0.1.0.jar         '--nimbus.egress.allowed=${nimbus.egress.local},localhost:55432' "$@" > "$RUN/assistant.log" 2>&1 ) &
    wait_port 8080
    ;;
  stop)
    for p in 8080 8085 8099 9000; do stop_port $p; done
    ;;
  *)
    echo "usage: bash labs/s25/run.sh build | auth | tools | assistant | stop"; exit 2
    ;;
esac
