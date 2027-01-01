#!/bin/bash
# The browser checks that run on every merge to main (.github/workflows/quring-web-e2e.yml), four at a time: eight are no faster on our
# runner, and more of them fail. Each brings its own server and needs only the built screen. A check that fails is not run again: find why.
#
#   CHROMIUM=<a full Chromium> OUT=/tmp/e2e quvi-web/e2e/on-main.sh
cd "$(dirname "$0")" || exit 1
CHECKS="canvas-opens canvas-slide card-view copy download find follow-answer page-files page-reader phone-panes reply size smooth-send voice-logo waiting-cards"

export OUT=${OUT:-/tmp/quring-web-e2e}
mkdir -p "$OUT"
one() {
  local began=$SECONDS result=PASSED
  OUT=$OUT/$1 timeout -k 10 400 node "$1.mjs" > "$OUT/$1.log" 2>&1 || result="FAILED (exit $?)"
  echo "$result $1, $((SECONDS - began)) s: $(tail -n 1 "$OUT/$1.log" | cut -c1-160)"
  [ "$result" = PASSED ] && return 0
  grep -E 'FAIL|Error' "$OUT/$1.log" | cut -c1-600 | head -n 20 | sed "s/^/    $1: /"
  return 1
}
export -f one
# xargs ends with an error when one of them did, after all have run.
echo "$CHECKS" | tr ' ' '\n' | xargs -P 4 -I{} bash -c 'one {}'
