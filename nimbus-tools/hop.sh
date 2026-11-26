#!/usr/bin/env bash
# What the hop to the tools server costs. Asks the self-service assistant one question a number
# of times and reads the record of each run: how long the tool step took, and how many tokens
# the first model call was charged for the tool's description and parameters.
#   nimbus-tools/hop.sh 20
# Run it once with the assistant started normally and once with --nimbus.loop.tools=remote.
# In replay mode the model answers from a recording, so its own time is not what this measures.
N=${1:-20}
QUESTION='{"customerId": 1042, "question": "Is my newest bill paid?"}'
for i in $(seq 1 "$N"); do
  curl -s -H "Content-Type: application/json" -d "$QUESTION" localhost:8080/internal/selfservice
done | tr -d ' \r' | awk -F'[:,]' '
  /"atMillis"/     { at = $2 }
  /"kind":"model"/ { model = at; if (first == "") wantTokens = 1 }
  /"inputTokens"/  { if (wantTokens) { first = $2; wantTokens = 0 } }
  /"kind":"tool"/  { ms = at - model; sum += ms; n++; if (ms > max) max = ms; all = all " " ms }
  END {
    printf "tool steps: %d   mean %.1f ms   slowest %d ms\n", n, sum / n, max
    printf "each, in ms:%s\n", all
    printf "input tokens of the first model call: %d\n", first
  }'
