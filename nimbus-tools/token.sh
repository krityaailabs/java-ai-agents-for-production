#!/usr/bin/env bash
# Asks the authorization server for a token, as a host does, and prints the token and nothing else.
#   nimbus-tools/token.sh selfservice-app bills:read
#   MCP_TOKEN=$(nimbus-tools/token.sh selfservice-app bills:read) java nimbus-tools/Wire.java tools/list
# The host's secret is its name with "-local" in place of what follows the first dash: these are
# secrets for a laptop, and they are in nimbus-auth/src/main/resources/application.properties.
# TOKEN_FOR is the server the token is meant for. Set it to an empty value to name no server.
CLIENT=${1:?usage: token.sh <client id> [<scope> ...]}
shift
FOR=${TOKEN_FOR-http://localhost:8085/mcp}
curl -s -u "$CLIENT:${CLIENT%%-*}-local" "${TOKEN_AT:-http://localhost:9000}/oauth2/token" \
  -d grant_type=client_credentials ${1:+--data-urlencode "scope=$*"} ${FOR:+--data-urlencode "resource=$FOR"} \
  | sed -E 's/.*"access_token":"([^"]*)".*/\1/'
echo
