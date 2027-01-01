#!/usr/bin/env bash
# Oracle 컨테이너에 DDL을 실제 실행해 ORA-/SP2-/PLS- 에러를 잡는다.
#
# 주의: 로컬에서 자유롭게 띄울 수 있는 Oracle은 23ai(oracle-free) / 21c(oracle-xe)뿐이고,
#       둘 다 19c의 *superset*이다(BOOLEAN=23ai, JSON 타입=21c+ 등은 컨테이너에선 통과하지만 19c에선 실패).
#       => 이 스크립트는 "구조/순서/오타/제약" 검증용. 19c 전용 비호환 문법은 validate_ddl.py 가 게이트.
#
# 사용: ./run_on_oracle.sh <ddl.sql> [--image gvenzl/oracle-free:23-slim] [--schema QUVITEST] [--keep]
set -uo pipefail

SQL_FILE="${1:?usage: run_on_oracle.sh <ddl.sql> [--image IMG] [--schema NAME] [--keep]}"; shift || true
IMAGE="gvenzl/oracle-free:23-slim"
SCHEMA="QUVITEST"
KEEP=0
while [ $# -gt 0 ]; do
  case "$1" in
    --image)  IMAGE="$2"; shift 2 ;;
    --schema) SCHEMA="$2"; shift 2 ;;
    --keep)   KEEP=1; shift ;;
    *) echo "unknown arg: $1" >&2; exit 2 ;;
  esac
done
[ -f "$SQL_FILE" ] || { echo "파일 없음: $SQL_FILE" >&2; exit 2; }

# 이미지별 default PDB service 이름
case "$IMAGE" in
  *oracle-free*) PDB="FREEPDB1" ;;
  *oracle-xe*)   PDB="XEPDB1" ;;
  *)             PDB="FREEPDB1" ;;
esac

SYS_PW="Validate_123"
APP_PW="Validate_123"

# 실행마다 고유한 compose 프로젝트 + 외부와 끊긴(internal) 네트워크에 DB 를 띄운다. PID 만으로 이름을 지으면
# 다른 sandbox 의 같은 PID 실행과 이름이 겹쳐 서로의 컨테이너를 지운다. sqlplus 는 DB 컨테이너 안에서
# localhost 로 붙으니 외부 연결이 필요 없다. 정리는 이 실행이 만든 프로젝트만(down -v) — 남의 컨테이너는 안 건드린다.
PROJECT="quvi-ddl-check-$(date +%s)-$$-${RANDOM}"
WORK_DIR="$(mktemp -d)" || { echo "임시 디렉토리 생성 실패" >&2; exit 1; }
COMPOSE_FILE="$WORK_DIR/docker-compose.yml"
cat > "$COMPOSE_FILE" <<YAML
services:
  oracle:
    image: '$IMAGE'
    environment:
      ORACLE_PASSWORD: '$SYS_PW'
      APP_USER: '$SCHEMA'
      APP_USER_PASSWORD: '$APP_PW'
    networks: [ddl-net]
networks:
  ddl-net:
    internal: true
YAML
COMPOSE="docker compose -p $PROJECT -f $COMPOSE_FILE"
CREATED=0
CNAME=""

cleanup() {
  if [ "$CREATED" != "1" ]; then
    rm -rf "$WORK_DIR"
  elif [ "$KEEP" = "1" ]; then
    echo "↳ --keep: 컨테이너 유지 (${CNAME:-$PROJECT}). 접속: docker exec -it $CNAME sqlplus $SCHEMA/$APP_PW@localhost:1521/$PDB"
    echo "   정리: $COMPOSE down -v && rm -rf $WORK_DIR"
  else
    $COMPOSE down -v >/dev/null 2>&1 || true
    rm -rf "$WORK_DIR"
  fi
}
trap cleanup EXIT

echo "=== Oracle 실제 실행 검증 ==="
echo "이미지: $IMAGE | PDB: $PDB | 스키마: $SCHEMA | DDL: $SQL_FILE"
echo

echo "[1/4] 컨테이너 기동..."
# 고유 이름이어도 같은 프로젝트가 이미 있으면 남의 것이다 — 지우지 않고 멈춘다.
if [ -n "$($COMPOSE ps -a -q 2>/dev/null)" ]; then
  echo "compose 프로젝트 '$PROJECT' 가 이미 있습니다 — 건드리지 않고 중단합니다." >&2; exit 1
fi
CREATED=1
$COMPOSE up -d oracle >/dev/null || { echo "컨테이너 기동 실패"; exit 1; }
CNAME="$($COMPOSE ps -q oracle)"
[ -n "$CNAME" ] || { echo "컨테이너 기동 실패 (id 없음)"; exit 1; }

echo "[2/4] DB 준비 대기 (최대 300초)..."
ready=0
for i in $(seq 1 150); do
  if docker logs "$CNAME" 2>&1 | grep -q "DATABASE IS READY TO USE"; then ready=1; break; fi
  if [ "$(docker inspect -f '{{.State.Running}}' "$CNAME" 2>/dev/null)" != "true" ]; then
    echo "컨테이너가 죽었습니다. 로그:"; docker logs --tail 30 "$CNAME"; exit 1
  fi
  sleep 2
done
[ "$ready" = "1" ] || { echo "준비 타임아웃. 로그:"; docker logs --tail 30 "$CNAME"; exit 1; }
echo "    준비 완료."

echo "[3/4] DDL 실행 ($SCHEMA 스키마)..."
docker cp "$SQL_FILE" "$CNAME:/tmp/ddl.sql" >/dev/null || { echo "❌ FAIL — DDL 파일을 컨테이너로 복사하지 못했습니다."; exit 1; }

OUT="$(docker exec -i "$CNAME" bash -lc "
sqlplus -s -L '$SCHEMA/$APP_PW@localhost:1521/$PDB' <<'EOF'
WHENEVER SQLERROR CONTINUE
SET ECHO ON
SET DEFINE OFF
SET PAGESIZE 0
SET LINESIZE 200
SET TRIMSPOOL ON
@/tmp/ddl.sql
PROMPT ===OBJECT_COUNTS===
SELECT object_type||' '||COUNT(*) FROM user_objects GROUP BY object_type ORDER BY 1;
SELECT 'CONSTRAINTS '||COUNT(*) FROM user_constraints;
EXIT
EOF
")"
RC=$?

echo "[4/4] 결과 분석..."
echo
# ORA-/SP2-/PLS- 에러 추출 (에코된 직전 SQL 라인과 함께 맥락 제공)
ERRS="$(printf '%s\n' "$OUT" | grep -nE '^(ORA-|SP2-|PLS-)' || true)"

echo "----- 생성된 오브젝트 요약 -----"
printf '%s\n' "$OUT" | sed -n '/===OBJECT_COUNTS===/,$p' | grep -vE '===OBJECT_COUNTS===' | sed '/^$/d'
echo "--------------------------------"
echo

if [ -n "$ERRS" ]; then
  echo "❌ FAIL — 실행 중 오류 발생:"
  echo
  printf '%s\n' "$OUT" | grep -E '^(ORA-|SP2-|PLS-)' | sort | uniq -c | sort -rn
  echo
  echo "----- 전체 에러 컨텍스트 (앞뒤 줄 포함) -----"
  printf '%s\n' "$OUT" | grep -B2 -E '^(ORA-|SP2-|PLS-)' | head -120
  exit 1
fi

# 오류 줄이 없다는 것만으로는 PASS 가 아니다 — 실행 단계가 실패하면(컨테이너 소실·sqlplus 없음·셸 오류)
# 출력에 ORA-/SP2-/PLS- 가 없어 초록으로 보인다. 끝까지 돌았다는 증거(종료 코드 0 + 오브젝트 집계 마커)를 요구한다.
MARKER="없음"
printf '%s\n' "$OUT" | grep -q '^===OBJECT_COUNTS===' && MARKER="있음"
if [ "$RC" -ne 0 ] || [ "$MARKER" != "있음" ]; then
  echo "❌ FAIL — DDL 실행이 끝까지 돌지 않았습니다 (종료 코드 $RC, 오브젝트 집계 마커 $MARKER)."
  echo
  echo "----- 실행 출력 마지막 30줄 -----"
  printf '%s\n' "$OUT" | tail -30
  exit 1
else
  echo "✅ PASS — ORA-/SP2-/PLS- 오류 없이 전체 DDL 실행 완료."
  echo "   (단, 컨테이너는 ${IMAGE##*/}이며 19c superset임을 기억 — 19c 전용 게이트는 validate_ddl.py)"
  exit 0
fi