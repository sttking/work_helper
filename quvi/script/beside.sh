#!/usr/bin/env bash
# Runs a check of a CI job beside the job's other steps, and reports it in a step of its own.
#
#   script/beside.sh start <name> <command> [args...]    starts it and returns at once
#   script/beside.sh wait <name>                         waits for it, prints what it printed, exits as it did
#
# A check that is waited for by nobody is not a check: every `start` in a workflow has its `wait`, in a step that names what
# failed. A name never started, and one that does not end within BESIDE_WAIT_SECONDS (1800), fail the wait.
# The log and the exit code live in $RUNNER_TEMP/beside, or in $BESIDE_DIR.
set -euo pipefail

[ $# -ge 2 ] || { echo "usage: $0 start <name> <command> [args...] | wait <name>" >&2; exit 2; }
DIR=${BESIDE_DIR:-${RUNNER_TEMP:-/tmp}/beside}
VERB=$1 NAME=$2
shift 2
LOG="$DIR/$NAME.log" CODE="$DIR/$NAME.exit"

case "$VERB" in
  start)
    [ $# -ge 1 ] || { echo "start $NAME: no command" >&2; exit 2; }
    mkdir -p "$DIR"
    rm -f "$CODE"
    : > "$LOG"
    # The code is written beside and moved, so a wait never reads half of it.
    # shellcheck disable=SC2016
    nohup bash -c 'code=$1; shift; rc=0; "$@" || rc=$?; echo "$rc" > "$code.new"; mv "$code.new" "$code"' \
      beside "$CODE" "$@" > "$LOG" 2>&1 < /dev/null &
    ;;
  wait)
    [ -f "$LOG" ] || { echo "::error::$NAME was never started"; exit 1; }
    for _ in $(seq 1 "${BESIDE_WAIT_SECONDS:-1800}"); do
      [ -f "$CODE" ] && break
      sleep 1
    done
    cat "$LOG"
    [ -f "$CODE" ] || { echo "::error::$NAME did not end within ${BESIDE_WAIT_SECONDS:-1800}s"; exit 1; }
    exit "$(cat "$CODE")"
    ;;
  *) echo "start or wait, not $VERB" >&2; exit 2 ;;
esac
