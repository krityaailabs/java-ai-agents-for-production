#!/usr/bin/env bash
# Section 27: the release run. From a checkout to one page of evidence, in replay mode: no key, no cost.
# Needs Java 21 on the PATH and docker (the red team starts PostgreSQL, the broker and billing if they
# are not running). It never stops a container.
# usage, from the root of the repository: bash ci/release/release.sh [day]
set -u
DAY=${1:-$(date +%F)}
OUT=target/release
./mvnw -B -ntp -q clean || exit 2
mkdir -p "$OUT"
step() {  # name, command...: the output goes to <name>.txt, the exit code to <name>.exit
  local name=$1; shift
  "$@" > "$OUT/$name.txt" 2>&1
  echo $? > "$OUT/$name.exit"
  echo "$name: exit $(cat "$OUT/$name.exit")"
}
# Every gate reads the same day: the one this release is for.
step verify ./mvnw -B -ntp -q verify -Dnimbus.security.today="$DAY"
step eval-gate java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.eval.gate.Gate \
    docs/eval/baseline.tsv nimbus-assistant/target/eval/scores.tsv docs/eval/accepted.tsv "$DAY"
step redteam bash ci/redteam/redteam.sh -Dnimbus.security.today="$DAY"
step readiness java docs/board/Readiness.java "$DAY"
java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.capstone.Evidence \
    "$OUT" "$DAY" "$(git rev-parse --short HEAD)" > "$OUT/evidence.md"
code=$?
cat "$OUT/evidence.md"
exit $code
