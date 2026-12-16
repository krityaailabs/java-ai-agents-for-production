#!/usr/bin/env bash
# Reads the counters of every assistant pod, adds them up for each track (stable, canary), and
# asks Canary whether the canary may stay. The pods are read through the Kubernetes API server,
# so nothing has to be forwarded and no port has to be open.
# The counters are totals since each pod started. To compare the same stretch of time, take a
# snapshot of the stable pods just before the canary is applied; the judge then subtracts it:
#   bash deploy/canary/judge.sh snapshot
# usage: bash deploy/canary/judge.sh        (exit status: 0 promote, 1 roll back, 3 wait, 2 no verdict: the stable pods fail, or the judge did not run)
# Needs the classes of the assistant: ./mvnw -q -pl nimbus-assistant compile
cd "$(dirname "$0")/../.." || exit 2
DIR=$(mktemp -d)
BEFORE=deploy/canary/stable-before.prom
TRACKS="stable canary"
[ "$1" = snapshot ] && TRACKS=stable
for track in $TRACKS; do
  : > "$DIR/$track.prom"
  for pod in $(kubectl get pods -n nimbus -l app=nimbus-assistant,track=$track \
      --field-selector=status.phase=Running -o jsonpath='{.items[*].metadata.name}'); do
    kubectl get --raw "/api/v1/namespaces/nimbus/pods/$pod:8098/proxy/actuator/prometheus" >> "$DIR/$track.prom"
  done
done
if [ "$1" = snapshot ]; then
  mv "$DIR/stable.prom" "$BEFORE" && rm -rf "$DIR"
  [ -s "$BEFORE" ] && echo "snapshot of the stable pods kept in $BEFORE" && exit 0
  echo "no snapshot: no stable pod answered" >&2; rm -f "$BEFORE"; exit 2
fi
[ -f "$BEFORE" ] || BEFORE=
OUT=$(java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.release.Canary "$DIR/stable.prom" "$DIR/canary.prom" ${BEFORE:+"$BEFORE"})
STATUS=$?
rm -rf "$DIR"
printf '%s\n' "$OUT"
# Java itself ends with 1 when the class is missing or the program broke. Only a printed verdict counts.
case "$OUT" in *verdict:*) exit $STATUS ;; *) echo "no verdict: the judge did not run" >&2; exit 2 ;; esac
