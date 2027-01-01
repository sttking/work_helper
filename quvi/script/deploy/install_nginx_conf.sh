#!/bin/bash
# =============================================================
# install_nginx_conf.sh — nginx conf 를 돌고 있는 컨테이너에 반영 (대상 서버에서 실행)
#
# **컨테이너를 재생성하지 않는다** — 파일만 갈아끼우고 `nginx -s reload` 로 끝낸다.
# (재생성하면 그 서버의 compose 를 타는데, 서버마다 compose 가 다르고 conf 마운트가 없을 수도 있어
#  조용히 기본 conf 로 떠서 프록시가 죽는다. 그래서 compose 를 건드리지 않는다.)
#
# Usage (대상 서버에서):
#   ./install_nginx_conf.sh <conf-file>              # diff 확인 후 y/N → 적용 + reload
#   ./install_nginx_conf.sh <conf-file> --dry-run    # diff 만 보고 종료
#   ./install_nginx_conf.sh <conf-file> -y           # 확인 프롬프트 생략
#   ./install_nginx_conf.sh <conf-file> --container web-quvi-nginx-2
#
# 반영 위치는 **`docker inspect` 로 알아낸다** — 서버마다 compose 위치가 달라 가정하지 않는다.
# /etc/nginx/conf.d/default.conf 로 마운트된 호스트 파일을 찾아 그 자리에 쓰고, 마운트가 없으면
# docker cp 로 넣되 **재생성 시 사라진다고 경고**한다.
#
# 안전장치: 백업 → 교체 → 컨테이너 안 `nginx -t` → 실패 시 백업 복원 후 중단.
#
# tag Release asset 에 들어 있지 않다 — 사이트 conf 와 함께 손으로 대상 서버에 복사해 실행한다.
# =============================================================
set -euo pipefail

DEST_IN_CONTAINER="/etc/nginx/conf.d/default.conf"

usage() { echo "Usage: $0 <conf-file> [--dry-run] [-y] [--container NAME]"; }

[ $# -eq 0 ] && { usage; exit 1; }

CONF="$1"; shift
DRY=false
YES=false
CONTAINER="${NGINX_CONTAINER:-web-quvi-nginx}"
while [ $# -gt 0 ]; do
  case "$1" in
    --dry-run)   DRY=true ;;
    -y|--yes)    YES=true ;;
    --container) shift; CONTAINER="${1:?--container 뒤에 이름이 필요합니다}" ;;
    *) echo "[ERROR] 알 수 없는 인자: $1"; usage; exit 1 ;;
  esac
  shift
done

[ -s "$CONF" ] || { echo "[ERROR] conf 가 없거나 비어 있습니다: $CONF"; exit 1; }

DOCKER="docker"
if ! docker info >/dev/null 2>&1; then
  DOCKER="sudo docker"
  $DOCKER info >/dev/null 2>&1 || { echo "[ERROR] docker 접근 불가 (sudo 포함)"; exit 1; }
fi

$DOCKER inspect "$CONTAINER" >/dev/null 2>&1 || {
  echo "[ERROR] 컨테이너를 찾을 수 없습니다: $CONTAINER"
  echo "        --container 로 이름을 지정하세요. 현재 실행 중:"
  $DOCKER ps --format '  {{.Names}}\t{{.Image}}'
  exit 1
}

# ── conf sanity — 사람 눈으로 한 번 확인 ──
# 과거에 다른 사이트 conf 를 복사해 놓고 server_name 을 안 바꾼 사고가 있었다. 443 server 블록이
# 하나뿐이면 default server 로 동작해 **아무 도메인이나 받아주기 때문에 증상이 안 보인다** —
# 대신 80 블록의 redirect 가 엉뚱한 도메인으로 튄다.
echo "== 적용할 conf: $CONF"
grep -nE 'server_name|return[[:space:]]+30[12]' "$CONF" || echo "  (server_name/redirect 없음 — 확인 필요)"
echo ""

# ── 반영 위치 탐색 ──
DEST="$($DOCKER inspect "$CONTAINER" --format \
  "{{range .Mounts}}{{if eq .Destination \"$DEST_IN_CONTAINER\"}}{{.Source}}{{end}}{{end}}")"

if [ -n "$DEST" ]; then
  MODE="mount"
  echo "== 모드: bind mount → $DEST"
  CURRENT="$DEST"
else
  MODE="cp"
  echo "== 모드: docker cp (이 컨테이너는 conf 를 마운트하지 않는다)"
  echo "   ⚠️ 지금 넣는 파일은 **컨테이너를 재생성하면 사라진다.** 영구화하려면 이 서버의 compose"
  echo "      nginx 서비스 volumes 에 아래를 추가할 것:"
  echo "        - $(cd "$(dirname "$CONF")" && pwd)/$(basename "$CONF"):$DEST_IN_CONTAINER:ro"
  CURRENT="$(mktemp)"
  trap 'rm -f "$CURRENT"' EXIT
  $DOCKER cp "$CONTAINER:$DEST_IN_CONTAINER" "$CURRENT" 2>/dev/null || : > "$CURRENT"
fi

echo ""
echo "-- diff (현재 → 신규) --"
if diff -u "$CURRENT" "$CONF"; then
  echo "   변경 없음. 적용할 것이 없습니다."
  exit 0
fi
echo ""

$DRY && { echo "== --dry-run: 여기서 종료합니다."; exit 0; }

if ! $YES; then
  if [ -t 0 ]; then
    read -rp "위 변경을 적용할까요? [y/N]: " _a
    case "${_a:-N}" in y|Y|yes|YES) ;; *) echo "취소했습니다."; exit 1 ;; esac
  else
    echo "[ERROR] 비대화형 실행입니다. 확인을 생략하려면 -y 를 주세요."
    exit 1
  fi
fi

TS="$(date +%Y%m%d-%H%M%S)"

# ── 백업 → 교체 ──
if [ "$MODE" = "mount" ]; then
  BACKUP="${DEST}.bak.${TS}"
  cp -a "$DEST" "$BACKUP"
  cat "$CONF" > "$DEST"        # inode 유지 (마운트가 끊기지 않도록 mv 대신 덮어쓰기)
else
  BACKUP="$CURRENT"
  $DOCKER cp "$CONF" "$CONTAINER:$DEST_IN_CONTAINER"
fi
echo "== 교체 완료 (백업: $BACKUP)"

# ── 검증 → 실패 시 롤백 ──
if ! $DOCKER exec "$CONTAINER" nginx -t; then
  echo ""
  echo "[ERROR] nginx -t 실패 — 백업으로 되돌립니다."
  if [ "$MODE" = "mount" ]; then
    cat "$BACKUP" > "$DEST"
  else
    $DOCKER cp "$BACKUP" "$CONTAINER:$DEST_IN_CONTAINER"
  fi
  $DOCKER exec "$CONTAINER" nginx -t >/dev/null 2>&1 && echo "   롤백 후 문법 검증 통과 (기존 상태 유지)."
  exit 1
fi

# ── reload (무중단, 컨테이너 재생성 없음) ──
$DOCKER exec "$CONTAINER" nginx -s reload
echo "== reload 완료."
[ "$MODE" = "mount" ] && echo "   백업은 필요 없어지면 지우세요: $BACKUP"
exit 0
