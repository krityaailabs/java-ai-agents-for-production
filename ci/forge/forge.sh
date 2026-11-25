#!/usr/bin/env bash
# A git forge on this machine, driven from a terminal. Run it from the root of the repository.
#
#   ci/forge/forge.sh up                    start the forge and its runner, and push main to it
#   ci/forge/forge.sh pr <branch> <title>   push a branch and open a pull request for it
#   ci/forge/forge.sh checks <number>|main  wait for the checks of a pull request, or of main, and show them
#   ci/forge/forge.sh log <number>|main [<workflow>]   the log of the latest run (default workflow: build)
#   ci/forge/forge.sh start <workflow>      start a workflow by hand, on main
#   ci/forge/forge.sh comments <number>     what was written on a pull request
#   ci/forge/forge.sh merge <number>        try to merge a pull request
#   ci/forge/forge.sh approve <number>      approve a pull request, as the second user, "owner"
#   ci/forge/forge.sh protect [owner]       main: every check must pass. With "owner": the owner
#                                           must approve as well, and the gate's files are locked
#   ci/forge/forge.sh unprotect             main: anybody may merge anything again
#   ci/forge/forge.sh secret <NAME>         give the pipeline the value of the environment variable NAME
#   ci/forge/forge.sh main                  make the forge's main the same as your local main
#   ci/forge/forge.sh api <method> <path> [<json>]   anything else the forge's API can do
#   ci/forge/forge.sh down                  stop the forge and delete everything in it
#
# The forge is at http://localhost:3300. It has two users: "dev", who administers it and opens
# the pull requests, and "owner", who stands for the person that owns the rules. Their
# passwords and tokens are made up when the forge is created, and kept in ci/forge/.secrets,
# which git ignores.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
URL=http://localhost:3300
REPO=dev/nimbus

compose() { docker compose -f "$HERE/docker-compose.yml" "$@"; }
gitea() { compose exec -T -u git forge gitea "$@"; }
token() { sed -n "s/^${1:-dev}_token=//p" "$HERE/.secrets"; }

# api <method> <path> [<json>]: prints the answer, and the HTTP status on a last line of its own.
api() {
  curl -s -w '\n%{http_code}\n' -X "$1" -H "Authorization: token $(token "${AS:-dev}")" -H 'Content-Type: application/json' \
    "$URL/api/v1$2" ${3:+-d "$3"}
}
# field <name>: the first value of a JSON field in the text on standard input. Enough for a script.
field() { { grep -o "\"$1\":\(\"[^\"]*\"\|[0-9a-z]*\)" || true; } | head -1 | sed "s/^\"$1\"://; s/^\"//; s/\"$//"; }
push() { git -c "http.extraHeader=Authorization: token $(token)" push -q "$URL/$REPO.git" "$@" 2>&1 | grep -v '^remote:' || true; }
head_of() {
  if [ "$1" = main ]; then api GET "/repos/$REPO/branches/main" | grep -o '"commit":{.*' | field id
  else api GET "/repos/$REPO/pulls/$1" | grep -o '"head":{.*' | field sha; fi
}
user() {
  local password
  password="$(head -c 12 /dev/urandom | od -An -tx1 | tr -d ' \n')"
  gitea admin user create --username "$1" --password "$password" --email "$1@nimbus.test" $2 \
    --must-change-password=false > /dev/null
  printf '%s_password=%s\n%s_token=%s\n' "$1" "$password" "$1" \
    "$(gitea admin user generate-access-token --username "$1" --token-name forge-sh --scopes all | grep -o '[0-9a-f]\{40\}')" >> "$HERE/.secrets"
}
# The checks that must pass: one for every workflow that this checkout has.
contexts() {
  local list='"build / verify (pull_request)"'
  [ -f .github/workflows/eval-live.yml ] && list="$list,\"eval-live / ask (pull_request)\""
  echo "$list"
}

case "${1:-}" in
up)
  compose up -d forge
  until curl -s -o /dev/null "$URL/api/v1/version"; do sleep 2; done
  if [ ! -f "$HERE/.secrets" ]; then
    user dev --admin
    user owner ""
    api POST /user/repos '{"name":"nimbus","default_branch":"main"}' > /dev/null
    api PUT "/repos/$REPO/collaborators/owner" '{"permission":"write"}' > /dev/null
  fi
  RUNNER_TOKEN="$(gitea actions generate-runner-token | tail -1 | tr -d '\r')" compose up -d runner
  push main
  echo "forge: $URL/$REPO   (users dev and owner; passwords in ci/forge/.secrets)"
  ;;
pr)
  push -f "$2"
  number="$(api POST "/repos/$REPO/pulls" "{\"head\":\"$2\",\"base\":\"main\",\"title\":\"$3\"}" | field number)"
  # A branch that already has an open pull request keeps it; the push has updated it.
  [ -n "$number" ] || number="$(api GET "/repos/$REPO/pulls?state=open&limit=50" |
    sed "s/\"head\":{\"label\":\"$2\".*//" | { grep -o '"number":[0-9]*' || true; } | tail -1 | cut -d: -f2)"
  echo "pull request #$number"
  ;;
checks)
  sha="$(head_of "$2")"
  for _ in $(seq 1 360); do
    statuses="$(api GET "/repos/$REPO/commits/$sha/status" | { grep -o '"status":"[a-z]*"' || true; })"
    [ -z "$statuses" ] || echo "$statuses" | grep -q pending || break
    sleep 5
  done
  api GET "/repos/$REPO/commits/$sha/status" | grep -o '"status":"[a-z]*"[^}]*"context":"[^"]*"' |
    sed 's/"status":"\([a-z]*\)".*"context":"\([^"]*\)"/\2: \1/' | sort
  ;;
log)
  run="$(api GET "/repos/$REPO/actions/runs?limit=50" | grep -o "{\"id\":[0-9]*,\"url\"[^{]*\"path\":\"${3:-build}.yml@refs/$([ "$2" = main ] && echo heads/main || echo "pull/$2/head")\"" | field id)"
  job="$(api GET "/repos/$REPO/actions/runs/$run/jobs" | field id)"
  api GET "/repos/$REPO/actions/jobs/$job/logs" | sed '$d' | sed 's/^[0-9T:.-]*Z //'
  ;;
comments)
  api GET "/repos/$REPO/issues/$2/comments" | grep -o '"body":"\([^"\\]\|\\.\)*"' | sed 's/^"body":"//; s/"$//; s/\\"/"/g; s/```//g' |
    while IFS= read -r body; do printf '%b\n' "$body"; done
  ;;
start)
  api POST "/repos/$REPO/actions/workflows/$2.yml/dispatches" '{"ref":"main"}' | tail -1 | sed "s/^204$/started $2 on main/"
  ;;
merge)
  api POST "/repos/$REPO/pulls/$2/merge" '{"Do":"merge"}' | tr -d '\n' |
    sed 's/^200$/merged/; s/^\(.*\)\([0-9][0-9][0-9]\)$/HTTP \2: \1/'
  echo
  ;;
approve)
  AS=owner api POST "/repos/$REPO/pulls/$2/reviews" '{"event":"APPROVED","body":"Agreed."}' | grep -o '"state":"[A-Z_]*"' |
    sed 's/"state":"\(.*\)"/owner: \1/'
  ;;
protect)
  api DELETE "/repos/$REPO/branch_protections/main" > /dev/null
  rule="\"rule_name\":\"main\",\"enable_status_check\":true,\"status_check_contexts\":[$(contexts)],\"block_admin_merge_override\":true"
  if [ "${2:-}" = owner ]; then
    rule="$rule,\"required_approvals\":1,\"enable_approvals_whitelist\":true,\"approvals_whitelist_username\":[\"owner\"]"
    rule="$rule,\"protected_file_patterns\":\".github/**;ci/**;mvnw;mvnw.cmd;.mvn/**;nimbus-assistant/src/main/java/mobile/nimbus/assistant/eval/gate/**\""
  fi
  api POST "/repos/$REPO/branch_protections" "{$rule}" |
    grep -o '"status_check_contexts":\[[^]]*\]\|"block_admin_merge_override":[a-z]*\|"required_approvals":[0-9]*\|"approvals_whitelist_username":\[[^]]*\]\|"protected_file_patterns":"[^"]*"'
  ;;
unprotect)
  api DELETE "/repos/$REPO/branch_protections/main" | tail -1
  ;;
secret)
  [ -n "${!2:-}" ] || { echo "the environment variable $2 is not set"; exit 1; }
  # The value goes from the environment to the forge. It is not printed, and not written to a file.
  printf '{"data":"%s"}' "${!2}" | curl -s -o /dev/null -w "secret $2: HTTP %{http_code}\n" -X PUT \
    -H "Authorization: token $(token)" -H 'Content-Type: application/json' "$URL/api/v1/repos/$REPO/actions/secrets/$2" -d @-
  ;;
main)
  api DELETE "/repos/$REPO/branch_protections/main" > /dev/null
  push -f main
  echo "the forge's main is now $(git rev-parse --short main), and it is not protected"
  ;;
api)
  shift
  api "$@"
  ;;
down)
  compose down -v
  rm -f "$HERE/.secrets"
  ;;
*)
  sed -n '2,23p' "$0" | sed 's/^# \{0,1\}//'
  ;;
esac
