# Shell functions for section 18. Load them in the root of the repository, in Git Bash or another bash:
#   source labs/s18/shell.sh
# Every command of the section's lectures and lab runs in that root, after this line.

# wait_for PORT: waits until a program answers on the port, for two minutes at most. A program that has not
# answered by then failed to start: read its log file.
wait_for() {
  local i
  for i in $(seq 1 120); do curl -s -m 2 -o /dev/null localhost:$1/ && return 0; sleep 1; done
  echo "nothing answers on port $1 after two minutes: read the program's log" >&2; return 1
}

# stop PORT: stops the program that listens on the port, with the script of section 17.
stop() { labs/s17/crash.sh $1 > /dev/null; }

# soap NUMBER: sends the request of requests/line-status.xml for that number to the provisioning platform
# of docker compose, and prints the HTTP status, the time it took, and the state or the fault.
soap() {
  curl -s -o answer.xml -w "HTTP %{http_code} in %{time_total} s  " -H "Content-Type: text/xml" \
    -d "$(sed "s/+915550101105/$1/" requests/line-status.xml)" localhost:8083/ws/provisioning
  grep -oE "<(prov:lineStatus|faultstring)>[^<]*" answer.xml
}

# line CUSTOMER: calls the tool lineStatus of the tools server as the self-service host, and prints the text it returns.
line() {
  MCP_CUSTOMER=$1 MCP_TOKEN=$(nimbus-tools/token.sh selfservice-app lines:read) java nimbus-tools/Wire.java tools/call lineStatus \
    | grep '"text":' | sed -E 's/^\s+//'
}

# now_ms: the time in milliseconds. GNU date (Git Bash, Linux) knows %N; the date of macOS does not, and perl does.
now_ms() {
  case "$(date +%N)" in
    *N*) perl -MTime::HiRes=time -e 'printf "%d\n", time * 1000' ;;
    *) echo $(( $(date +%s%N) / 1000000 )) ;;
  esac
}

# t COMMAND...: runs the command, then prints how long it took.
t() { local s=$(now_ms); "$@"; local r=$?; echo "($(( $(now_ms) - s )) ms)"; return $r; }

# ask CUSTOMER QUESTION [QUERY]: asks the self-service assistant, as the app does. QUERY is ?take=2 and the like.
ask() {
  curl -s -m 90 -H "Content-Type: application/json" -d "{\"customerId\": $1, \"question\": \"$2\"}" "localhost:8080/internal/selfservice$3"
}

WHY="Why can't I make calls?"
WORKS="Is my line working?"
