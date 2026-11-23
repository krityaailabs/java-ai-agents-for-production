#!/usr/bin/env bash
# Asks the assistant a question and keeps the conversation going.
#   ./ask.sh 1042 "Why is the newest bill higher than the one before?"
#   ./ask.sh new        the next question starts a new conversation
# The id of the conversation is kept in the file .conversation, next to this script.
F="$(dirname "$0")/.conversation"
if [ "$1" = "new" ]; then rm -f "$F"; echo "The next question starts a new conversation."; exit 0; fi
if [ -z "$2" ]; then echo "usage: ./ask.sh <customer id> \"<question>\"   or   ./ask.sh new"; exit 1; fi
if [ -s "$F" ]; then
  BODY="{\"customerId\": $1, \"question\": \"$2\", \"conversation\": \"$(cat "$F")\"}"
else
  BODY="{\"customerId\": $1, \"question\": \"$2\"}"
fi
REPLY=$(curl -s -w "\nHTTP %{http_code}\n" -H "Content-Type: application/json" -d "$BODY" localhost:8080/assist)
echo "$REPLY"
ID=$(echo "$REPLY" | grep '"conversation"' | sed 's/.*: "\(.*\)".*/\1/')
if [ -n "$ID" ]; then echo "$ID" > "$F"; fi
