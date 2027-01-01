#!/bin/bash
# =============================================================
# war.sh — 태그에서 quvi WAR 빌드 (Release asset)
#
# 빌드만 하고 어디로도 보내지 않는다. WAR 는 release.yml 이 태그에서 만든 Release asset 으로만
# 사이트에 가고, 사이트로 옮기는 일은 이 repo 밖의 몫이다.
#
# Usage:
#   ./war.sh <variant>                       # quvi
#   ./war.sh <variant> quvi
#
# 빌드 설정: script/deploy/.env.<variant> (항목은 모두 선택)
#   WAR_KEEP_QUERY_GUARD=true   # Query Guard 전용 OSS 의존성을 WAR 에 남긴다 (false·빈 값이면 뺀다)
#
# WAR 가 commit 과 다른 것은 pom 의 packaging 뿐이다 — entry class 와 yml 설정은 고치지 않는다.
# JNDI 커넥션 풀은 빌드가 아니라 사이트의 설정으로 고른다: WAS 쪽에 spring.datasource.jndi-name
# (예: java:comp/env/jdbc/QUVI_DS — env SPRING_DATASOURCE_JNDI_NAME · -D · context 파라미터)과
# HIBERNATE_DIALECT, HIKARI_SCHEMA 를 둔다.
#
# 결과:
#   dist/war/ 에 WAR 파일
# =============================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
OUTPUT_DIR="$SCRIPT_DIR/dist/war"

log() { echo "[$(date +%H:%M:%S)] $*"; }

# ── 빌드 설정 인자 파싱 ─────────────────────────────────────
if [ $# -eq 0 ]; then
  echo "Usage: $0 <variant> [quvi]"
  echo ""
  echo "사용 가능한 빌드 설정:"
  for f in "$SCRIPT_DIR"/.env.*; do
    [ -f "$f" ] || continue
    name="${f##*.env.}"
    [ "$name" = "example" ] && continue
    echo "  - $name"
  done
  exit 1
fi

TARGET="$1"
shift

ENV_FILE="$SCRIPT_DIR/.env.${TARGET}"
if [ ! -f "$ENV_FILE" ]; then
  echo "[ERROR] 환경변수 파일을 찾을 수 없습니다: $ENV_FILE"
  exit 1
fi
# shellcheck source=/dev/null
source "$ENV_FILE"
# 옛 빌드 설정은 JNDI 이름을 yml 설정에 구워 넣게 했다. 이제 그 이름은 사이트 설정 몫이라, 남아 있으면
# JNDI 가 아닌 WAR 가 조용히 나가지 않게 멈춘다.
if [ -n "${QUVI_JNDI_DS_NAME:-}" ]; then
  echo "[ERROR] QUVI_JNDI_DS_NAME 은 더 이상 빌드에 굽지 않습니다. $ENV_FILE 에서 지우고,"
  echo "        사이트의 WAS 설정에 spring.datasource.jndi-name=java:comp/env/jdbc/${QUVI_JNDI_DS_NAME} 을 두세요."
  exit 1
fi
# WAR_KEEP_YAJA 는 옛 이름 — 그 이름을 쓰는 빌드 설정이 남아 있을 수 있어 계속 읽는다.
WAR_KEEP_QUERY_GUARD="${WAR_KEEP_QUERY_GUARD:-${WAR_KEEP_YAJA:-}}"
# 값을 보고 정한다 — 비어 있지 않은지만 보면 =false 가 Query Guard 를 남긴다. 예전엔 =1 같은 값도 남겼으므로
# true/false 가 아닌 값은 뜻을 바꿔 조용히 빼지 않고 멈춘다.
case "$WAR_KEEP_QUERY_GUARD" in
  [Tt][Rr][Uu][Ee])          KEEP_QUERY_GUARD=true ;;
  ""|[Ff][Aa][Ll][Ss][Ee])   KEEP_QUERY_GUARD=false ;;
  *) echo "[ERROR] WAR_KEEP_QUERY_GUARD(WAR_KEEP_YAJA) 는 true 또는 false 여야 합니다: '$WAR_KEEP_QUERY_GUARD' ($ENV_FILE)"; exit 1 ;;
esac

# ── 빌드 대상 파싱 ───────────────────────────────────────────
for arg in "$@"; do
  case "$arg" in
    quvi)   ;;
    *)      echo "[ERROR] Unknown module: $arg (quvi)"; exit 1 ;;
  esac
done
BUILD_QUVI=true
TARGETS=(quvi)

# ── 태그 확인 ────────────────────────────────────────────────
# staging 에서 검증하고 찍은 태그만 고객사로 간다. 태그가 아닌 커밋이나 커밋되지 않은 변경이
# WAR 에 섞이면 "고객사가 받은 것"을 태그로 말할 수 없다. 아래 patch_pom_* 가 추적 파일을 고치므로
# 반드시 그 전에 확인한다.
if ! RELEASE_TAG=$(git -C "$PROJECT_ROOT" describe --exact-match --tags --match 'v*' HEAD 2>/dev/null); then
  echo "[ERROR] HEAD 가 v* 태그가 아닙니다. WAR 는 태그에서만 빌드합니다."
  exit 1
fi
if [ -n "$(git -C "$PROJECT_ROOT" status --porcelain --untracked-files=no)" ]; then
  echo "[ERROR] 커밋되지 않은 변경이 있습니다. WAR 는 태그 그대로에서만 빌드합니다."
  git -C "$PROJECT_ROOT" status --short --untracked-files=no
  exit 1
fi

echo "========================================"
echo " Build"
echo " Tag:     $RELEASE_TAG"
echo " Variant: $TARGET"
echo " Modules: ${TARGETS[*]}"
echo "========================================"

mkdir -p "$OUTPUT_DIR"

# ── 복원 함수 (빌드 실패 시에도 원본 복구) ───────────────────
BACKUP_FILES=()

backup() {
  local file="$1"
  cp "$file" "${file}.jar-backup"
  BACKUP_FILES+=("$file")
}

restore_all() {
  for file in "${BACKUP_FILES[@]}"; do
    if [ -f "${file}.jar-backup" ]; then
      mv "${file}.jar-backup" "$file"
    fi
  done
}

trap restore_all EXIT

# ── pom.xml WAR 패치 함수 ────────────────────────────────────
patch_pom_quvi() {
  local pom="$1"
  backup "$pom"
  sed -i 's|<packaging>jar</packaging>.*<!-- WAR:.*-->|<packaging>war</packaging>|' "$pom"
  sed -i '/<\!-- WAR: 아래 주석 해제 (외장 톰캣/,/^\s*-->\s*$/{
    s|^\s*<!--\s*$||
    s|^\s*-->\s*$||
  }' "$pom"
  sed -i 's|<layout>ZIP</layout>.*<!-- WAR:.*-->|<layout>WAR</layout>|' "$pom"
}

# ── Query Guard 전용 OSS 의존성을 WAR에서 제외 (provided scope) ─────
# pom 의 <!-- QUERY-GUARD-ONLY-START --> ~ <!-- QUERY-GUARD-ONLY-END --> 마커 사이 의존성은
# Query Guard(quvi.query-guard.enabled) 전용 OSS. WAR 고객사 배포엔 Query Guard 미사용 →
# 마커 안의 모든 <dependency> 를 provided 로 바꿔 WEB-INF/lib 에서 제외 → SBOM(syft)에서도 빠짐.
# Query Guard 클래스는 전부 @ConditionalOnProperty 게이트라 Query Guard off 시 런타임 무해.
# Query Guard 전용 OSS 의존성을 추가/삭제할 때는 pom 의 마커 안에서만 하면 되고 이 스크립트는 안 고쳐도 된다.
# 원본은 patch_pom_quvi 이 이미 backup 하므로 재backup 금지 (trap 으로 원복).
# WAR 에 Query Guard 를 포함해야 하면 WAR_KEEP_QUERY_GUARD=true 로 빌드.
patch_pom_drop_query_guard_deps() {
  local pom="$1"
  grep -q 'QUERY-GUARD-ONLY-START' "$pom" || {
    echo "[ERROR] $pom 에 <!-- QUERY-GUARD-ONLY-START --> 마커가 없습니다 (Query Guard 의존성 제외 불가)"; exit 1
  }
  awk '
    /QUERY-GUARD-ONLY-START/ { inguard=1 }
    /QUERY-GUARD-ONLY-END/   { inguard=0 }
    inguard && /<\/dependency>/ { print "            <scope>provided</scope>" }
    { print }
  ' "$pom" > "$pom.tmp" && mv "$pom.tmp" "$pom"
}

# ── WAR 내부 slf4j-api 위치 보정 ─────────────────────────────
fix_slf4j_in_war() {
  local war="$1"
  local moved
  moved=$(python3 - "$war" <<'PY'
import sys, os, zipfile, shutil, tempfile
war = sys.argv[1]
with zipfile.ZipFile(war) as z:
    names = z.namelist()
candidates = [n for n in names if n.startswith("WEB-INF/lib-provided/") and "slf4j-api" in n and n.endswith(".jar")]
if not candidates:
    print("0"); sys.exit(0)
tmp = tempfile.mkdtemp()
try:
    with zipfile.ZipFile(war) as z:
        z.extractall(tmp)
    for rel in candidates:
        src = os.path.join(tmp, rel)
        dst = os.path.join(tmp, "WEB-INF/lib", os.path.basename(rel))
        shutil.move(src, dst)
    out = war + ".new"
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for root, _, files in os.walk(tmp):
            for f in files:
                full = os.path.join(root, f)
                arc = os.path.relpath(full, tmp)
                z.write(full, arc)
    os.replace(out, war)
    print(len(candidates))
finally:
    shutil.rmtree(tmp, ignore_errors=True)
PY
)
  if [ "$moved" != "0" ] && [ -n "$moved" ]; then
    log "    fix_slf4j: $moved jar(s) moved lib-provided -> lib"
  fi
}

# ── WAR 에서 Query Guard 전용 OSS jar 물리 제거 ─────────────────────
# patch_pom_drop_query_guard_deps 로 provided 가 된 calcite/jsqlparser 트리는 WAR 의
# WEB-INF/lib-provided/ 에 격리되지만 물리적으로는 남아 SBOM(syft)에 잡힌다.
# Query Guard off WAR 이므로 그 트리를 통째로 삭제 → WAR/SBOM 모두에서 제외.
# lib-provided 에 정당하게 남아야 할 컨테이너 제공분(tomcat-embed/lombok/slf4j)만 보존.
# fix_slf4j_in_war 다음에 호출해야 한다 (slf4j 가 lib/ 로 빠진 뒤).
strip_query_guard_provided_in_war() {
  local war="$1"
  local removed
  removed=$(python3 - "$war" <<'PY'
import sys, zipfile
war = sys.argv[1]
KEEP = ("tomcat-embed", "lombok", "slf4j")  # 정당한 provided (Query Guard 무관)
with zipfile.ZipFile(war) as z:
    infos = z.infolist()
drop = set()
for i in infos:
    n = i.filename
    if n.startswith("WEB-INF/lib-provided/") and n.endswith(".jar"):
        base = n[len("WEB-INF/lib-provided/"):]
        if not any(k in base for k in KEEP):
            drop.add(n)
if not drop:
    print("0"); sys.exit(0)
out = war + ".new"
with zipfile.ZipFile(war) as zin, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        if item.filename in drop:
            continue
        zout.writestr(item, zin.read(item.filename))
import os
os.replace(out, war)
print(len(drop))
PY
)
  if [ "$removed" != "0" ] && [ -n "$removed" ]; then
    log "    strip_query_guard: $removed Query Guard-only jar(s) removed from lib-provided"
  fi
}

# ── 1. WAR 모듈 빌드 ──
if $BUILD_QUVI; then
  log "==> quvi WAR 빌드"
  patch_pom_quvi "$PROJECT_ROOT/quvi-data/pom.xml"
  $KEEP_QUERY_GUARD || patch_pom_drop_query_guard_deps "$PROJECT_ROOT/quvi-data/pom.xml"

  cd "$PROJECT_ROOT/quvi-data"
  mvn clean package -Dmaven.test.skip=true -Dmaven.javadoc.skip=true -Dmaven.clean.failOnError=false -B -q

  WAR_FILE=$(find target -name '*.war' | head -1)
  if [ -n "$WAR_FILE" ]; then
    cp "$WAR_FILE" "$OUTPUT_DIR/quvi.war"
    fix_slf4j_in_war "$OUTPUT_DIR/quvi.war"
    $KEEP_QUERY_GUARD || strip_query_guard_provided_in_war "$OUTPUT_DIR/quvi.war"
    log "    quvi → $OUTPUT_DIR/quvi.war ($(du -h "$OUTPUT_DIR/quvi.war" | cut -f1))"
  else
    log "    [ERROR] quvi WAR 파일을 찾을 수 없습니다"
    exit 1
  fi
fi

# ── 2. 결과 출력 ─────────────────────────────────────────────
echo ""
log "========================================"
log " 빌드 완료 ($RELEASE_TAG, $TARGET): ${TARGETS[*]}"
log "========================================"
echo ""
echo "로컬 결과물:"
ls -lh "$OUTPUT_DIR"/*.war 2>/dev/null | awk '{printf "  %-40s %s\n", $NF, $5}'
