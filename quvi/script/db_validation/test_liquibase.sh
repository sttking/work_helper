#!/bin/bash
#
# Liquibase changelog 적용 검증 — 프로젝트 전역 진입점 (docker compose 기반).
#
# dialect별 DB 컨테이너 + Maven 러너를 한 compose 네트워크에 띄워 changelog 를 실제 적용한다.
# 전부 컨테이너 안에서 도므로 host mvn 도, Testcontainers/docker 소켓 마운트도 필요 없다 —
# build.sh 의 quvi-integration-test 패턴과 동일. (로컬 host 실행 안 함이라는 프로젝트 정책 준수.)
#
# 기존 H2 기반 LiquibaseChangelogTest(매 빌드)는 dbms 게이트 블록을 skip 하지만, 이건 실제 DBMS 라
# 그 공백을 메운다. 일반 build.sh/run.sh 와 분리 — install-test.yml 이 매일 밤 main 에서(pg·mssql·oracle),
# changelog 를 바꾼 PR 에서(pg·mssql) 돌리고, 그 밖에는 손으로 연다.
#
# 사용: test_liquibase.sh [replay|baseline] [pg|mysql|oracle|mssql|all] [selector]
#   mode 생략=replay, dialect 생략=pg(지원·검증 집합). replay 는 dialect 여러 개 가능.
#   `all` 은 pg+mysql+oracle+mssql 를 *모두* 명시 실행(red 도 정직히 노출). 기본은 그대로 pg.
#   replay 에서 모르는 dialect 토큰은 pg 로 새지 않고 FAIL 로 보고한다(selector 는 baseline 전용).
#   baseline 은 dialect 1개 + selector(profile | version/profile | version/) — dialect 키워드 아닌 토큰=selector.
#   예) test_liquibase.sh pg
#       test_liquibase.sh replay all
#       test_liquibase.sh baseline v1.11.0/full pg
#
# 출력(amaaq /liquibase-test 파서 계약 — 마커 문자열 변경 금지):
#   LIQUIBASE-IT-RESULT: <mode> <key> <PASS|FAIL|SKIPPED> [note]   # replay key=<dialect>, baseline key=<ver>/<prof>/<dialect>
#     FAIL 의 note 는 [단계] 로 시작한다: [설치 시험]·[컴파일] 은 이 checkout 의 고장이고, [러너 이미지 빌드]·[DB 준비]·
#     [시험 준비] 는 시험이 돌지 못한 것이다(러너, 저장소·레지스트리의 요청 제한 등) — changelog 에 대해 아무것도 말하지 않는다.
#   LIQUIBASE-IT-SUMMARY: <mode> total=<n> PASS=<x> FAIL=<y> SKIPPED=<z>   # FAIL 있으면 exit 1
#
# dialect 상태:
#   - pg     : 지원·검증됨 → dialect 생략 시 기본 대상.
#   - mysql  : 배포 타깃 아님 + changelog 미적용(known-fail). 명시 호출 시 readiness probe.
#   - oracle : 빈 DB 설치가 지원하는 경로다(ADR 0006 §7) — replay 가 red 면 고장이다. 30~85분이 걸려 밤과 명시 호출 시에만 돈다.
#              baseline(스냅샷+inserts 시딩→post-baseline incremental)은 build/baselines 에 loadable oracle
#              스냅샷이 있을 때 동작한다(설치 요청 때 dump_ddl 로 만든다).
#   - mssql  : replay 만(baseline leg 없음 → SKIPPED). 납품 이력이 있어 배포 결함을 배포 전에 재현하려는 leg — 지금 통과하고
#              밤마다 도니, red 면 새로 들어온 고장이다.
#
set -uo pipefail   # NOT -e — dialect 단위 rc 캡처로 끝까지 돈다.

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"   # script/db_validation/ → repo root (2단계 위)
cd "$PROJECT_ROOT"

# -p 로 메인 'quvi' 프로젝트와 분리 — 메인 quvi/web-quvi 컨테이너를 안 건드린다. amaaq 은 격리 워크스페이스마다
# LQIT_PROJECT=lqit-<runId> 를 주입한다. 주입이 없으면 실행마다 고유한 이름을 짓는다 — 고정 이름이면 동시 실행이
# 한 네트워크·DB·러너 이미지를 나눠 써, 한쪽의 FK-absent leg 직전 DB 리셋과 종료 정리가 다른 쪽 DB 를 지운다.
# PID 만으로 지으면 다른 sandbox 의 같은 PID 와 겹치니 시각·RANDOM 을 섞는다(run_on_oracle.sh 와 같은 방식).
LQIT_OWN_PROJECT=0
if [ -z "${LQIT_PROJECT:-}" ]; then
  LQIT_PROJECT="quvi-liquibase-it-$(date +%s)-$$-${RANDOM}"
  LQIT_OWN_PROJECT=1
fi
COMPOSE="docker compose -p $LQIT_PROJECT -f docker-compose.liquibase-it.yml"
WAIT_TIMEOUT=420   # oracle 기동이 분 단위라 넉넉히.

# FK 차원. on=FK present 배포 모사, off=FK-absent 배포 모사, both=양쪽 연속.
#   replay : on=빈 contexts(전 FK changeset 실행), off=LIQUIBASE_CONTEXTS=no-fk(with-fk 태깅 FK changeset
#            통째 skip → FK 없는 스키마), both=on-leg→off-leg(pg 만 standing; off-leg 결과 key 에 /no-fk 부착).
#            both 가 기본 — FK-absent 를 *상시* 도는 standing leg 로 승격. non-pg off-leg 는 SKIPPED.
#   baseline: on/both=FK 사이드카(ddl_*_fk.sql) 시딩(FK present), off=사이드카 생략(FK-absent). baseline 의
#            FK-absent 실dialect standing 은 D4 범위 밖(oracle loadable 스냅샷 선결) — off 는 opt-in 유지.
LQIT_FK="${LQIT_FK:-both}"
LQIT_CONTEXTS=""   # run_one 이 러너에 주입할 LIQUIBASE_CONTEXTS. replay off-leg 가 no-fk 로 설정(빈=FK on).

KNOWN_DIALECTS="pg mysql oracle mssql"
DIALECT_KEYWORDS="$KNOWN_DIALECTS all"

# ── 인자 파싱 ──
# 선행 토큰이 replay/baseline 이면 mode, 아니면 replay(하위호환 — `test_liquibase.sh pg` 그대로).
MODE="replay"
if [ "${1:-}" = "replay" ] || [ "${1:-}" = "baseline" ]; then MODE="$1"; shift; fi

# dialect 키워드면 dialect, 그 외(또는 version/profile)면 selector(baseline 전용).
# replay 에는 selector 가 없으니 모르는 토큰은 dialect 로 받아 run 단계에서 FAIL 로 드러낸다(조용히 pg 로 새지 않게).
DIALECT_TOKENS=""; SELECTOR=""
for a in "$@"; do
  case " $DIALECT_KEYWORDS " in
    *" $a "*) DIALECT_TOKENS="$DIALECT_TOKENS $a" ;;
    *)        if [ "$MODE" = "replay" ]; then DIALECT_TOKENS="$DIALECT_TOKENS $a"; else SELECTOR="$a"; fi ;;
  esac
done
DIALECT_TOKENS="$(echo $DIALECT_TOKENS | xargs)"
[ -z "$DIALECT_TOKENS" ] && DIALECT_TOKENS="pg"   # 기본 = 지원/검증된 dialect (pg)

# `all` → 전 dialect 전개. mysql 은 known-fail 이지만 명시적으로 골랐으니 정직히 돌려 노출한다.
DIALECTS=""
for t in $DIALECT_TOKENS; do
  [ "$t" = "all" ] && { DIALECTS="$KNOWN_DIALECTS"; break; }
  DIALECTS="$DIALECTS $t"
done
DIALECTS="$(echo $DIALECTS | xargs)"

# known-fail/red dialect 는 사전 경고 (결과 FAIL 이 "버그"가 아니라 "예정된 red"임을 알린다).
for d in $DIALECTS; do
  case "$d" in
    mysql)  echo "[LIQUIBASE-IT] 주의: mysql 은 아직 지원 타깃 아님 — known-fail(readiness probe)." ;;
  esac
done

# --remove-orphans 금지: 격리된 프로젝트라도 orphan 제거는 위험. down -v 로 이 프로젝트만 정리.
# 스스로 지은 프로젝트는 다시 쓰이지 않으니 그 러너 이미지(<project>-quvi-runner)도 지운다 — 안 그러면 실행마다
# 이미지가 쌓인다. 레이어는 build cache 에 남아 다음 build 는 빠르다.
cleanup() {
  if [ "$LQIT_OWN_PROJECT" = "1" ]; then
    $COMPOSE down -v --rmi local >/dev/null 2>&1 || true
  else
    $COMPOSE down -v >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

# ── 결과 집계 + 마커 ──
TOTAL=0; N_PASS=0; N_FAIL=0; N_SKIP=0
emit_result() {  # mode key status [note]
  TOTAL=$((TOTAL+1))
  case "$3" in PASS) N_PASS=$((N_PASS+1));; FAIL) N_FAIL=$((N_FAIL+1));; SKIPPED) N_SKIP=$((N_SKIP+1));; esac
  if [ -n "${4:-}" ]; then echo "LIQUIBASE-IT-RESULT: $1 $2 $3 $4"; else echo "LIQUIBASE-IT-RESULT: $1 $2 $3"; fi
}

# 도구 출력에서 까닭이 적힌 마지막 줄. 없으면 마지막 줄.
reason() {  # file
  local r; r="$(grep -vE 'WARN' "$1" | grep -iE 'too ?many ?requests|status code: 4|rate limit|no space left|unhealthy|could not transfer artifact' | tail -1)"
  [ -z "$r" ] && r="$(grep -vE 'WARN' "$1" | grep -iE 'error|fail|could not|timed out' | tail -1)"
  [ -z "$r" ] && r="$(tail -1 "$1")"
  # 긴 Maven 줄은 까닭이 끝에 있다 — 받지 못한 것부터 적는다.
  printf '%s' "$r" | sed -E 's/.*(Could not transfer artifact)/\1/; s/[[:space:]]+/ /g' | awk '{print substr($0,1,300)}'
}

# DB 서비스 healthy 까지 띄우고 러너 실행 후 해당 DB 정지(다음 dialect 와 격리). 실패 시 LAST_ERR 에 요지.
LAST_ERR=""
run_one() {  # $1=runner svc, $2=db svc, $3=DB_URL, [$4=DB_USER $5=DB_PASS: 기본 testuser/testpw 가 아닐 때] → runner rc
  LAST_ERR=""
  local out rc log stage
  log="$(mktemp)"
  if ! $COMPOSE up -d --wait --wait-timeout "$WAIT_TIMEOUT" "$2" 2>&1 | tee "$log"; then
    LAST_ERR="[DB 준비] $2: $(reason "$log")"; rm -f "$log"; return 1
  fi
  # LQIT_CONTEXTS 를 러너의 LIQUIBASE_CONTEXTS 로 전달(빈=FK on 하위호환, no-fk=FK-absent leg).
  # 전체 로그는 도는 대로 stdout 으로 — oracle 은 30~85분이 걸려, 끝난 뒤에 쓰면 시간 제한에 잘린 실행이 아무 말도 안 남긴다.
  $COMPOSE run --rm -e DB_URL="$3" -e LIQUIBASE_CONTEXTS="$LQIT_CONTEXTS" ${4:+-e DB_USER="$4"} ${5:+-e DB_PASS="$5"} "$1" 2>&1 | tee "$log"; rc=$?   # pipefail
  out="$(cat "$log")"
  $COMPOSE stop "$2" >/dev/null 2>&1 || true
  if [ "$rc" -ne 0 ]; then
    # 구체적 에러(컴파일/liquibase/oracle) 우선, 없으면 generic BUILD FAILURE, 없으면 exit code.
    LAST_ERR="$(printf '%s\n' "$out" | grep -iE 'cannot be applied|cannot find symbol|COMPILATION ERROR|package [^ ]+ does not exist|is required|ORA-[0-9]+|liquibase\.exception|Caused by' | tail -1)"
    [ -z "$LAST_ERR" ] && LAST_ERR="$(printf '%s\n' "$out" | grep -iE 'BUILD FAILURE' | tail -1)"
    LAST_ERR="$(printf '%s\n' "$LAST_ERR" | sed -E 's/^\[[A-Z]+\] *//; s/[[:space:]]+/ /g' | awk '{print substr($0,1,200)}')"
    [ -z "$LAST_ERR" ] && LAST_ERR="exit=$rc"
    # IT 가 시작했으면 changelog(또는 시험)의 고장, 컴파일에서 멈췄으면 코드의 고장, 둘 다 아니면 시험이 돌지 못한 것이다.
    if grep -q 'Running com\.daquv\.quvi\.ChangelogApplyIT' <<< "$out"; then stage="설치 시험"
    elif grep -q 'COMPILATION ERROR' <<< "$out"; then stage="컴파일"
    else stage="시험 준비"; LAST_ERR="$(reason "$log")"; fi
    LAST_ERR="[$stage] $LAST_ERR"
  fi
  rm -f "$log"
  return "$rc"
}

# ── replay: 그 버전 changelog 를 빈 dialect DB 에 fresh 적용 ──
run_replay() {  # dialect
  local d="$1" rc=0
  # FK-absent(off) leg 는 결과 key 에 /no-fk 부착(파서 계약의 다세그먼트 key — baseline 선례와 동형).
  local key="$d"; [ "$LQIT_CONTEXTS" = "no-fk" ] && key="$d/no-fk"
  local fk_tag=""; [ "$LQIT_CONTEXTS" = "no-fk" ] && fk_tag=" (FK-absent / no-fk)"
  case "$d" in
    pg)
      echo "[LIQUIBASE-IT] === replay · pg$fk_tag : quvi ==="
      run_one quvi-runner lqit-pg "jdbc:postgresql://lqit-pg:5432/testdb" || rc=$?
      ;;
    mysql)  run_one quvi-runner lqit-mysql  "jdbc:mysql://lqit-mysql:3306/testdb" || rc=$? ;;
    oracle) run_one quvi-runner lqit-oracle "jdbc:oracle:thin:@lqit-oracle:1521/FREEPDB1" || rc=$? ;;
    mssql)  run_one quvi-runner lqit-mssql  "jdbc:sqlserver://lqit-mssql:1433;databaseName=testdb;encrypt=true;trustServerCertificate=true" sa "Testpw#12345" || rc=$? ;;
    *) emit_result replay "$key" FAIL "unknown dialect (지원: $KNOWN_DIALECTS)"; return ;;
  esac
  [ "$rc" -eq 0 ] && emit_result replay "$key" PASS || emit_result replay "$key" FAIL "$LAST_ERR"
}

# ── baseline: 생성한 스냅샷 시딩 후 적용 검증 ──
# 근거: baseline = DDL 스냅샷(스키마 + databasechangelog 메타테이블) + changelog_inserts
#       (전 changeset 을 RAN 으로 마킹). 검증 = "스냅샷 시딩 후 liquibase update → 전부 skip → 클린"
#       + snapshot drift: inserts 가 전부 RAN 으로 찍으니 update 가 클린해도 스냅샷이 changelog 와 어긋날 수 있다 →
#       같은 DB 서버의 빈 DB(REFERENCE_DB_URL)에 같은 checkout 을 replay 해 스키마를 비교한다(IT 가 다르면 FAIL).
# 소스 = $BASELINES/<version>/<profile>/<dialect>/ddl_*.sql + $BASELINES/<version>/changelog_inserts.sql
#       (설치 요청 때 dump_ddl 이 그 버전으로 생성 — repo 에 두지 않는다). 없으면 SKIP.
# liquibase 가 inserts 가 마킹한 quvi_databasechangelog 를 읽어야 skip 인식 → 러너에 LIQUIBASE_CHANGELOG_TABLE 주입.

QUVI_CHANGELOG_TABLE="quvi_databasechangelog"
REFERENCE_DB="lqit_replay"   # snapshot drift 비교용 replay DB (pg leg — 같은 컨테이너 안)
BASELINES="build/baselines"   # dump_ddl.py 의 출력 자리(gitignore)

# selector→글롭으로 (version,profile) 좌표 열거, 각각 시딩·검증. $BASELINES 없으면 SKIP.
run_baseline() {  # dialect selector
  local d="$1" selector="$2" glob found=0 dir coord ddl
  [ -d "$BASELINES" ] || { emit_result baseline "-/-/$d" SKIPPED "no $BASELINES — dump_ddl.py 로 생성 후 동작"; return; }
  case "$selector" in
    "")  glob="$BASELINES/*/*/$d" ;;
    */)  glob="$BASELINES/${selector%/}/*/$d" ;;   # version/ → 그 버전 전 profile
    */*) glob="$BASELINES/$selector/$d" ;;         # version/profile
    *)   glob="$BASELINES/*/$selector/$d" ;;       # profile
  esac
  shopt -s nullglob
  for dir in $glob; do
    [ -d "$dir" ] || continue
    found=1; coord="${dir#$BASELINES/}"            # <version>/<profile>/<dialect>
    [ "$LQIT_FK" = "off" ] && coord="$coord/no-fk"                            # FK-absent leg 는 결과 key 에 표시
    # FK 사이드카(ddl_*_fk.sql)는 base 가 아니므로 base 글롭에서 제외하고 head -1 로 본체만 고른다.
    ddl="$(ls "$dir"/ddl_*.sql 2>/dev/null | grep -v '_fk\.sql$' | head -1)"
    # inserts 는 버전마다 dump_ddl 이 그 버전 changelog 로 만들어 짝이 맞는다 — <version>/changelog_inserts.sql.
    seed_and_verify "$d" "$ddl" "${dir%/*/*}/changelog_inserts.sql" "$coord"
  done
  shopt -u nullglob
  [ "$found" -eq 0 ] && emit_result baseline "-/-/$d" SKIPPED "no $BASELINES 매치(selector='${selector:-*}')"
}

# 공유: 빈 DB 에 ddl(스키마+메타테이블) → inserts(RAN 마킹) 시딩 → 러너 liquibase update(전부 skip) 검증.
seed_and_verify() {  # dialect ddl inserts key
  local d="$1" ddl="$2" inserts="$3" key="$4" rc=0 out err note=""
  # FK-absent leg 는 시딩만이 아니라 baseline 뒤의 changeset 도 FK 없이 적용한다(replay off-leg 와 같은 스위치) —
  # 아니면 뒤에 붙은 FK changeset 이 FK 를 더해 FK-absent 배포가 갖지 않을 스키마를 본다. no-fk 면 러너의 FK 0 단언도 돈다.
  local ctx=""; [ "$LQIT_FK" = "off" ] && ctx="no-fk"
  if [ ! -f "$ddl" ] || [ ! -f "$inserts" ]; then
    emit_result baseline "$key" SKIPPED "스냅샷 파일 없음 (${ddl:-?})"; return
  fi
  case "$d" in
    pg)
      echo "[LIQUIBASE-IT] === baseline · $key : seed(ddl+inserts) → update ==="
      # 좌표마다 빈 DB 에서 시딩한다 — stop 만으로는 앞 좌표의 스키마가 volume 에 남아 DDL 로드가 "already exists" 로
      # 떨어지고, 그 FAIL 은 이 baseline 의 결함이 아니다. replay FK-absent leg 처럼 컨테이너·volume 째 지운다.
      $COMPOSE rm -fsv lqit-pg >/dev/null 2>&1 || true
      $COMPOSE up -d --wait --wait-timeout "$WAIT_TIMEOUT" lqit-pg \
        || { emit_result baseline "$key" FAIL "lqit-pg healthy 실패"; return; }
      # 1) DDL 스냅샷 로드(스키마 + quvi_databasechangelog 메타테이블)  2) inserts 로 전 changeset RAN 마킹
      if ! $COMPOSE exec -T lqit-pg psql "postgresql://testuser:testpw@127.0.0.1:5432/testdb" -v ON_ERROR_STOP=1 -q < "$ddl" >/dev/null 2>&1; then
        emit_result baseline "$key" FAIL "DDL 스냅샷 로드 실패"; $COMPOSE stop lqit-pg >/dev/null 2>&1; return
      fi
      # FK 사이드카(ddl_*_fk.sql)가 있고 LQIT_FK!=off 면 함께 시딩(FK present 모사). off=생략(FK-absent).
      local pg_fk="${ddl%.sql}_fk.sql"
      if [ "$LQIT_FK" != "off" ] && [ -f "$pg_fk" ]; then
        if ! $COMPOSE exec -T lqit-pg psql "postgresql://testuser:testpw@127.0.0.1:5432/testdb" -v ON_ERROR_STOP=1 -q < "$pg_fk" >/dev/null 2>&1; then
          emit_result baseline "$key" FAIL "FK 사이드카 로드 실패"; $COMPOSE stop lqit-pg >/dev/null 2>&1; return
        fi
      fi
      if ! $COMPOSE exec -T lqit-pg psql "postgresql://testuser:testpw@127.0.0.1:5432/testdb" -v ON_ERROR_STOP=1 -q < "$inserts" >/dev/null 2>&1; then
        emit_result baseline "$key" FAIL "changelog_inserts 로드 실패"; $COMPOSE stop lqit-pg >/dev/null 2>&1; return
      fi
      # snapshot drift 비교용 빈 DB — 앞 좌표가 남긴 것을 지우고 새로 만든다(CREATE DATABASE 는 트랜잭션 밖이라 -c 를 나눈다).
      if ! $COMPOSE exec -T lqit-pg psql "postgresql://testuser:testpw@127.0.0.1:5432/testdb" -v ON_ERROR_STOP=1 -q \
          -c "DROP DATABASE IF EXISTS $REFERENCE_DB" -c "CREATE DATABASE $REFERENCE_DB" >/dev/null 2>&1; then
        emit_result baseline "$key" FAIL "replay 비교 DB 생성 실패"; $COMPOSE stop lqit-pg >/dev/null 2>&1; return
      fi
      # 3) liquibase update — 전부 RAN 으로 인식해 skip → 클린 (IT 가 LIQUIBASE_CHANGELOG_TABLE 로 quvi_databasechangelog 읽음)
      #    + REFERENCE_DB 에 replay 해 스키마 비교(snapshot drift)
      out="$($COMPOSE run --rm -e DB_URL="jdbc:postgresql://lqit-pg:5432/testdb" -e REFERENCE_DB_URL="jdbc:postgresql://lqit-pg:5432/$REFERENCE_DB" -e LIQUIBASE_CHANGELOG_TABLE="$QUVI_CHANGELOG_TABLE" -e LIQUIBASE_CONTEXTS="$ctx" quvi-runner 2>&1)"; rc=$?
      echo "$out"
      $COMPOSE stop lqit-pg >/dev/null 2>&1 || true
      ;;
    oracle)
      # ddl 은 dump_ddl 이 만든 loadable 덤프 — 여기선 그대로 로드.
      local load_ddl="$ddl" prep
      echo "[LIQUIBASE-IT] === baseline · $key : seed(oracle ddl+inserts) → update ==="
      $COMPOSE rm -fsv lqit-oracle >/dev/null 2>&1 || true   # 좌표마다 빈 DB (pg leg 와 같은 이유)
      $COMPOSE up -d --wait --wait-timeout "$WAIT_TIMEOUT" lqit-oracle \
        || { emit_result baseline "$key" FAIL "lqit-oracle healthy 실패(이미지~2GB/기동 느림)"; return; }
      # gvenzl healthcheck=bequeath 라 healthy 여도 TCP 리스너의 서비스(FREEPDB1) 등록은 더 늦다 → 등록 대기 poll.
      # 접속 host: 리스너가 컨테이너 hostname 에 바인딩(127.0.0.1 아님) → 서비스명 lqit-oracle 사용(러너와 동일 경로).
      local ORA='sqlplus -S -L testuser/testpw@//lqit-oracle:1521/FREEPDB1' oready=0 oi
      for oi in $(seq 1 40); do
        printf 'SELECT 1 FROM dual;\nEXIT;\n' | $COMPOSE exec -T lqit-oracle $ORA 2>&1 | grep -q '^[[:space:]]*1' && { oready=1; break; }
        sleep 5
      done
      [ "$oready" = 1 ] || { emit_result baseline "$key" FAIL "oracle TCP 서비스 미등록(타임아웃 ~200s)"; $COMPOSE stop lqit-oracle >/dev/null 2>&1; return; }
      prep="$(mktemp -d)"
      { echo "WHENEVER SQLERROR EXIT FAILURE"; echo "SET DEFINE OFF"; cat "$load_ddl"; echo; echo "EXIT;"; } > "$prep/ddl.sql"
      { echo "WHENEVER SQLERROR EXIT FAILURE"; echo "SET DEFINE OFF"; cat "$inserts"; echo; echo "COMMIT;"; echo "EXIT;"; } > "$prep/ins.sql"
      $COMPOSE cp "$prep/ddl.sql" lqit-oracle:/tmp/lqit_ddl.sql >/dev/null 2>&1
      $COMPOSE cp "$prep/ins.sql" lqit-oracle:/tmp/lqit_ins.sql >/dev/null 2>&1
      err="$($COMPOSE exec -T lqit-oracle $ORA @/tmp/lqit_ddl.sql 2>&1)" \
        || { emit_result baseline "$key" FAIL "DDL 로드: $(printf '%s' "$err"|grep -iE 'ORA-[0-9]+'|tail -1)"; $COMPOSE stop lqit-oracle >/dev/null 2>&1; return; }
      # FK 사이드카(ddl_*_fk.sql)가 있고 LQIT_FK!=off 면 함께 시딩(FK present 모사). off=생략(FK-absent).
      local ora_fk="${load_ddl%.sql}_fk.sql"
      if [ "$LQIT_FK" != "off" ] && [ -f "$ora_fk" ]; then
        { echo "WHENEVER SQLERROR EXIT FAILURE"; echo "SET DEFINE OFF"; cat "$ora_fk"; echo; echo "EXIT;"; } > "$prep/fk.sql"
        $COMPOSE cp "$prep/fk.sql" lqit-oracle:/tmp/lqit_fk.sql >/dev/null 2>&1
        err="$($COMPOSE exec -T lqit-oracle $ORA @/tmp/lqit_fk.sql 2>&1)" \
          || { emit_result baseline "$key" FAIL "FK 사이드카 로드: $(printf '%s' "$err"|grep -iE 'ORA-[0-9]+'|tail -1)"; $COMPOSE stop lqit-oracle >/dev/null 2>&1; return; }
      fi
      err="$($COMPOSE exec -T lqit-oracle $ORA @/tmp/lqit_ins.sql 2>&1)" \
        || { emit_result baseline "$key" FAIL "inserts 로드: $(printf '%s' "$err"|grep -iE 'ORA-[0-9]+'|tail -1)"; $COMPOSE stop lqit-oracle >/dev/null 2>&1; return; }
      out="$($COMPOSE run --rm -e DB_URL="jdbc:oracle:thin:@lqit-oracle:1521/FREEPDB1" -e LIQUIBASE_CHANGELOG_TABLE="$QUVI_CHANGELOG_TABLE" -e LIQUIBASE_CONTEXTS="$ctx" quvi-runner 2>&1)"; rc=$?
      echo "$out"
      # oracle leg 는 replay 로 만든 비교 기준 DB 를 띄우지 않는다 — PASS 가 drift 없음을 뜻하지 않음을 드러낸다.
      note="snapshot drift 미비교 (oracle 비교 기준 DB 없음)"
      $COMPOSE stop lqit-oracle >/dev/null 2>&1 || true
      ;;
    *)
      emit_result baseline "$key" SKIPPED "baseline leg 없음 (dialect=$d, 지원: pg oracle)"; return ;;
  esac
  if [ "$rc" -eq 0 ]; then
    emit_result baseline "$key" PASS "$note"
  else
    # drift 단언 문구가 있으면 그것을 우선 — 아니면 뒤따르는 BUILD FAILURE 가 tail -1 로 덮는다.
    err="$(printf '%s\n' "$out" | grep -E 'snapshot drift' | tail -1 | sed -E 's/^\[[A-Z]+\] *//; s/[[:space:]]+/ /g' | awk '{print substr($0,1,200)}')"
    [ -z "$err" ] && err="$(printf '%s\n' "$out" | grep -iE 'already exists|does not exist|ORA-[0-9]+|liquibase\.exception|BUILD FAILURE|Caused by' | tail -1 | sed -E 's/^\[[A-Z]+\] *//; s/[[:space:]]+/ /g' | awk '{print substr($0,1,200)}')"
    [ -z "$err" ] && err="exit=$rc"
    emit_result baseline "$key" FAIL "$err"
  fi
}

# FK 차원은 세 값뿐 — 오타·대소문자를 on 으로 받으면 standing FK-absent leg 가 표시 없이 빠진다.
case "$LQIT_FK" in
  on|off|both) ;;
  *)
    if [ "$MODE" = "replay" ]; then kp=""; else kp="-/-/"; fi
    for d in $DIALECTS; do emit_result "$MODE" "$kp$d" FAIL "LQIT_FK='$LQIT_FK' 모르는 값 (on / off / both)"; done
    echo "LIQUIBASE-IT-SUMMARY: $MODE total=$TOTAL PASS=$N_PASS FAIL=$N_FAIL SKIPPED=$N_SKIP"
    exit 1
    ;;
esac

# ── 실행 ──
if [ "$MODE" = "replay" ]; then
  # 러너 이미지는 한 번만 빌드 (dialect 반복 시 재빌드 방지).
  echo "[LIQUIBASE-IT] building runner images... (project=$LQIT_PROJECT)"
  # 빌드 실패는 changelog FAIL 과 구분해 명확히 보고(아니면 각 dialect 가 bare exit=1 로 떨어져 진단 불가).
  build_log="$(mktemp)"
  if ! $COMPOSE build quvi-runner 2>&1 | tee "$build_log"; then
    for d in $DIALECTS; do emit_result replay "$d" FAIL "[러너 이미지 빌드] $(reason "$build_log")"; done
    echo "LIQUIBASE-IT-SUMMARY: $MODE total=$TOTAL PASS=$N_PASS FAIL=$N_FAIL SKIPPED=$N_SKIP"
    exit 1
  fi
  # FK 토글 leg. on/off=단일 leg, both=on-leg→off-leg(pg standing). off-leg 는 빈 DB 에
  # 재적용해야 하므로(on-leg 스키마가 volume 에 잔존) leg 사이 pg DB 를 rm -fsv 로 리셋한다.
  for d in $DIALECTS; do
    case " $KNOWN_DIALECTS " in
      *" $d "*) ;;
      *) LQIT_CONTEXTS=""; run_replay "$d"; continue ;;   # 모르는 dialect — FAIL 1건만(FK leg·off-leg 로 부풀리지 않는다)
    esac
    case "$LQIT_FK" in
      off) LQIT_CONTEXTS="no-fk"; run_replay "$d" ;;
      both)
        LQIT_CONTEXTS="";      run_replay "$d"                      # FK present leg
        if [ "$d" = "pg" ]; then
          $COMPOSE rm -fsv lqit-pg >/dev/null 2>&1 || true   # fresh DB for FK-absent leg
          LQIT_CONTEXTS="no-fk"; run_replay "$d"                   # FK-absent standing leg
        else
          emit_result replay "$d/no-fk" SKIPPED "off-leg standing 은 pg 만"
        fi
        ;;
      on)  LQIT_CONTEXTS="";      run_replay "$d" ;;               # 단일 FK present leg
    esac
  done
  LQIT_CONTEXTS=""
else
  # baseline 도 quvi-runner 로 liquibase update 를 돌리니 러너 빌드 필요.
  echo "[LIQUIBASE-IT] building runner image... (project=$LQIT_PROJECT)"
  if ! $COMPOSE build quvi-runner; then
    for d in $DIALECTS; do emit_result baseline "-/-/$d" FAIL "runner image build 실패"; done
    echo "LIQUIBASE-IT-SUMMARY: $MODE total=$TOTAL PASS=$N_PASS FAIL=$N_FAIL SKIPPED=$N_SKIP"
    exit 1
  fi
  echo "[LIQUIBASE-IT] baseline scan (selector='${SELECTOR:-*}', project=$LQIT_PROJECT)"
  for d in $DIALECTS; do run_baseline "$d" "$SELECTOR"; done
fi

echo "LIQUIBASE-IT-SUMMARY: $MODE total=$TOTAL PASS=$N_PASS FAIL=$N_FAIL SKIPPED=$N_SKIP"
echo "[LIQUIBASE-IT] done: mode=$MODE dialects='$DIALECTS'"
[ "$N_FAIL" -gt 0 ] && exit 1 || exit 0
