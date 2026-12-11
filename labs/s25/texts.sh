#!/usr/bin/env bash
# Incident 11: starts labs/s25/Texts.java, the stand-in for the service that texts customers about
# credits, with the RabbitMQ client and its logging API from your Maven repository.
#   bash labs/s25/texts.sh > labs/s25/run/texts.log &
cd "$(git rev-parse --show-toplevel)" || exit 1
M2=${M2_REPO:-$HOME/.m2/repository}
AMQP=$(ls "$M2"/com/rabbitmq/amqp-client/*/amqp-client-*.jar 2> /dev/null | grep -v sources | sort -V | tail -1)
SLF4J=$(ls "$M2"/org/slf4j/slf4j-api/*/slf4j-api-*.jar 2> /dev/null | grep -v sources | sort -V | tail -1)
[ -n "$AMQP" ] && [ -n "$SLF4J" ] || { echo "build the repository once (./mvnw -q package -DskipTests) so that Maven has the RabbitMQ client"; exit 1; }
if command -v cygpath > /dev/null 2>&1; then
  CP="$(cygpath -w "$AMQP");$(cygpath -w "$SLF4J")"
else
  CP="$AMQP:$SLF4J"
fi
exec java -cp "$CP" labs/s25/Texts.java
