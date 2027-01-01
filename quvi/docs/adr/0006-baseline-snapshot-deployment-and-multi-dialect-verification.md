# 0006. Baseline 스냅샷 배포 + 멀티 dialect 검증 — Liquibase를 이질적 납품 환경에 맞추기

> ⚠️ **§2.3·§2.5·§2.6 의 산출물 자리는 §6 개정(2026-10-17)으로 바뀌었다** — baseline 은 repo 에 커밋하지 않고, 설치 요청 때 그 버전으로 만든다.
> Date: 2026-06-04
> 영향 도메인: Liquibase migration, DB 배포, `update-ddl` 스킬, `dump_ddl.py`, 테스트 전략, [[0004-vendor-neutral-db-portability]]

## 1. 맥락 / Context

quvi는 단일 SaaS가 아니라 **여러 이질적 고객사에 납품되는 제품**이고, 각 고객사는
자기 DBMS(우리가 못 정함 — [[0004-vendor-neutral-db-portability]])에서, 자기 업데이트
주기로, 때로는 기능을 빼고 운영한다. Liquibase의 incremental forward-only history
모델은 *내가 계속 진화시키는 단일 환경*엔 최적이지만, 이 납품 형태엔 세 지점에서
어긋난다.

**(P1) 기능별 선택적 스키마.** 은행처럼 custom report를 안 쓰는(대시보드를 내부에서
만드는) 고객사에도, 지금은 custom_report 테이블을 *빼고* 나머지를 생성할 방법이
없다. "다 만들고 지우기" 말고는. (실제로는 순서 ≠ 의존성이라 가능한데, 그 메커니즘이
정착돼 있지 않았다.)

**(P2) 신규/희소 배포 환경.** 새로 깔리는 고객사는 수년치 incremental history를 처음부터
*재생*해야 한다. 이건 느리고 깨지기 쉽다. 그리고 과거 changeset에 dialect 버그가 있으면
신규 환경이 정확히 그 버그를 밟는다.

**(P3) 과거 DDL 버그 수정 불가.** 배포된 changeset은 checksum 때문에 못 고친다. 버전을
픽스하면 거기서부터 Liquibase를 다시 시작해야 하나? 그러면 이미 배포된 곳의 changelog를
건드린다. "자주 배포되는 곳엔 Liquibase가 편한데, 그렇지 않은 곳·처음 배포되는 곳이 문제."

**P2/P3의 구체 증거 (2026-06-04 발견).** 멀티 dialect 검증 하니스를 처음 돌리자, quvi
changelog가 MySQL에서 validation 단계에서 깨졌다: `columnDataType is required for
dropNotNullConstraint on mysql` (v1.0.2/005·006, v1.5.2/001 등 5개 changeset). PG/H2는
`ALTER COLUMN ... DROP NOT NULL`이라 타입이 불필요하지만 MySQL은 `MODIFY COLUMN`이라
필수다. 기존 검증(`LiquibaseChangelogTest`)이 **H2(PostgreSQL 호환 모드)** 에서만 돌아
dbms 게이트 블록을 skip했기 때문에, 이 비호환은 *배포 시점까지 영영 안 보였다*.

근본 원인은 공통적이다: **하나의 changelog history가 (a) 모든 dialect에서 옳고, (b)
모든 기능 조합으로 잘리고, (c) 새 환경에 깨끗이 적용돼야 하는데, 그걸 보증하는 메커니즘도
검증도 없었다.**

## 2. 결정 / Decision

### 2.1 두 배포 모드를 명시적으로 분리한다

Liquibase를 버리지 않는다. *모드*를 나눈다:

| 모드 | 대상 | 도구 |
|---|---|---|
| incremental changelog | 자주 업데이트되는 환경 | Liquibase (sweet spot) |
| **baseline + 이후 incremental** | 신규/희소 업데이트 환경 | Liquibase (히스토리 재생만 생략) |
| 생(raw) SQL 수동 적용 | 완전 air-gap, DBA 손 적용 | Liquibase 없음 (`dump_ddl.py` · `baseline-snapshot` skill) |

baseline은 Liquibase 포기가 아니다 — Liquibase가 여전히 baseline + 이후 incremental을
적용·추적한다. 신규 환경은 *히스토리*가 아니라 *현재 스키마*를 받는다.

### 2.2 Baseline = DDL 스냅샷 + changelog_inserts (RAN 마킹)

신규 환경은 `(버전 N의) DDL 스냅샷`을 로드하고, `databasechangelog`에 N까지의 전
changeset을 RAN으로 찍는 `changelog_inserts`를 적용한 뒤 앱을 띄운다. Liquibase는 N
이하를 skip하고 N 이후 incremental만 실행한다. inserts의 `md5sum=''`(빈 체크섬)은
Liquibase가 검증 대신 재계산하게 해 checksum drift를 우회한다.

### 2.3 산출물 축의 비대칭 — DDL은 dialect별 full 스냅샷, inserts는 누적·dialect-neutral

- **DDL**: `버전 × 프로파일 × dialect` 별 *독립적인 full 스냅샷* (누적 불가).
- **inserts**: *하나의 누적·dialect-neutral 파일*. baseline 버전이면 **버전까지 truncate**,
  프로파일이면 **context로 filter**해서 쓴다. (ANSI INSERT라 dialect 무관, 누적이라 자를
  수 있음.)

디렉토리:

```
db/sql/baselines/
  changelog_inserts.sql        # 누적·dialect-neutral·버전+context 마커. 잘라/필터해서 씀
  <version>/<profile>/<dialect>/ddl_*.sql
```

**불변식**: inserts의 truncate 경계(어디까지 RAN으로 찍나)는 짝이 되는 DDL 스냅샷의
버전과 정확히 일치해야 한다. 어긋나면 Liquibase가 changeset을 재실행(`CREATE TABLE` 충돌)
하거나 post-baseline changeset을 skip한다.

### 2.4 기능별 선택 배포 = Liquibase contexts + 명명된 프로파일

옵션 기능(custom_report 등) changeset에 `context="..."`를 태깅한다. 순서 ≠ 의존성이므로
중간을 빼도 뒤가 돈다 — 진짜 제약은 FK뿐(옵션 기능은 스키마 leaf로 유지). 프로파일은
**소수의 명명된 SKU**(`full`, `no-custom-report`, ...)이며 2^N 조합이 아니다. 각 프로파일은
contexts 표현식 하나에 매핑되고 `baselines/manifest.*`에 문서화한다.

### 2.4.1 DB FK 생성 토글 = `with-fk` context (두 산출물 일관)

FK 도 §2.4 의 contexts 축 위의 한 토큰으로 게이팅한다. 모든 `addForeignKeyConstraint` changeset 에
`context="with-fk"` 를 붙이고, 단일 환경변수 `LIQUIBASE_CONTEXTS` 가 두 산출물을 *한 스위치* 로 구동한다:

- **changelog replay 경로**: 런타임 `spring.liquibase.contexts=${LIQUIBASE_CONTEXTS:}`. 빈 기본 =
  match-all = FK 생성(on). `LIQUIBASE_CONTEXTS=no-fk` 이면 `with-fk` 가 매칭 안 돼 FK changeset 만 skip.
  (Liquibase 런타임 contexts 는 set-membership 이라 `!with-fk` expression 이 아니라 *양성 토큰* `with-fk`
  로 태깅 + `no-fk` 컨텍스트로 끈다. FK *컬럼 인덱스* 는 게이팅하지 않는다 — app 이 그 컬럼으로 조회·삭제
  하므로 FK 가 꺼져도 항상 필요.)
- **baseline 스냅샷 경로(air-gap·은행)**: raw DDL 을 DBA 가 직접 적용하므로 런타임 context 가 안 닿는다.
  대신 생성기(§2.6 하니스/`dump_ddl.py`)가 같은 스위치로 FK `ALTER TABLE … ADD CONSTRAINT … FOREIGN KEY`
  를 사이드카 `ddl_<name>_fk.sql` 로 분리하고 본체 `ddl_<name>.sql` 은 FK-free 로 둔다. FK-on 배포는
  본체→inserts→사이드카 순으로 적용하고, FK 를 끄는 배포는 사이드카를 적용하지 않는다(런북 한 줄).

**불변식**: 두 표면(changelog context / baseline 사이드카)은 *같은 스위치* 를 따라야 한다 — 한쪽만
게이팅하면 토글이 반쪽이 된다(예: changelog 만 끄면 baseline 경로는 여전히 FK 생성). 그리고 참조무결성·
cascade 는 app 이 단일 소유하므로(`../spec/multidialect_db_verification.md` §3 I7) FK 는 켜진 배포에서도
삭제 actor 가 아닌 검증 tripwire(NO ACTION)일 뿐 — FK 유무는 코드 동작을 바꾸지 않는다.

**토글이 실제로 도는지의 standing 검증(D4)**: 토글은 검증되지 않으면 신뢰할 수 없다. `test_liquibase.sh`
의 검증 매트릭스에 FK 차원(`LQIT_FK` on/off/both, 기본 both)을 두어, replay pg 를 FK-present(빈 contexts)와
FK-absent(`LIQUIBASE_CONTEXTS=no-fk`) **양쪽 leg** 로 매번 돌린다. off-leg 는 실 PostgreSQL 에 FK 가 0 개
생성됨을 단언(`ChangelogApplyIT.noFkContext_appliesZeroForeignKeys_onRealDbms`)하고 결과 key 를
`replay pg/no-fk` 로 구분 노출한다. standing 은 pg 한정(그때는 mysql/oracle replay 가 known-red 였다. Oracle 은 §7); baseline 의
FK-absent 실dialect 검증은 oracle loadable 스냅샷(§2.6 매트릭스)이 선결돼야 하므로 후속.

> 현 단계(2026-06-30): changelog 태깅·런타임 배선·생성기/하니스·런북 적용 완료. **D3 완료** — 기존
> `ON DELETE CASCADE` FK 45개를 NO ACTION 으로 일괄 소급(changeset `v2.1.7/001-fk-cascade-to-no-action.xml`,
> drop+readd 쌍)했고, dialect baseline 스냅샷(`db/sql/baselines/v1.12.1/full/{pg,oracle}`)은 라이브 DB 없이
> 결정적 텍스트 변환으로 FK 를 사이드카(`ddl_*_fk.sql`)로 분리 + CASCADE 제거해 정합화했다(추후 §2.6 하니스
> 재생성과 forward-consistent). 롤링 라이브-덤프 산출물(`db/sql/{psql,oracle}/ddl_quvi_admin.sql`)은 dump_ddl.py
> 재덤프 시 자동 정합되므로 미변환(잔여). **D4 완료** — FK-absent replay off-leg 를 매트릭스의 standing
> leg 로 승격(`LQIT_FK=both` 기본, `replay pg/no-fk` + 실 PG FK-0 단언). 위 "토글 standing 검증" 참조.

### 2.5 생성·검증을 한 하니스로 — compose 기반 멀티 dialect

`script/db_validation/test_liquibase.sh` + `docker-compose.liquibase-it.yml`: dialect별 DB 컨테이너 +
Maven 러너를 한 compose 네트워크에 띄워 changelog를 *실제 DBMS*에 적용한다. Testcontainers·
docker 소켓 마운트 없이 compose 내부 연결만 쓴다(build.sh의 quvi-integration-test 패턴).

- **검증**: 빈 dialect DB에 적용(fresh+멱등) / baseline 스냅샷 시딩 후 적용 / full-replay와
  `liquibase diff` 0 (동등성). dialect 인자 없으면 전 dialect(all).
- **생성**: 같은 하니스가 `(profile→contexts, dialect)`로 빈 컨테이너에 적용 → dump →
  `baselines/<ver>/<profile>/<dialect>/`. 생성과 검증이 같은 하니스라 구조적으로 일관.

### 2.6 `update-ddl`은 라이브 덤프 → changelog 적용 기반으로 전환

라이브 DB 덤프는 (a) 라이브 DB가 있는 dialect(PG/Oracle)만, (b) 라이브 프로파일(full)만
만들 수 있어 새 구조의 dialect·프로파일 축을 못 채운다. 그래서 baseline 생성은 **"빈
dialect 컨테이너에 contexts로 changelog 적용 후 dump"**(= 2.5의 하니스)로 옮긴다. 라이브
덤프는 폐기하지 않고 **drift 점검**(라이브 prod ↔ canonical baseline의 `diff`)으로 강등한다.
무게중심: *changelog가 소스, 라이브는 drift 검사 대상*.

## 3. 근거 / Why

- **Liquibase를 버리는 게 아니라 모드를 나누는 이유**: 자주 배포되는 환경엔 incremental이
  실제로 편하다. 문제는 신규/희소/기능서브셋 환경이지 Liquibase 자체가 아니다. baseline은
  그 틈만 메우고 Liquibase의 추적·적용은 유지한다.
- **신규 환경에 히스토리 재생을 시키지 않는 이유**: 새 환경엔 히스토리가 아니라 현재
  스키마가 필요하다. 재생은 과거 dialect 버그(MySQL 건)를 그대로 밟고, 느리고 깨지기 쉽다.
  baseline은 검증된 현재 스키마를 correct-by-construction으로 준다.
- **inserts만 누적·잘라쓰기가 되는 이유**: inserts는 ANSI·누적이라 dialect-neutral하게 자를
  수 있지만, DDL 스냅샷은 각 시점의 완성된 스키마라 누적·truncate가 불가능하다. 이 비대칭을
  디렉토리에 반영하면 inserts 한 파일이 모든 (버전,프로파일)을 서비스한다.
- **생성·검증을 한 하니스로 묶는 이유**: 손으로 만든 스냅샷은 changelog와 조용히 drift한다.
  같은 하니스가 생성하고 동등성(`diff`)으로 검증하면 drift가 CI에서 빨개진다. 이 자동 동등성
  없이는 버전×프로파일×dialect 산출물이 검증 안 된 손-산출물로 남는다.
- **MySQL이 baseline으로도 fix를 못 피하는 이유**: MySQL DDL 스냅샷을 *생성*하려면 changelog가
  MySQL에 적용돼야 하고(=fix 선결), Liquibase `update`는 RAN 여부와 무관하게 changelog 정의를
  validate할 가능성이 높다. 즉 MySQL을 실제 타깃으로 가져가면 5개 `columnDataType` fix는
  선결 조건이다. (이 가정은 하니스로 실증 가능 — 미해결.)

## 4. 함의 / Consequences

- **`docs/db_migration.md`** — baseline 모드, `baselines/` 디렉토리 규약, inserts truncate/filter
  불변식, contexts 기반 기능 프로파일을 본문 invariant로 정착.
- **`CLAUDE.md`** — Liquibase 운영 규칙에 "신규/희소 환경 = baseline, 자주 배포 = incremental"
  분기와 contexts 태깅 의무를 추가. vendor-neutral 규칙([[0004-vendor-neutral-db-portability]])은
  이제 *멀티 dialect 하니스로 실행 가능하게 검증*된다.
- **`script/dump_ddl.py`** — `(version, profile→contexts, dialect)` 파라미터화. 라이브 DB 대신
  하니스가 적용한 컨테이너를 dump. 누적 inserts에 버전+context 마커 추가.
- **`.claude/skills/update-ddl/SKILL.md`** — 라이브 덤프 → 하니스 기반 baseline 생성으로 갱신
  (+ 라이브 덤프는 drift 점검으로). 현재 stale한 `chat_quvi/...` 경로도 `web_quvi/...`로 정정.
- **테스트** — `ChangelogApplyIT`(quvi/web_quvi) + `test_liquibase.sh` + `docker-compose.liquibase-it.yml`이
  Purpose:boundary 하니스. baseline 동등성 모드(`liquibase diff`) 추가 예정.

## 5. 의도된 비대칭 / 예외

- **DDL은 버전마다 중복 full 스냅샷, inserts는 한 파일** — 코드만 보면 inserts만 DRY해
  보이지만, DDL은 누적이 불가능한 산출물이라 의도된 비대칭이다(§2.3).
- **`changelog_inserts`의 `md5sum=''`** — 빈 체크섬은 실수가 아니라, Liquibase가 검증 대신
  재계산하게 해 손-생성 inserts의 checksum drift를 우회하는 의도된 트릭(§2.2).
- **마이그레이션 changeset의 `dbms="postgresql"` 단독 게이트** — 일부 데이터 백필은 PG 전용
  이고 비-PG에선 조용히 skip된다. 현재 비-PG 고객사에 chat 데이터가 없어 무해하나, 생기는
  순간 silent data loss 위험 — 별도 fix 대상(이 ADR 범위 밖, §6).

## 6. 개정 / Amendment — baseline 은 repo 에 두지 않고 설치 때 만든다 (2026-10-17)

### 6.1 관측

커밋해 둔 baseline 은 changelog 를 따라가지 못했다. `db/sql/baselines/` 는 v1.12.1 한 벌, `db/sql/{psql,oracle}/`
의 라이브 덤프는 RAN 마킹이 v2.6.9 에서 멈춰 있었고 changelog 는 v2.16.x 였다. 버전마다 다시 뜨는 절차가 없으니
신규 설치가 이걸로 시작하면 그 뒤 changeset 을 거의 다 재생한다 — §3 의 "재생 생략" 이득이 없다. Oracle snapshot
은 23ai 에서 덤프돼 19c 가 거부하는 BOOLEAN 을 들고 있었다. 배포 절차는 이 파일을 읽지 않았다.

### 6.2 결정

- baseline(DDL + FK 사이드카 + changelog_inserts)은 **changelog 재생 없이 설치하는 온프렘 배포가 요청될 때, 그
  설치 버전으로 만든다.** repo·jar 에 두지 않는다.
- 생성은 `script/dump_ddl.py` 가 한다 — 그 버전 스키마가 실린 DB 를 덤프해 gitignore 된
  `build/baselines/v<version>/<profile>/<dialect>/` 에, inserts 는 같은 `v<version>/` 에 쓴다. inserts 를 버전마다
  그 버전의 changelog 로 만들므로 §2.3 의 "truncate 경계 = DDL 버전" 불변식이 생성에서 맞춰진다.
- Oracle 산출물은 생성기가 쓰는 자리에서 19c 정적 gate 를 돌리고, 실패하면 멈춘다.
- `test_liquibase.sh baseline` 은 같은 `build/baselines` 를 읽는다. 없으면 SKIPPED 다.

### 6.3 바뀌는 것

- §2.3 의 디렉토리는 repo 경로가 아니라 생성 산출물의 배치다.
- §2.6 의 "라이브 덤프 = drift 점검" 은 비교할 canonical baseline 이 repo 에 없어져 사라진다.
- Oracle 도 빈 컨테이너에 changelog 를 적용해 덤프할 DB 를 만든다(§7).

## 7. 개정 / Amendment — Oracle 빈 DB 설치는 쓰는 경로다 (2026-12-27)

### 7.1 관측

- 앱은 기동할 때 changelog 를 적용하는 것이 기본값이다. Oracle 빈 스키마에 그대로 기동하면 fresh replay 가 돈다.
  #1481 은 그렇게 설치하다 나온 제보였고, 2026-09-18 에 끝까지 적용되게 고쳤다.
- 2026-11-05 의 MSSQL 수정(#2886)이 `v1.10.0` 에서 이 경로를 다시 깨뜨렸다(#12664). 문서가 "known-red, 실제 배포
  경로가 아니다"라고 적고 있어, 시험이 빨간 것을 아무도 고장으로 읽지 않았다.

### 7.2 결정

- **Oracle 빈 DB 에 changelog 를 끝까지 적용하는 것은 지원하는 설치 경로다.** 빨간색은 고장이고, 고친다. baseline 은
  changelog 를 돌리지 않는 설치(air-gap)의 경로로 그대로 남는다 — 둘은 서로를 대신하지 않는다.
- 배포된 changeset 때문에 멈추면 DL-I15 의 예외로 고친다. #12664 는 배포된 changeset 을 그대로 두고 그 앞에
  Oracle 에서만 도는 확인 단계를 넣었다.
- 한 DBMS 때문에 배포된 changeset 을 고치면 PostgreSQL·Oracle·MSSQL 의 빈 DB 에 모두 적용해 본다.
- MySQL·MariaDB 는 바뀌지 않는다. 빈 DB 에 적용되지 않고, 요청되지 않았다.
- 새 고장은 `install-test.yml` 이 찾는다. 매일 밤 main 의 changelog 를 PostgreSQL·MSSQL·Oracle 의 빈 DB 에 두 번 적용하고,
  실패는 main CI 실패와 같은 길로 알린다. changelog 를 바꾸는 PR 에서는 PostgreSQL·MSSQL 만 돈다(Oracle 은 30~85분이
  걸렸다). 실패하면 체크가 빨갛고 자동 머지가 멈춘다 — main 은 곧바로 배포되므로 머지 뒤에 알면 늦다.

## Appendix

### 관련 산출물 (2026-06-04 구현·검증 완료분)
- `web_quvi/.../v1.0.7/002-...xml` — columnExists 가드 (#615 cross-tracker 회귀 fix). PG 하니스로
  MARK_RAN graceful skip 검증됨.
- `quvi`/`web_quvi` `ChangelogApplyIT`, `docker-compose.liquibase-it.yml`, `script/db_validation/test_liquibase.sh`
  — PostgreSQL에서 quvi(fresh+멱등) / web_quvi(quvi 스냅샷 위, #615) 적용 통과. MySQL에서 위
  validation 버그 발견.

### dialect별 fresh-replay 실증 (2026-06-04)
하니스로 *full changelog fresh-replay* 를 dialect별로 돌린 결과 — 이 자체가 §2.5 검증의 산물:

- **PostgreSQL** — green. quvi(817 rows) / web_quvi(#615 cross-tracker) 통과.
- **MySQL** — red (validation). `columnDataType is required for dropNotNullConstraint on mysql`
  (v1.0.2/005·006, v1.5.2/001). MySQL은 현재 배포 타깃 아님 → fix deferred(§6), 하니스 default(all)에서 제외.
- **Oracle** — red (execution). `ORA-00906: missing left parenthesis` — `CAST(id AS VARCHAR)`
  (v1.10.2/002 backfill; Oracle은 `VARCHAR2(n)` 필요) + 일부 precondition이 `INFORMATION_SCHEMA`
  사용(ORA-00942, Oracle 미보유).
  이때는 Oracle 을 baseline 으로만 설치한다고 보고 고치지 않았다. **그 판단은 사실과 달랐다 — §7.**

### Changelog
- **2026-06-04** — 신규 작성. #615(트래커 간 컬럼 drop 충돌) 디버깅에서 출발해, 멀티 dialect
  검증 하니스 구축 중 MySQL 비호환 발견 → Liquibase 납품 모델 전반(P1·P2·P3)의 결정으로 확장.
- **2026-10-17** — §6 개정: 커밋된 baseline 을 지우고, 설치 요청 때 그 버전으로 만든다.
- **2026-11-20** — §2.1 표의 수동 적용 도구를 `dump_ddl.py`·`baseline-snapshot` skill 로 바로잡았다. 전에 적혀 있던 `generate_liquibase.py` 는 SQL 이 아니라 Liquibase XML 을 내는 일회성 변환기였고 삭제됐다.
- **2026-12-27** — §7 개정: Oracle 빈 DB 설치를 쓰지 않는 경로로 적은 것을 바로잡고, 지원하는 설치 경로로 정한다.
