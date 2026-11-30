#!/usr/bin/env bash
# What an adviser's browser does with the code from login.sh, for a machine without a browser:
# it opens the authorization server's login page, logs in, shows what the page that asks says,
# and sends the adviser's answer.
#   nimbus-auth/browser.sh asha.k WDJB-MJHT      asks for the password, then whether the code is hers
# With a browser, open the address that login.sh printed instead: it is the same pages.
LOGIN=${1:?usage: browser.sh <login> <code>}
CODE=${2:?usage: browser.sh <login> <code>}
AT=${TOKEN_AT:-http://localhost:9000}
printf 'Password for %s: ' "$LOGIN" >&2; read -rs PASSWORD; echo >&2
JAR=$(mktemp); trap 'rm -f "$JAR"' EXIT
web() { curl -s -b "$JAR" -c "$JAR" "$@"; }
# The login page carries a token against forged requests; the form must send it back.
CSRF=$(web "$AT/login" | grep -o 'name="_csrf" type="hidden" value="[^"]*"' | sed 's/.*value="//; s/"$//')
# The password goes to curl on its standard input, not on its command line, where other programs could read it.
WENT=$(printf '%s' "$PASSWORD" | web -o /dev/null -w '%{redirect_url}' --data-urlencode "username=$LOGIN" \
  --data-urlencode "password@-" --data-urlencode "_csrf=$CSRF" "$AT/login")
case "$WENT" in *error*) echo "The login page says: bad credentials." >&2; exit 1 ;; esac
# The address with the code in it, as login.sh printed it: the server sends the browser on to its page that asks.
PAGE=$(web -L -H "Accept: text/html" "$AT/activate?user_code=$CODE")
echo "$PAGE" | grep -q "Consent required" || { echo "The server did not accept the code $CODE." >&2; exit 1; }
# What the page shows, without its HTML: which client asks, for whom, and the code it was given.
text() { sed -E 's/<[^>]*>//g; s/^ +//'; }
CLIENT=$(echo "$PAGE" | grep -o 'name="client_id" value="[^"]*"' | sed 's/.*value="//; s/"$//')
echo "The page: $(echo "$PAGE" | grep -o '<span class="font-weight-bold text-primary">[^<]*</span> wants to access your account <span[^>]*>[^<]*' | text)"
echo "The page: $(echo "$PAGE" | grep -o 'You have provided the code <span[^>]*>[^<]*</span>. Verify that this code matches what is shown on your device.' | text)"
printf 'Is %s the code on your own screen? [y/N] ' "$CODE" >&2; read -r ANSWER
# A terminal shows what was typed; an answer from a pipe is written out, so that the output reads the same.
[ -t 0 ] || echo "$ANSWER" >&2
STATE=$(echo "$PAGE" | grep -o 'name="state" value="[^"]*"' | sed 's/.*value="//; s/"$//')
if [ "$ANSWER" != y ]; then
  # Cancel: the form goes back with no scope ticked, and the screen gets no token.
  web -o /dev/null --data-urlencode "client_id=$CLIENT" --data-urlencode "state=$STATE" --data-urlencode "user_code=$CODE" \
    "$AT/oauth2/device_verification"
  echo "Cancelled: the screen that started this login gets no token."; exit 1
fi
# The adviser ticks the scope and presses the button.
WENT=$(web -o /dev/null -w '%{redirect_url}' --data-urlencode "client_id=$CLIENT" --data-urlencode "state=$STATE" \
  --data-urlencode "user_code=$CODE" -d scope=credits:decide "$AT/oauth2/device_verification")
case "$WENT" in *success*) web "$AT/" ;; *) echo "The server did not take the yes: $WENT" >&2; exit 1 ;; esac
