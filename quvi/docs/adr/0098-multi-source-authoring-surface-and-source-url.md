# 0098. 다중 소스 Universe 의 저작 표면 — 저장은 binding, 지목은 연결, 표시는 접속 URL — Decision Record

> Date: 2026-08-20
> 영향 도메인: semantic_layer(§2 소스 좌표·§9 import·§11 운영자 화면), db_connection(표시 형태),
>   tui(소스를 고르는 화면), federation(agent 비노출 재확인)
> 관계: ADR [0097](0097-binding-alias-retired.md) 이 *"지목이 필요해질 때 `SlImportService` 와 묶어
>   한 번에 정한다"* 며 미뤄 둔 결정을 닫는다 — **supersede 가 아니다.** alias 는 되살리지 않는다.
>   ADR [0087](0087-tenancy-model-universe-over-sources.md) 의 binding 축 위에 서고,
>   ADR [0089](0089-federated-query-agent-authored-per-source-extraction.md) D3 의 *물리 은닉*을 표시 규칙으로 잇는다.

## 1. 맥락 / Context

다중 소스 SL 은 **저장 층만** 랜딩했다. model 은 `universe_source_id` 로 자기 소스를 알고, 유일 제약
둘(논리 `(version_id, name)` · 물리 `(version_id, universe_source_id, table_name)`)이 이름공간을
가르며, import 는 좌표를 version 에서 유도한다. ADR 0097 §5 가 남긴 잔여는 정확히 *저작 표면*이었다 —
*"`soleDbBindingIdForUniverse` 는 소스가 2 개 이상이면 던진다. federation 이 설 때 이 자리에 지목
표면이 들어온다."*

### 1.1 화면이 소스 하나짜리 창으로 좁혀져 있다

`SemanticLayerViewController` 가 `SettingService.resolveDbConnection` 으로 그 Universe 의 DB 소스 중
`findFirst()`(= `universe_source_id` 최소) 하나를 골라 `__SL_DATA__.dbConnectionId` 에 박고,
`ImportTablesDialog.show(versionId, connectionId, …)` 가 평생 그 하나만 본다. 다이얼로그에 소스
선택기가 없으므로 **두 번째 소스의 테이블은 화면에서 도달 불가**하다. 백엔드는 정상이다 —
API 를 직접 부르면 들어온다.

### 1.2 소스를 무시한 물리 대조가 셋

| 자리 | 하는 일 | 다중 소스에서 |
|---|---|---|
| `import-tables-dialog.js` `computeLinkage`/`modelInScope` | version 의 전 model 을 테이블명으로 대조 | 타 소스 model 이 통째 DRIFT 오탐, 동명 테이블은 "연결됨" 오연결 |
| `SchemaSyncService.syncCheck` | version 의 전 model 을 **연결 하나로** introspect | 타 소스 model 의 테이블이 안 잡혀 `getColumns` 가 빈 리스트 → **전 컬럼이 "사라진 컬럼"**. 예외가 아니라 빈 결과라 `error` 칸도 안 채워진다 |
| `SemanticRlsService.resolveDialect` | version 에서 단수형 연결을 물어 dialect 결정 | 소스 2 개면 던진다. model 이 자기 소스를 아는데도 Universe 에 단수형을 묻는다 |

가운데 것이 가장 나쁘다 — 던지지 않고 **정상적인 결과처럼 보인다.**

### 1.3 소스를 사람에게 부를 이름이 없다

`quvi_universe_source.alias` 는 ADR 0097 이 걷었고, `DbConnection` 에는 이름 컬럼이 없다. 남은 것은
접속 좌표 조각들뿐인데 화면들이 그 조각을 제각기 고른다:

| 자리 | 지금 보이는 것 |
|---|---|
| `DbCommand` 목록 | label=`databaseName`, desc=`DBTYPE host:port` — 같은 좌표가 두 줄로 흩어짐 |
| `UniverseCommand.pickDbConnections` | label=`databaseName` — 이름이 겹치는 연결이 여럿이면 고를 수 없다 |
| `UniverseCommand.describeDbSources` | 소스가 1 개면 `databaseName`, **2 개 이상이면 `"2개"`** — 무엇을 묶었는지 원리적으로 안 보인다 |
| `yaja-step-metrics.js` | `db=<숫자>` — 내부 키를 그대로 노출 |

## 2. 결정 / Decision

### D1. 저장은 binding — 확인만 하고 바꾸지 않는다

model 이 자기 소스를 가리키는 값은 `universe_source_id` 다. `db_connection_id` 를 박지 않는다 —
binding 을 가리키면 *"그 Universe 가 안 묶은 소스를 model 이 가리키는"* 상태가 구조적으로 안 생긴다.

### D2. 지목(요청)은 **물리 연결 id** 로 받는다. binding id 를 호출자에게서 받지 않는다

import·introspection 요청은 지금처럼 `connectionId` 를 싣고, 서버가
`version → universeId → 그 Universe 안의 binding` 으로 **유도**한다. 그 Universe 가 안 묶은 연결이면
거부한다.

ADR 0097 §4 가 저울에 올렸던 세 후보(alias / connectionId / binding id) 중 **connectionId** 를 고른다.

### D3. 표시는 **접속 URL 한 줄** — 파생값이고 저장하지 않는다

```
postgresql://10.0.0.5:5432/sales_db
bigquery://analytics_ds
oracle://10.0.0.9:1521/ORCL
duckdb:///data/warehouse.duckdb
```

- **scheme 은 `DbType.name()` 소문자.** `DbType.dialect()`(sqlglot 토큰)를 쓰면 안 된다 —
  DB2·REDSHIFT·DATABRICKS 가 전부 `postgres` 로 뭉개진다. 그것은 실행용 토큰이지 정체가 아니다.
- **빈 칸은 인쇄하지 않고 접는다.** host 없음(위임 transport·BigQuery)→ authority 생략,
  port 없음 → 생략, Oracle 은 SID 를 path 로, 파일 기반은 경로가 database 슬롯이라 그대로 path,
  database 없음 → path 없이 끝. `://null:0/` 이 뜨는 순간 라벨의 신뢰가 끝난다.
- **schema 는 기본적으로 라벨 밖**(상세 줄). **URL 이 둘 이상 겹칠 때만** `?schema=` 를 라벨로
  승격한다 — 중복 해소가 별도 장치가 아니라 라벨 규칙의 일부다.
- **transport(직결/위임)는 URL 에 넣지 않는다.** "어느 DB 냐" 가 아니라 "어떻게 붙느냐" 라 직교 축이다.
- **조합은 서버 한 곳에서** 한다. 프론트가 따로 조립하면 TUI 와 admin 이 같은 소스를 다르게 부른다.
- **실행용 JDBC URL 과 다른 것이다.** `JdbcTemplateResolver.buildJdbcUrl` 이 만드는 것은 드라이버
  문법(`jdbc:oracle:thin:@…`)이고 위임 transport 에는 아예 없다. 표시 URL 을 파싱해 접속 경로로
  되먹이지 않는다.

**alias 는 되살리지 않는다.** 파생 라벨은 identity 를 주장하지 않으므로 ADR 0097 이 든 *"이름이
둘이면 어느 것이 identity 인지 흐려진다"* 가 적용되지 않고, 저장하지 않으므로 rename 이 어긋날
자리도 없다.

### D4. 표시 규칙은 세 부류다

| 부류 | 자리 | 형태 |
|---|---|---|
| **가리킨다** | 고르는 목록, 소속 요약, import 다이얼로그의 소스 배지·테이블 행, model 목록의 소스 표시, 소스 목록 API 응답 | **URL** |
| **고친다** | 접속 편집 화면의 주소·포트·database·schema·SID·계정 칸 | **조각 유지** (헤더에 URL 한 줄 요약) |
| **보여주지 않는다** | agent 프롬프트, federation 적재명, tool 응답 | **없음** |

세 번째는 ADR 0089 D3 의 재확인이다 — 적재명에 소스 한정자를 붙이지 않기로 한 결정이 표시 URL 이
프롬프트로 새면 뒤집힌다.

로그는 화면이 아니다 — URL 과 내부 id 를 **둘 다** 남긴다(사람이 읽고, grep 가 걸리게).

### D5. 화면의 축은 Universe 이고, 물리 대조는 각 model 의 소스에서 한다

- SL 화면은 `universeId` 를 받는다. 그 Universe 가 묶은 소스 전부를 나열하는 소스 목록 API 를 세우고,
  화면이 소스 하나를 골라 박는 코드(`resolveDbConnection` 경유)를 SL 진입에서 뗀다.
- `connectionId` 는 introspection 의 wire 단위로 강등된다 — 물리 접속이 필요한 호출의 인자일 뿐
  화면 상태를 규정하지 않는다.
- §1.2 의 대조 셋은 기준을 **그 model 의 `universe_source_id`** 로 바꾼다. schema-sync 는 요청에서
  `connectionId` 파라미터를 없앤다(호출자가 admin 검증 패널 하나뿐이라 wire 가 닫혀 있다).
- `createModel` 은 유도 대신 **지목**을 받는다 — 소스가 하나면 종전대로 유도하고, 둘 이상인데
  지목이 없으면 거부한다. 받은 지목이 그 version 의 Universe 것인지 서버가 검증한다.

## 3. 근거 / Why

1. **D2 — 유도가 검증보다 강하다.** `semantic_layer.md` 가 이미 못박은 규약이 있다: *binding id 를
   호출자에게서 그대로 받으면 유도가 사라지고, 그것을 잡아 주는 것은 DB 제약도 타입도 아니다.*
   그리고 **테이블 목록을 가져온 키와 저장하는 키가 같아야 한다** — introspection 은 물리 접속이
   필요해 어차피 연결 id 다. 여기서 키를 갈아타면 "A 에서 목록을 읽고 B 좌표로 저장" 이라는 조용한
   오류 부류가 새로 생긴다. 0097 이 이 결정을 미룬 이유("실물 근거가 없다")는 이제 해소됐다 —
   import 화면이 실제로 소스를 지목해야 하는 첫 소비자다.
2. **D3 — 이미 있는 좌표를 조합하는 쪽이 새 이름을 만드는 쪽보다 싸다.** 운영자는 소스를 묶을 때
   그 연결을 접속 좌표로 알아봤다. 새 이름을 요구하면 이름을 관리할 의무가 생기고(0097 이 걷은
   바로 그 비용), 저장하면 stale 이 생긴다. URL 형태를 고른 것은 조각이 흩어져 있으면 같은 정보가
   두 줄로 중복되고 이름이 겹치는 연결을 고를 수 없기 때문이다.
3. **D5 — 조용한 오탐이 던지는 오류보다 비싸다.** §1.2 의 셋 중 둘은 예외로 드러나지만
   schema-sync 는 "사라진 컬럼" 목록으로 위장한다. 축을 맞추지 않고 화면만 고치면 이 부류가 남는다.
4. **화면을 먼저 고치지 않으면 저장 층의 다중 소스가 관측되지 않는다.** 지금은 두 번째 소스를
   묶어도 그 사실이 어느 화면에도 나타나지 않는다 — `/universe` 는 `"2개"` 라고만 말한다.

## 4. 함의 / Consequences

- **`db_connection.md`** — DbConnection 을 *가리키는* 표시는 접속 좌표 전체를 한 줄로 보이고, 그
  표시는 파생값이며 접속 경로로 되먹이지 않는다(D3). 편집 화면만 조각으로 남는다(D4).
- **`semantic_layer.md`** — §2 소스 좌표에 *지목은 물리 연결, 저장은 binding* 을 명시. §9 의 model
  drift 판정은 **같은 소스의 model** 로 먼저 한정한다(종전 규칙인 schema/catalog 일치는 소스를
  가르지 못한다). §11 운영자 화면의 축은 Universe.
- **`tui.md`** — 소스를 고르는 화면과 Universe 의 소속 요약은 URL 로 보인다. 소스가 여럿이면 개수가
  아니라 목록이다.
- **`federation.md`** — 변경 없음. D4 세 번째 부류가 I7 물리 은닉의 재확인이다.
- **`sl_version.md`** — 변경 없음. `universe_source_id` 는 버전 축에 들어가지 않는다.
- 스키마 변경 없음 — 이 결정은 컬럼을 늘리지도 줄이지도 않는다.

## 5. 의도된 비대칭 / 예외

- **URL 이 둘이다.** 표시용과 실행용(`buildJdbcUrl`)이 따로 있고 문법도 다르다. 하나로 합치면
  위임 transport 에서 *존재하지 않는 접속 URL* 을 접속 정보처럼 보여주게 된다.
- **편집 화면만 조각으로 남는다.** 다른 자리가 전부 URL 인데 거기만 필드가 흩어져 있는 것은
  결함이 아니다 — 고칠 칸을 찾아야 하는 화면이라 조각이 단위다.
- **화면은 Universe 단위인데 요청은 소스 단위다.** import 다이얼로그는 선택을 소스별로 갈라
  여러 번 호출한다. 요청을 Universe 단위로 묶지 않는 이유는 D2 의 유도 규약을 요청마다 세우기
  위해서다.
- **같은 소스가 화면엔 보이고 agent 엔 안 보인다**(D4). 운영자에게 소스를 감추면 무엇을 편집하는지
  모르고, agent 에게 드러내면 물리 구성이 프롬프트로 샌다.

## Appendix

### Changelog
- **2026-08-20** — 신규 작성. ADR 0097 이 미뤄 둔 지목 표면 결정을 닫고(D2), 표시 형태(D3·D4)와
  화면 축(D5)을 함께 정한다.
