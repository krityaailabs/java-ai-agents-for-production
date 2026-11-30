#!/usr/bin/env bash
# What the advisers' screen does to log an adviser in (the device authorization grant, RFC 8628).
#   nimbus-auth/login.sh start            asks for a code and prints where the adviser types it in
#   TOKEN=$(nimbus-auth/login.sh token)   waits until the adviser has, then prints the token and nothing else
#   nimbus-auth/login.sh claims "$TOKEN"  prints what the token says
# The screen's own secret is a laptop value, like every client secret in nimbus-auth's properties.
# The adviser's password never passes through this script: it is typed into the authorization server's page.
# The screen's secret and the device code go to curl on its standard input or from a file, never on its
# command line, where other programs on the machine could read them.
AT=${TOKEN_AT:-http://localhost:9000}
SCREEN=${SCREEN_CLIENT:-advisers-screen:advisers-local}
KEPT="$(dirname "$0")/.device"
screen() { printf 'user = "%s"\n' "$SCREEN" | curl -s -K - "$@"; }
field() { sed -nE 's/.*"'"$1"'":"?([^",}]*)"?.*/\1/p'; }
case "$1" in
  start)
    ANSWER=$(screen "$AT/oauth2/device_authorization" -d scope=credits:decide)
    DEVICE=$(echo "$ANSWER" | field device_code)
    [ -n "$DEVICE" ] || { echo "no code: $ANSWER" >&2; exit 1; }
    # The device code and the screen's secret together get the token: only this user may read the files
    # (on Linux and macOS; on Windows the folder's own permissions decide).
    ( umask 077; printf '%s' "$DEVICE" > "$KEPT"; echo "$ANSWER" | field interval > "$KEPT.interval" )
    echo "Log in at $(echo "$ANSWER" | field verification_uri) and type the code $(echo "$ANSWER" | field user_code)"
    echo "or open $(echo "$ANSWER" | field verification_uri_complete)"
    echo "The code is good for $(echo "$ANSWER" | field expires_in) seconds."
    ;;
  token)
    [ -s "$KEPT" ] || { echo "run 'login.sh start' first" >&2; exit 1; }
    WAIT=$(cat "$KEPT.interval" 2>/dev/null); WAIT=${WAIT:-5}
    UNTIL=$(( $(date +%s) + 300 ))
    while [ "$(date +%s)" -lt $UNTIL ]; do
      ANSWER=$(screen "$AT/oauth2/token" -d grant_type=urn:ietf:params:oauth:grant-type:device_code \
        --data-urlencode "device_code@$KEPT" --data-urlencode "resource=${TOKEN_FOR:-http://localhost:8080}")
      case "$ANSWER" in
        *'"access_token"'*) rm -f "$KEPT" "$KEPT.interval"; echo "$ANSWER" | field access_token; exit 0 ;;
        *authorization_pending*) echo "waiting for the adviser to type the code in" >&2; sleep $WAIT ;;
        *slow_down*) WAIT=$((WAIT + 5)); sleep $WAIT ;;
        *) rm -f "$KEPT" "$KEPT.interval"; echo "no token: $ANSWER" >&2; exit 1 ;;
      esac
    done
    rm -f "$KEPT" "$KEPT.interval"; echo "nobody typed the code in" >&2; exit 1
    ;;
  claims)
    # The middle part of a token is JSON in Base64 without padding: what the token says, readable by anyone who holds it.
    PART=$(echo "${2:?usage: login.sh claims <token>}" | cut -d. -f2 | tr '_-' '/+')
    while [ $(( ${#PART} % 4 )) -ne 0 ]; do PART="$PART="; done
    echo "$PART" | base64 -d; echo
    ;;
  *) echo "usage: login.sh start | login.sh token | login.sh claims <token>" >&2; exit 1 ;;
esac
