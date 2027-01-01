#!/bin/bash
#
# integration-test.sh — quvi 통합테스트 진입점 (dialect-it / sqlglot-it / agent-it)
#
# 배포 compose 와 분리된 자체 프로젝트에 의존 서비스(MariaDB 등)와 Failsafe 러너를 띄워
# 그 네트워크 안에서만 연결한다. host mvn 도, Testcontainers/docker 소켓 마운트도 필요 없다
# (로컬 host 실행 안 함이라는 프로젝트 정책 준수 — CLAUDE.md Testing). test_liquibase.sh 와 동일 패턴.
#
# 자동 실행은 없다 (deploy.yml 에 test job 없음, Dockerfile 은 surefire 만 — Failsafe 는 verify 바인딩).
# dialect 는 dialect-it workflow(workflow_dispatch)로 손으로 시작할 수 있고, sqlglot 은 여기서만 돈다.
#
# 사용: integration-test.sh [dialect|sqlglot|agent|all]
#   suite 생략 = all (dialect + sqlglot). agent 는 all 에 들지 않는다 — 이미지가 크고(Oracle ~2GB·MSSQL 최소 메모리 2GB) 이름을
#   불러야만 돈다.
#
#   예) integration-test.sh                      # 둘 다
#       integration-test.sh dialect              # 고객 데이터소스 방언 서버 왕복
#       integration-test.sh sqlglot              # 살아있는 sqlglot 26.33.0 과 sqlast diff
#       integration-test.sh agent                # agent 체인·저장소 시험을 PostgreSQL·MySQL·MariaDB·Oracle·MSSQL 빈 DB 에서
#       AGENT_DB="pg oracle" integration-test.sh agent   # agent 는 DBMS 를 골라 돌릴 수 있다(pg mysql maria-10-6 maria-10-11 maria-11-4 oracle mssql)
#
#   sqlglot 스위트에 임의 코퍼스를 물릴 때(고객 SQL·새 방언을 재는 자리):
#       SQLGLOT_CORPUS=/경로.sql SQLGLOT_DIALECT=tsql integration-test.sh sqlglot
#       SQLGLOT_SPLIT=lines 이면 한 줄 = 한 SQL (기본은 세미콜론으로 끊는다)
#
# 출력(기계 판독 계약 — 마커 문자열 변경 금지):
#   INTEGRATION-IT-RESULT: <suite> <PASS|FAIL|SKIPPED> [note]
#   INTEGRATION-IT-SUMMARY: total=<n> PASS=<x> FAIL=<y> SKIPPED=<z>    # FAIL 있으면 exit 1
#   DIALECT_SKIP_<이름>=1 로 건너뛴 방언 leg 는 dialect-<이름> SKIPPED 로 따로 센다(dialect PASS 와 별개).
#   agent 는 DBMS 마다 한 줄이다: agent-<pg|mysql|maria-10-6|maria-10-11|maria-11-4|oracle|mssql>. 실패해도 나머지 DBMS 는 끝까지 돈다(red 를 정직히 노출).
#
# 동시 실행: compose 프로젝트명을 DIT_PROJECT / SIT_PROJECT / AIT_PROJECT 로 오버라이드한다. 기본값은
#   compose 파일의 name: 과 같다(quvi-dialect-it / quvi-sqlglot-it / quring-agent-it) — 단독 실행이면
#   오버라이드가 필요 없다.
#   ⚠️ 오버라이드 없이 두 개를 동시에 돌리면 한쪽의 down -v 가 다른 쪽 컨테이너를 죽인다.
#   같은 Docker 호스트에서 여러 실행(여러 agent·CI job 등)이 동시에 도는 환경에서는 DIT_PROJECT=dit-<runId> 식으로 주입할 것.
#
# ⚠️ liquibase-it 은 여기 없다 — 실행 시점 정책(install-test.yml: 밤마다 / changelog 바꾼 PR)과 amaaq 파서
#    계약이 별개라 자체 진입점을 쓴다: script/db_validation/test_liquibase.sh
#
set -uo pipefail   # NOT -e — 스위트 단위 rc 를 캡처해 끝까지 돈다.

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"   # script/ → repo root
cd "$PROJECT_ROOT"

# ── 인자 파싱 ──
SUITES=""
while [ $# -gt 0 ]; do
  case "$1" in
    dialect|sqlglot|agent|all) SUITES="$SUITES $1"; shift ;;
    -h|--help)             awk 'NR>1 && /^#/ {print; next} NR>1 {exit}' "$0"; exit 0 ;;
    *)                     echo "[ERROR] 알 수 없는 인자: $1 (dialect|sqlglot|agent|all)"; exit 2 ;;
  esac
done
SUITES="$(echo $SUITES | xargs)"
[ -z "$SUITES" ] && SUITES="all"
case " $SUITES " in *" all "*) SUITES="dialect sqlglot" ;; esac

DIT_PROJECT="${DIT_PROJECT:-quvi-dialect-it}"
SIT_PROJECT="${SIT_PROJECT:-quvi-sqlglot-it}"
AIT_PROJECT="${AIT_PROJECT:-quring-agent-it}"
DIT="docker compose -p $DIT_PROJECT -f docker-compose.dialect-it.yml"
SIT="docker compose -p $SIT_PROJECT -f docker-compose.sqlglot-it.yml"
AIT="docker compose -p $AIT_PROJECT -f docker-compose.agent-it.yml"
WAIT_TIMEOUT=120

# 끝나면(성공/실패 무관) **이 실행이 띄운 프로젝트만** 정리 — 메인 quvi/web-quvi 도, 다른 스위트도 안 건드린다.
# --remove-orphans 금지(격리 프로젝트라도 orphan 제거는 위험).
STARTED_DIT=false; STARTED_SIT=false; STARTED_AIT=false
cleanup() {
  $STARTED_DIT && { $DIT down -v >/dev/null 2>&1 || true; }
  $STARTED_SIT && { $SIT down -v >/dev/null 2>&1 || true; }
  $STARTED_AIT && { $AIT down -v >/dev/null 2>&1 || true; }
}
trap cleanup EXIT

# ── 결과 집계 + 마커 ──
TOTAL=0; N_PASS=0; N_FAIL=0; N_SKIP=0
emit_result() {  # suite status [note]
  TOTAL=$((TOTAL+1))
  case "$2" in PASS) N_PASS=$((N_PASS+1));; FAIL) N_FAIL=$((N_FAIL+1));; SKIPPED) N_SKIP=$((N_SKIP+1));; esac
  if [ -n "${3:-}" ]; then echo "INTEGRATION-IT-RESULT: $1 $2 $3"; else echo "INTEGRATION-IT-RESULT: $1 $2"; fi
}

# 러너 로그에서 실패 요지 한 줄 추출 (구체적 원인 우선 → generic → exit code).
extract_err() {  # stdin=로그, $1=rc
  local out="$1" rc="$2" err
  err="$(printf '%s\n' "$out" | grep -iE 'Tests run:.*(Failures|Errors): [1-9]|cannot find symbol|COMPILATION ERROR|package [^ ]+ does not exist|Caused by' | tail -1)"
  [ -z "$err" ] && err="$(printf '%s\n' "$out" | grep -iE 'BUILD FAILURE' | tail -1)"
  err="$(printf '%s\n' "$err" | sed -E 's/^\[[A-Z]+\] *//; s/[[:space:]]+/ /g' | awk '{print substr($0,1,200)}')"
  [ -z "$err" ] && err="exit=$rc"
  printf '%s' "$err"
}

# ── dialect-it: 고객 데이터소스 방언 서버(MariaDB LTS 3라인) + Failsafe @Tag("dialect") 러너 ──
# quvi-data 는 MariaDB 를 MySQL 드라이버로 붙는다(벤더 공식 지원 아님). 갈리는 지점이 연결 수립 단계라
# 실 서버 왕복이 아니면 검증되지 않고, 드라이버를 올릴 때마다 다시 물어야 하는 질문이다.
run_dialect() {
  echo "[INTEGRATION-IT] dialect-it (project=$DIT_PROJECT)"
  STARTED_DIT=true
  if ! $DIT up -d --wait --wait-timeout "$WAIT_TIMEOUT" maria-10-6 maria-10-11 maria-11-4 postgres; then
    emit_result dialect FAIL "MariaDB·PostgreSQL 컨테이너 healthy 실패 (${WAIT_TIMEOUT}s)"
    return 1
  fi
  # 후보 방언 leg 는 하나씩 따로 기다린다(Db2 는 privileged + 기동 3~5 분). DIALECT_SKIP_<이름>=1 이면
  # 러너에 그 호스트를 비워 넘겨 leg 가 스스로 SKIP 한다. 대기 상한은 <이름>_WAIT_TIMEOUT(기본 600s).
  local runner_env=() leg up host skip_var to_var
  for leg in db2 vertica trino clickhouse cubrid informix; do
    up="$(echo "$leg" | tr '[:lower:]' '[:upper:]')"
    skip_var="DIALECT_SKIP_${up}"; to_var="${up}_WAIT_TIMEOUT"; host="$leg"
    if [ -n "${!skip_var:-}" ]; then
      echo "[INTEGRATION-IT] dialect-it: $leg leg 건너뜀 ($skip_var)"
      emit_result "dialect-$leg" SKIPPED "$skip_var=1"
      host=""
    elif ! $DIT up -d --wait --wait-timeout "${!to_var:-600}" "$leg"; then
      emit_result dialect FAIL "$leg 컨테이너 healthy 실패 (${!to_var:-600}s) — 못 띄우는 러너면 $skip_var=1"
      return 1
    fi
    runner_env+=("DIALECT_${up}_HOST=$host")
  done
  local out rc
  # 서버는 위에서 다 띄웠다 — run 이 depends_on 을 다시 풀게 두면 건너뛴 leg 를 기다리다 멎는다.
  out="$(env "${runner_env[@]}" $DIT run --rm --build --no-deps dialect-integration-test 2>&1)"; rc=$?
  echo "$out"
  if [ "$rc" -ne 0 ]; then
    emit_result dialect FAIL "$(extract_err "$out" "$rc")"
  else
    emit_result dialect PASS
  fi
  return "$rc"
}

# ── sqlglot-it: 살아있는 상류(sqlglot 26.33.0) + Failsafe @Tag("sqlglot") 러너 ──
# 띄울 서버가 없다 — 대조 상대가 러너 이미지 안의 파이썬 프로세스라 up 단계 자체가 없다.
# 골든 파일이 못 하는 것을 여기서 한다: SQLGLOT_CORPUS 로 임의의 SQL 뭉치를 그 자리에서 잰다.
run_sqlglot() {
  echo "[INTEGRATION-IT] sqlglot-it (project=$SIT_PROJECT)"
  STARTED_SIT=true
  local args="" corpus_dir=""
  if [ -n "${SQLGLOT_CORPUS:-}" ]; then
    if [ ! -f "$SQLGLOT_CORPUS" ]; then
      emit_result sqlglot FAIL "코퍼스 파일이 없다: $SQLGLOT_CORPUS"
      return 1
    fi
    # 컨테이너 안 경로로 바꿔 넘긴다 — 파일 하나가 아니라 그 디렉토리를 /corpus 로 마운트한다.
    corpus_dir="$(cd "$(dirname "$SQLGLOT_CORPUS")" && pwd)"
    args="-Dsqlglot.corpus=/corpus/$(basename "$SQLGLOT_CORPUS")"
    [ -n "${SQLGLOT_DIALECT:-}" ] && args="$args -Dsqlglot.dialect=$SQLGLOT_DIALECT"
    [ -n "${SQLGLOT_SPLIT:-}" ]   && args="$args -Dsqlglot.split=$SQLGLOT_SPLIT"
  fi
  local out rc
  out="$(SQLGLOT_ARGS="$args" SQLGLOT_CORPUS_DIR="$corpus_dir" \
         $SIT run --rm --build sqlglot-integration-test 2>&1)"; rc=$?
  echo "$out"
  if [ "$rc" -ne 0 ]; then
    emit_result sqlglot FAIL "$(extract_err "$out" "$rc")"
  else
    emit_result sqlglot PASS
  fi
  return "$rc"
}

# ── agent-it: agent 체인(quring_*)과 저장소 시험을 실제 DBMS 의 빈 DB 에서 ──
# DBMS 하나씩 띄워 러너(docker-compose.agent-it.yml 의 agent-runner)를 돌리고 내린다 — 이미지가 커서 한꺼번에 띄우지 않는다.
# 러너가 건너뛴 시험은 통과가 아니다: 시험이 0건이거나 전부 건너뛰었으면 FAIL 로 센다(DB_URL 이 닿지 않은 경우).
AGENT_WAIT_TIMEOUT="${AGENT_WAIT_TIMEOUT:-420}"   # Oracle 기동이 분 단위라 넉넉히.

run_agent_one() {  # dialect db-service db-url [db-user db-pass]
  local d="$1" svc="$2" url="$3" out rc err
  echo "[INTEGRATION-IT] agent-it · $d (project=$AIT_PROJECT)"
  if ! $AIT up -d --wait --wait-timeout "$AGENT_WAIT_TIMEOUT" "$svc"; then
    emit_result "agent-$d" FAIL "DB '$svc' healthy 실패 (${AGENT_WAIT_TIMEOUT}s)"
    $AIT stop "$svc" >/dev/null 2>&1 || true
    return 1
  fi
  out="$($AIT run --rm --build --no-deps -e DB_URL="$url" ${4:+-e DB_USER="$4"} ${5:+-e DB_PASS="$5"} agent-runner 2>&1)"; rc=$?
  echo "$out"
  $AIT stop "$svc" >/dev/null 2>&1 || true   # 다음 DBMS 와 격리 — 메모리를 돌려준다.
  if [ "$rc" -eq 0 ]; then
    # surefire 요약 줄(클래스 줄은 ", Time elapsed" 가 붙는다)마다 돈 시험이 건너뛴 시험보다 많아야 한다.
    if ! printf '%s\n' "$out" | sed 's/\x1b\[[0-9;]*m//g' \
         | awk '/^\[(INFO|WARNING|ERROR)\] Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$/ \
                {n++; gsub(/[^0-9 ]/,""); if ($1 <= $4) bad=1} END {exit (n >= 2 && !bad) ? 0 : 1}'; then
      emit_result "agent-$d" FAIL "시험이 돌지 않았다(0건이거나 전부 건너뜀) — DB_URL 확인"
      return 1
    fi
    emit_result "agent-$d" PASS
  else
    err="$(extract_err "$out" "$rc")"
    emit_result "agent-$d" FAIL "$err"
  fi
  return "$rc"
}

run_agent() {
  local d rc=0
  STARTED_AIT=true
  for d in ${AGENT_DB:-pg mysql maria-10-6 maria-10-11 maria-11-4 oracle mssql}; do
    case "$d" in
      pg)     run_agent_one pg     agit-pg     "jdbc:postgresql://agit-pg:5432/testdb" || rc=1 ;;
      mysql)  run_agent_one mysql  agit-mysql  "jdbc:mysql://agit-mysql:3306/testdb" || rc=1 ;;
      # MariaDB 는 운영처럼 MariaDB 드라이버로 붙는다 — MySQL 드라이버로는 10.x 가 밀리초를 잃고 11.4 는 앱이 뜨지 않는다.
      maria-10-6|maria-10-11|maria-11-4) run_agent_one "$d" "agit-$d" "jdbc:mariadb://agit-$d:3306/testdb" || rc=1 ;;
      oracle) run_agent_one oracle agit-oracle "jdbc:oracle:thin:@agit-oracle:1521/FREEPDB1" || rc=1 ;;
      mssql)  run_agent_one mssql  agit-mssql  "jdbc:sqlserver://agit-mssql:1433;databaseName=testdb;encrypt=true;trustServerCertificate=true" sa "Testpw#12345" || rc=1 ;;
      *)      emit_result "agent-$d" FAIL "알 수 없는 DBMS (pg mysql maria-10-6 maria-10-11 maria-11-4 oracle mssql)"; rc=1 ;;
    esac
  done
  return "$rc"
}

for s in $SUITES; do
  case "$s" in
    dialect)   run_dialect ;;
    sqlglot)   run_sqlglot ;;
    agent)     run_agent ;;
  esac
done

echo "INTEGRATION-IT-SUMMARY: total=$TOTAL PASS=$N_PASS FAIL=$N_FAIL SKIPPED=$N_SKIP"
echo "[INTEGRATION-IT] done: suites='$SUITES'"
[ "$N_FAIL" -gt 0 ] && exit 1 || exit 0
