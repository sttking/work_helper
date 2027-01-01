#!/bin/bash
# quvi: 호스트에서 jar 직접 실행 (백그라운드 + nohup).
#
# Usage:
#   ./run-jar.sh                # quvi-data
#   ./run-jar.sh quvi           # 같다
#   ./run-jar.sh quvi --fg      # 포그라운드(exec java, log·pid 없음). 개발 기동(quvi-data/run.sh)이 이 길을 쓴다
#
# Layout (운영 서버 예시: /WAS_DATA/webroot/qvc/260522/):
#   ./run-jar.sh
#   ./.env
#   ./target/quvi-<ver>.jar
#   ./logs/<name>.log  (자동 생성)
#   ./logs/<name>.pid  (자동 생성)
#
# 환경: ENV_FILE=/path/to/other.env, TARGET_DIR=/path/to/jar-dir 로 override 가능.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ENV_FILE="${ENV_FILE:-$SCRIPT_DIR/.env}"
TARGET_DIR="${TARGET_DIR:-$SCRIPT_DIR/target}"
LOG_DIR="$SCRIPT_DIR/logs"

# ── 인자 파싱 ────────────────────────────────────────────
FG=false
for arg in "$@"; do
  case "$arg" in
    quvi) ;;   # 띄우는 것은 이것 하나다 — 옛 호출이 이름을 주므로 받는다
    --fg) FG=true ;;
    -h|--help) awk 'NR>1 && /^#/ {print; next} NR>1 {exit}' "$0"; exit 0 ;;
    *) echo "[ERROR] Unknown module: $arg (quvi|--fg)"; exit 1 ;;
  esac
done

# ── env 로드 ─────────────────────────────────────────────
if [ -f "$ENV_FILE" ]; then
  echo "[RUN] sourcing env: $ENV_FILE"
  set -a
  # shellcheck disable=SC1090
  source "$ENV_FILE"
  set +a
else
  echo "[WARN] $ENV_FILE not found — using process env only"
fi

$FG || mkdir -p "$LOG_DIR"

# ── 실행 함수 ────────────────────────────────────────────
run_service() {
  local name="$1" pattern="$2"
  local jar jars=()
  while IFS= read -r jar; do
    jars+=("$jar")
  done < <(find "$TARGET_DIR" -maxdepth 1 -name "$pattern" \
             -not -name '*-sources.jar' -not -name '*-javadoc.jar' | sort)
  if [ ${#jars[@]} -eq 0 ]; then
    echo "[ERROR] $name: no jar found in $TARGET_DIR (pattern: $pattern)"
    exit 1
  fi
  # 버전 순으로 골라 띄우지 않고 멈춘다 — 새 jar 옆에 남은 옛 jar 자체가 실수라, 고르면 옛 빌드가 조용히 뜰 수 있다.
  if [ ${#jars[@]} -gt 1 ]; then
    echo "[ERROR] $name: $TARGET_DIR 에 jar 가 ${#jars[@]} 개 — 띄울 하나만 남기고 치운 뒤 다시 실행:"
    printf '         %s\n' "${jars[@]##*/}"
    exit 1
  fi
  jar="${jars[0]}"

  local log="$LOG_DIR/$name.log"
  local pidfile="$LOG_DIR/$name.pid"

  if ! $FG && [ -f "$pidfile" ] && kill -0 "$(cat "$pidfile")" 2>/dev/null; then
    echo "[SKIP] $name: already running (pid $(cat "$pidfile"))"
    return
  fi

  # container entrypoint(quvi-data/entrypoint.sh)가 .env 에서 끌어내는 JVM 인자를 여기서도 같이 단다 — 안 달면 jar 배포만 조용히 다르게 돈다.
  local opts=()
  case "${EGRESS_INSECURE_TLS:-}" in
    [Tt][Rr][Uu][Ee]) opts+=(-Djdk.internal.httpclient.disableHostnameVerification=true) ;;  # 코드의 setProperty 는 늦을 수 있다
  esac
  if [ -n "${QUVI_JDBC_DRIVER_DIR:-}" ] && [ -d "$QUVI_JDBC_DRIVER_DIR" ]; then
    opts+=("-Dloader.path=$QUVI_JDBC_DRIVER_DIR")
  fi
  # heap 비율은 끌어내지 않는다 — QUVI_MAX_RAM_PERCENTAGE 는 컨테이너 한도 대비 값이라, 호스트에선 호스트 RAM 비율이 된다.
  # 배포가 더 얹을 인자(.env 의 JAVA_OPTS) — 위 어느 것도 담지 못한 조정(GC·진단 등)의 자리다.
  # shellcheck disable=SC2206
  local extra=(${JAVA_OPTS:-})

  local java_args=(
    --add-opens=java.base/java.nio=ALL-UNNAMED
    -Djava.net.preferIPv4Stack=true
    # GC 당 한 줄(pause 포함). 백그라운드에선 stdout 이 $log 로 리다이렉트되므로 별도 파일이 없다.
    -Xlog:gc:stdout:time,uptime
    ${opts[@]+"${opts[@]}"} ${extra[@]+"${extra[@]}"}
    -jar "$jar"
  )

  if $FG; then
    echo "[RUN] $name → $(basename "$jar")"
    exec java "${java_args[@]}"
  fi

  echo "[RUN] $name → $(basename "$jar")  (log: $log)"
  nohup java "${java_args[@]}" >>"$log" 2>&1 &
  echo $! > "$pidfile"
  echo "       pid=$(cat "$pidfile")"
}

run_service quvi 'quvi-*.jar'

echo ""
echo "확인: tail -f $LOG_DIR/quvi.log"
