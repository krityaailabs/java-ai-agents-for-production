# The shell functions that the lectures of section 24 type. From the repository's root, in bash:
#   source labs/s24/shell.sh

# ask PATH "QUESTION" [PORT]: one question; the whole response, then the status and the time.
ask() { curl -s -i -m 200 -w "\n%{http_code} in %{time_total} s\n" -H "Content-Type: application/json" -d "{\"question\": \"$2\"}" localhost:${3:-8080}$1; }

# up [SETTINGS]: stops the assistant that this shell started, starts the jar again with these
# settings, and waits until it answers, two minutes at most. Its log: nimbus-assistant/assistant.log
up() {
  down
  ( cd nimbus-assistant && exec java -jar target/nimbus-assistant-0.1.0.jar "$@" > assistant.log 2>&1 ) & APP=$!
  for i in $(seq 1 120); do curl -s -o /dev/null localhost:8080/ && return 0; sleep 1; done
  echo "the assistant did not start: see nimbus-assistant/assistant.log" >&2; return 1
}
down() { [ -n "$APP" ] && kill $APP 2>/dev/null && wait $APP 2>/dev/null; APP=; }

# silent: starts labs/s24/Silent.java on port 8093, a provider that never answers. silent_off stops it.
silent() { silent_off; java labs/s24/Silent.java 8093 > silent.log 2>&1 & SILENT=$!; sleep 3; }
silent_off() { [ -n "$SILENT" ] && kill $SILENT 2>/dev/null && wait $SILENT 2>/dev/null; SILENT=; }

# settled: waits until every pod is 1/1 Running and the old ones are gone, two minutes at most.
settled() {
  for i in $(seq 1 120); do [ -z "$(kubectl -n nimbus get pods --no-headers 2>/dev/null | grep -v ' 1/1 *Running')" ] && return 0; sleep 1; done
  echo "the pods did not settle" >&2; return 1
}

# rolled [DEPLOYMENT]: waits for a rollout to finish, and for the pods to settle.
rolled() { kubectl -n nimbus rollout status deployment/${1:-assistant} --timeout=120s && settled; }

# release: an image from the jar that was just built, into the cluster, and every pod replaced.
release() {
  docker build -q -f docker/assistant.Dockerfile -t nimbus-assistant:0.1.0 . &&
  kind load docker-image nimbus-assistant:0.1.0 --name nimbus-s24 &&
  kubectl -n nimbus rollout restart deployment/assistant && rolled
}

# load FILE: one question after another through the Service, each on a new connection, until it
# is killed. One line for each: the status and the seconds.
load() {
  while :; do
    curl -s -o /dev/null --connect-timeout 5 -m 30 -w '%{http_code} %{time_total}\n' -H 'Connection: close' -H 'Content-Type: application/json' \
      -d '{"question": "How much is the late payment fee?"}' localhost:8124/policy/ask >> "$1"
  done
}
