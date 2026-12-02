#!/usr/bin/env bash
# Reads the counters of every assistant pod, adds them up for each track (stable, canary), and
# asks Canary whether the canary may stay. The pods are read through the Kubernetes API server,
# so nothing has to be forwarded and no port has to be open.
# usage: bash deploy/canary/judge.sh        (exit status: 0 promote, 1 roll back, 3 wait, 2 no verdict: the stable pods fail, or the judge did not run)
# Needs the classes of the assistant: ./mvnw -q -pl nimbus-assistant compile
cd "$(dirname "$0")/../.." || exit 2
DIR=$(mktemp -d)
for track in stable canary; do
  : > "$DIR/$track.prom"
  for pod in $(kubectl get pods -n nimbus -l app=nimbus-assistant,track=$track \
      --field-selector=status.phase=Running -o jsonpath='{.items[*].metadata.name}'); do
    kubectl get --raw "/api/v1/namespaces/nimbus/pods/$pod:8098/proxy/actuator/prometheus" >> "$DIR/$track.prom"
  done
done
OUT=$(java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.release.Canary "$DIR/stable.prom" "$DIR/canary.prom")
STATUS=$?
rm -rf "$DIR"
printf '%s\n' "$OUT"
# Java itself ends with 1 when the class is missing or the program broke. Only a printed verdict counts.
case "$OUT" in *verdict:*) exit $STATUS ;; *) echo "no verdict: the judge did not run" >&2; exit 2 ;; esac
