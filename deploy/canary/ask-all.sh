#!/usr/bin/env bash
# Sends every question of questions.txt to the assistant's Service once, in a shuffled order that
# is the same on every run, and prints one line for each answer: the instructions that wrote it
# (from the header X-Nimbus-Prompt), whether something was found, and the question.
# usage: bash deploy/canary/ask-all.sh [address]     (default: the NodePort of the kind cluster)
URL=${1:-http://localhost:8124}
cd "$(dirname "$0")" || exit 1
grep -v '^#' questions.txt | tr -d '\r' | grep . | awk 'BEGIN { srand(24) } { print rand() "\t" $0 }' | sort | cut -f2- |
while IFS= read -r q; do
  body=$(printf '%s' "$q" | sed 's/\\/\\\\/g; s/"/\\"/g')
  # A new connection for every question: the Service chooses a pod for each connection.
  reply=$(curl -s -m 120 -D - -H "Content-Type: application/json" -H "Connection: close" \
      -d "{\"question\": \"$body\"}" "$URL/policy/ask")
  status=$(printf '%s' "$reply" | head -1 | awk '{print $2}')
  prompt=$(printf '%s' "$reply" | grep -i '^X-Nimbus-Prompt:' | awk '{print $2}' | tr -d '\r')
  found=$(printf '%s' "$reply" | grep -o '"found" : [a-z]*' | awk '{print $3}')
  printf '%s\t%s\t%s\t%s\n' "${status:-none}" "${prompt:--}" "${found:--}" "$q"
done
