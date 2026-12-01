#!/usr/bin/env bash
# A queue that hears billing's messages about credits, read through the broker's management API.
# For section 17: it shows what billing really sent. Nothing in Nimbus reads this queue.
#   labs/s17/queue.sh make    the queue s17.credits, bound to billing's exchange for bill.credited and bill.credit-reversed; emptied
#   labs/s17/queue.sh read    takes every message off the queue and prints its routing key, id and body
#   labs/s17/queue.sh drop    deletes the queue
API=http://localhost:15672/api
LOGIN=${RABBIT_LOGIN:-nimbus:nimbus-local}
case "$1" in
  make)
    curl -s -u "$LOGIN" -X PUT "$API/queues/%2F/s17.credits" -H "Content-Type: application/json" -d '{"durable":false}' > /dev/null
    for KEY in bill.credited bill.credit-reversed; do
      curl -s -u "$LOGIN" -X POST "$API/bindings/%2F/e/nimbus.billing/q/s17.credits" -H "Content-Type: application/json" \
        -d '{"routing_key":"'"$KEY"'"}' > /dev/null
    done
    curl -s -u "$LOGIN" -X DELETE "$API/queues/%2F/s17.credits/contents" > /dev/null
    echo "queue s17.credits listens to bill.credited and bill.credit-reversed"
    ;;
  read)
    curl -s -u "$LOGIN" -X POST "$API/queues/%2F/s17.credits/get" -H "Content-Type: application/json" \
      -d '{"count":100,"ackmode":"ack_requeue_false","encoding":"auto"}' \
      | grep -o '"routing_key":"[^"]*"\|"message_id":"[^"]*"\|"payload":"[^"]*\(\\"[^"]*\)*"' \
      | sed -E 's/^"payload":"(.*)"$/\1/; s/\\"/"/g; s/^"routing_key":"(.*)"$/\1/; s/^"message_id":"(.*)"$/\1/' \
      | paste - - - | awk -F'\t' '{print $1, $3, $2}' | awk 'BEGIN {n = 0} {n++; print} END {print n " message(s)"}'
    ;;
  drop)
    curl -s -u "$LOGIN" -X DELETE "$API/queues/%2F/s17.credits" > /dev/null; echo "queue s17.credits deleted"
    ;;
  *) echo "usage: labs/s17/queue.sh make | read | drop" >&2; exit 2 ;;
esac
