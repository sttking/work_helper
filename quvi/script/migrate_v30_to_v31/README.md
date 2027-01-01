# v3.0 설치본 → v3.1 이행 (Trace 이식)

v3.0 DB 에 v3.1 changelog 를 돌려 올리지 않는다 — v3.1 을 빈 DB 에 새로 설치하고, 옮길 것만 옮긴다.
결정과 이유는 ADR `t5k9yq`, 규칙은 `docs/spec/data_layer.md` 의 DL-I21.

## 옮기는 것과 방법

| 대상 | 방법 |
|---|---|
| Code Mapping | v3.0 의 JSON 내보내기 → v3.1 가져오기. v3.1 에서 Universe 와 Semantic Layer Version 을 정해 두고 가져온다. 수집된 자동값은 내보내지 않으니 가져온 뒤 수집 쿼리로 다시 모은다 |
| Test Case | v3.0 Agent Test 의 csv 내보내기 → v3.1 Test Case 가져오기 |
| Trace | 이 디렉토리의 SQL |
| Semantic Layer | v3.0 에서 내보낸 파일을 **참고용으로만** 보관한다. v3.1 에서는 가져온 Test Case 로 agent 가 다시 만든다 |
| Column Label | `quvi_column_label` 표를 DB 도구로 **참고용으로만** 덤프해 둔다 |

옮기지 않는 것: 채팅 이력, DB 연결·설정(v3.1 에서 다시 입력), MCP 서버, 사용자 계정, Test Run 기록, NL2SQL 결과 행.

### Test Case 파일의 두 한계 — 고치지 않고 손으로 건넌다

v3.0 파일에 없는 것을 v3.1 가져오기가 만들어 낼 수 없으니, 코드로 고칠 일이 아니라 건너는 순서의 일이다.

- **케이스별 비교 옵션·한도는 따라오지 않는다.** 파일에는 질문과 Gold SQL 만 있다. 가져온 케이스는 "전역 설정을 따름"
  으로 저장된다. 모든 케이스가 같은 값을 써야 한다면 v3.1 가져오기 폼의 결과 비교 값으로 한꺼번에 준다(셀이 비어 있을
  때만 적용된다). 케이스마다 달랐다면 v3.0 에서 어느 케이스가 어떤 값이었는지 적어 두었다가 가져온 뒤 그 케이스만 고친다.
- **RLS 프로필이 붙은 케이스가 있으면** v3.0 이 내보내기 파일에 `rls` 열을 덧붙이는데, v3.1 은 앞 두 열 뒤의 이름 없는
  열을 후속 turn 의 (질문, Gold SQL) 쌍으로 읽어 그 행을 거절한다("후속 턴의 질문 또는 goldSql이 비어있습니다."). 가져오기
  전에 파일에서 그 열을 지운다. 그 프로필의 내용은 옮겨지지 않는다 — v3.1 에서는 같은 일을 Test Profile 이 하니, v3.1 에서
  Test Profile 을 새로 만들고, 같은 이름이면 열 이름을 `testProfile` 로 고쳐 가져오고, 이름이 다르면 가져온 뒤 케이스에서 고른다.

### 사용자 계정

계정은 옮기지 않는다(ADR). v3.1 에서는 Access Admin 이 계정을 직접 만들거나 명단 시트로 한꺼번에 올리고, 또는 Signup Code 를
발급해 가입시킨다(`app.signup.enabled` 가 켜져 있어야 한다). 역할과 계정이 설 Universe 는 만들 때 정한다 — v3.0 의 등급은 따라오지
않는다.

## Trace 순서

1. v3.1 을 빈 DB 에 설치하고 Universe 를 만든다. 그 Universe 의 id 를 적어 둔다.
2. v3.1 DB 에서 `00_create_staging.sql`(SQL Server 는 `mssql/00_create_staging.sql`) — v3.0 표와 같은 열의 `stg_v30_*` 표를 만든다.
3. v3.0 DB 의 `quvi_session`·`quvi_workflow`·`quvi_node`·`quvi_generation`·`quvi_text_store` 를 각각 `stg_v30_*` 로
   복사한다(DBMS 의 표 복사 도구로, 열 이름 그대로). `stg_v30_universe` 에 2 의 id 를 한 줄 넣는다.
4. `20_verify_trace.sql`(SQL Server 는 `mssql/` 의 것) 의 앞 여섯 줄 — 첫 줄은 1, 나머지는 0 이어야 한다.
5. `10_transfer_trace.sql` — 다시 돌려도 이미 있는 행은 건너뛴다.
6. `20_verify_trace.sql` 전체 — `text_rows_without_owner` 만 0 이 아니어도 된다(주인 없는 옛 text 를 일부러 안 옮긴다).
7. v3.1 의 Trace 화면에서 옮긴 turn 이 보이는지 본다. 그 뒤 `90_drop_staging.sql`.

## DBMS 별로 다른 두 곳

표준 SQL 로만 적었으나 두 곳은 DBMS 가 갈린다.

- **SQL Server** 는 `TIMESTAMP` 가 시각이 아니라 행 버전이고 `LENGTH` 가 없다 — `00`·`20` 대신 `mssql/00_create_staging.sql`·
  `mssql/20_verify_trace.sql` 을 쓴다. `10`·`90` 은 그대로다.
- **MySQL** 의 `LENGTH` 는 글자가 아니라 바이트를 센다 — 한글 id 는 255 자 안이어도 `20` 의 앞 점검이 0 이 아닐 수 있다. 그때는 그 id 만
  글자 수로 따로 센다.

## 확인한 것과 못 한 것

- 확인함 — PostgreSQL 에서 만든 행으로: 건수, 주인 없는 text 건너뜀, 모든 turn 의 Universe, 두 번째 실행이 아무것도 더하지 않음,
  255 자를 넘는 id 를 사전 점검이 잡음. 이 점검은 이제 `ChangelogApplyIT#v30TraceTransfer_runsOnThisDialect` 로 남아
  `script/db_validation/test_liquibase.sh` 가 PostgreSQL·MySQL·Oracle·SQL Server 에서 같은 행 수와 같은 검증 값을 묻는다.
  PostgreSQL 에서는 통과했고, 나머지 셋의 결과는 그 스크립트를 돌린 뒤의 몫이다.
- 코드로 읽어 확인함 — v3.0 의 Workflow·Session 상태값은 v3.1 의 부분집합이고, v3.1 이 늘린 `quvi_workflow`·`quvi_session` 열은
  모두 null 을 받는 형이며 읽는 쪽 조회도 `= TRUE` 처럼 null 을 거른다. 화면이 실제로 여는지는 아래 못 한 것에 있다.
- 못 함 — 데이터가 든 실제 v3.0 DB 사본으로 돌리는 것, 이식한 turn 을 v3.1 Trace 화면에서 여는 것, Code Mapping·Test Case 를
  사본에서 가져오는 것. 사본은 사람이 구해야 한다.
