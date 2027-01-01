#!/bin/bash
#
# quvi 실행 — 호스트 JVM 에서 jar 직접 (docker 미접촉).
#
# ⚠️ 이 스크립트는 jar 만 띄운다 — TUI native 바이너리를 만들지도, 컨테이너에서 꺼내오지도
#    않는다. 운영자 진입이 전부 HTTP 계열이라 native-image 산출물 자체가 없다(ADR 0062).
#
# 선결: ./build.sh 로 jar 생성, 루트 .env 준비
# 사용: run.sh — 늘 포그라운드(exec java). `--fg` 는 옛 호출을 위해 받기만 한다
#
set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

for a in "$@"; do
  case "$a" in
    --fg)      ;;
    -h|--help) awk 'NR>1 && /^#/ {print; next} NR>1 {exit}' "$0"; exit 0 ;;
    *)         echo "[ERROR] 알 수 없는 인자: $a (--fg)"; exit 2 ;;
  esac
done

# 기동(.env 적재 · jar 고르기 · JVM 인자)은 jar 배포가 쓰는 run-jar.sh 한 곳에 둔다 — 사본을 두면
# .env 의 JAVA_OPTS·EGRESS_INSECURE_TLS·QUVI_JDBC_DRIVER_DIR 반영이 둘 사이에서 갈라져, 호스트 기동만 배포와 다르게 돈다.
# 스크래치 경로(QUVI_ATTACHMENT_STAGING_DIR 등)는 여기서도 거기서도 정하지 않는다 — 앱은 미설정이면 해당 기능을
# 비활성(fail-soft)하고, 켜려면 .env 에서 선언한다(컨테이너는 Dockerfile ENV 가 선언).
ENV_FILE="$ROOT_DIR/.env" TARGET_DIR="$SCRIPT_DIR/target" \
  exec bash "$ROOT_DIR/script/deploy/run-jar.sh" quvi --fg
