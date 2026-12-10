#!/usr/bin/env bash
# Prints an access token for billing, in the tools server's name.
#
# Since section 22 billing writes a credit only for a caller whose token holds the scope billing:credit,
# and the tools server's client is the only one that is given it. To reproduce a credit by hand on the
# incident stack you need such a token: this script asks the authorization server for one, exactly as
# the tools server does. It lives five minutes.
#
#   T=$(bash labs/s25/token.sh)
#   curl -H "Authorization: Bearer $T" ... localhost:8182/bills/90313/credits
#
# If nothing answers on 9000, the authorization server of this checkout is built and started first
# (its log is labs/s25/run/auth.log; bash labs/s25/run.sh stop stops it).
cd "$(git rev-parse --show-toplevel)" || exit 1
RUN=labs/s25/run
mkdir -p $RUN
if ! curl -s -o /dev/null localhost:9000/; then
  [ -f nimbus-auth/target/nimbus-auth-0.1.0.jar ] || ./mvnw -q -pl nimbus-auth package -DskipTests >&2 || exit 1
  java -jar nimbus-auth/target/nimbus-auth-0.1.0.jar > $RUN/auth.log 2>&1 &
  for i in $(seq 1 120); do curl -s -o /dev/null localhost:9000/ && break; sleep 1; done
  curl -s -o /dev/null localhost:9000/ || { echo "the authorization server did not answer on 9000 in 120 s: see $RUN/auth.log" >&2; exit 1; }
fi
P=nimbus-auth/src/main/resources/application.properties
SECRET=$(grep "client.tools.registration.client-secret=" $P | cut -d= -f2- | sed 's/^{noop}//')
TOKEN=$(curl -s -m 20 -u "tools-server:$SECRET" -d grant_type=client_credentials -d scope=billing:credit \
  --data-urlencode resource=http://localhost:8082 localhost:9000/oauth2/token | grep -o '"access_token" *: *"[^"]*"' | cut -d'"' -f4)
[ -n "$TOKEN" ] || { echo "no token: is the authorization server on 9000 the one of this checkout?" >&2; exit 1; }
printf '%s' "$TOKEN"
