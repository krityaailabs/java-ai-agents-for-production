#!/usr/bin/env bash
# Kills the program that listens on a port, at once, with no chance to clean up: what a power cut
# or "kill -9" does. For section 17. It never asks the program to stop.
#   usage: labs/s17/crash.sh 8080
PORT=${1:?which port}
if command -v taskkill > /dev/null 2>&1; then
  # Windows (Git Bash): taskkill /F ends the process without telling it, like kill -9.
  PIDS=$(netstat -ano | grep ":$PORT " | grep LISTEN | awk '{print $5}' | sort -u)
  for PID in $PIDS; do taskkill //F //PID "$PID" > /dev/null && echo "killed process $PID, which listened on $PORT"; done
else
  PIDS=$(lsof -ti "tcp:$PORT" -sTCP:LISTEN)
  for PID in $PIDS; do kill -9 "$PID" && echo "killed process $PID, which listened on $PORT"; done
fi
[ -n "$PIDS" ] || { echo "nothing listens on $PORT"; exit 1; }
