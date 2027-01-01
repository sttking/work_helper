#!/usr/bin/env bash
# 야간 코드 리뷰 진입점 — 서브에이전트가 없는 cron·systemd timer·CI 용. 대화에서는 NIGHTLY_RUN.md 대로 단계를 돌린다.
#   필요: git, gh(인증됨), claude(로그인/키), python3, mvn. 사람 없이 돌고, finding 마다 수정 PR 을 연다 (병합은 사람이).
set -euo pipefail
REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$REPO"
git fetch -q origin main
export CODE_REVIEW_OUTBOX="${NIGHTLY_ROOT:-$REPO/../nightly}/outbox"   # nightly.py 가 시작할 때 지난 밤 못 올린 코멘트를 올린다
ARGS=(--concurrency "${NIGHTLY_CONCURRENCY:-4}")
exec python3 .claude/skills/quvi-review/nightly.py run "${ARGS[@]}" "$@"
