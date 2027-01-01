# 0046. SQL 결과 캐리어 표현형 — 소스 타입 충실 기록 + custom wire 하드 컷오버 — Decision Record

⚠️ **Partially superseded by ADR [0173](0173-nl2sql-response-lists-every-sql-and-has-no-representative.md)** (2026-09-26) — 결정 E 의 sunset 을 집행했다: `/nl2sql` 응답과 결과 page 도 column header + 행 배열이다. 나머지 결정은 유효하다.

> Date: 2026-07-13
> 영향 도메인: nl2sql_runtime, custom_api, federation
> 선행: ADR [0039](0039-sql-result-carrier-header-row-array.md) (결정 A/B — 유효. 이 ADR 이 대체하지 않는다)

## 1. 맥락 / Context

ADR 0039 는 SQL 결과 캐리어를 **header+row-array** 로 정하고(결정 A), Arrow 를 federation 적재
경계로 국한·유보했다(결정 B). 그러나 두 가지를 열어둔 채 닫았다:

- **표현형 — 헤더의 "타입"이 무엇인지 정의하지 않았다.** 0039 는 "컬럼명·타입을 결과 본문과 분리해
  1회 factoring한 헤더"라고만 했다. 어떤 타입 어휘인지는 미정.
- **custom wire(Q1) 노출** — "방향만 결정(캐리어 정합 + federation/streaming/validate 배제 해소),
  실행은 외부 계약 변경이라 customer 조율까지 유보" (0039 §4 custom_api).

구현 계획을 세우며 이 둘이 **같은 결정**임이 드러났다 — 캐리어 타입이 무엇이냐가 곧 wire 가 실어야
할 타입이 무엇이냐이기 때문이다. 함께 닫는다.

핵심 발견:

- **물리 타입 비슷한 것이 이미 있으나 캐리어가 원하는 물건이 아니다.** `FederationSlice.Column`
  의 `duckDbType` 은 소스 타입이 아니라 **DuckDB substrate 적재용 conformance 결과**이며
  (`TypeConformanceMapper` javadoc), 비교 의미 보존(I2)을 위해 **소스 정보를 의도적으로 흘린다** —
  scale=0 decimal → `BIGINT`/`HUGEINT`(소스가 `NUMERIC(10,0)` 였는지 `BIGINT` 였는지 구분 소멸),
  Oracle 미지정 `NUMBER` → `HUGEINT`, precision > 38 → 38 clamp, `CHAR`/`CLOB`/알 수 없는 모든 타입
  → `VARCHAR`. 어휘도 DuckDB 방언(`HUGEINT`·`TIMETZ`·`TIMESTAMPTZ`).
- **`ColumnMetadata.type` 도 물리 타입이 아니다** — LLM/SL/캐시가 채우는 **display 타입**이고
  (`ColumnLabel.displayType`, 프롬프트가 `integer|number|varchar|date|datetime|boolean` 6개로 닫음,
  "not just the DB column type" 명시), post-execution 에 채워진다.
- **일반 실행 경로에는 물리 타입이 아예 없다** — `SqlExecutor.convertResultSetToList` 는
  `ResultSetMetaData` 를 읽고도 컬럼명만 꺼내고 타입을 버린다. 타입원이 손에 있는데 쓰지 않는다.
- custom wire 하위호환(기존 `data` 병행 노출)을 검토하니, legacy 경로는 타입 헤더가 없어
  **정밀도 이득도 federation/streaming/validate 자격 해소도 0** 이다 — 병행 노출은 "이득이 없는
  경로"를 영속화한다.

## 2. 결정 / Decision

**결정 C — 캐리어 타입 = 소스 result-set metadata 의 충실한 기록. `duckDbType` 은 여기서 파생된다.**

캐리어 헤더는 소스가 말한 타입을 **정확 토큰 enum + precision/scale** 로 기록한다.

```java
record ColumnHeader(String name, ColumnType type, Integer precision, Integer scale) {}
// precision/scale 은 DECIMAL 전용 (그 외 null)
enum ColumnType { BOOLEAN, TINYINT, SMALLINT, INTEGER, BIGINT, DECIMAL, REAL, DOUBLE,
                  CHAR, VARCHAR, CLOB, BINARY, BLOB,
                  DATE, TIME, TIME_TZ, TIMESTAMP, TIMESTAMP_TZ, OTHER }
```

3 transport 가 각자 이 어휘로 매핑해 들어온다 — JDBC 는 `java.sql.Types` 코드에서, BigQuery 는
`StandardSQLTypeName` 에서, custom 은 wire 의 타입 필드에서. **`TypeConformanceMapper` 는 목적·출력·
lossy 규칙을 그대로 유지하되 입력만 바뀐다** — `ResultSetMetaData` 직접 → 캐리어 헤더:

```
result-set metadata ──→ 캐리어 헤더 (소스 타입, 충실)
                              └─→ TypeConformanceMapper ──→ duckDbType (적재용, 의도적 lossy)
                                        (federation 안에서만)
```

> **정정 (2026-07-14)**: 초판은 위 파생을 "federation **ingest** 에서만"이라 적었다. 좁혔다 —
> `duckDbType` 은 적재(CREATE TABLE / CAST) 외에 **prequery·semi-join 리터럴의 타입 kind**
> (`FederationQueryExecutor.kindFromDuckDbType`)로도 쓰이고, 그 kind 는 engine planner 를 거쳐
> **소스 DB scan SQL 에 리터럴로 렌더링**된다(`federation.md` I9). 즉 파생 지점은 federation
> *안*의 두 곳이다. 캐리어→duckDbType 파생 관계 자체는 불변.

**결정 D — custom API wire(Variant A + B) = header+row-array. 하드 컷오버.** 0039 §4 의 유보를
해제한다. tolerant reader(기존 `data` 병행 수용)를 두지 않는다. gateway 는 고객사 자산이므로
**quvi 와 동시 배포**하며, `reference/if_agent` 도 같이 올린다. `DECIMAL`/시각 타입은 **문자열로
싣고 헤더 타입을 보고 ingest 에서 복원**한다(§3-(2)).

> **정정 (2026-07-15)**: 결정 D 의 하드 컷오버(tolerant reader 금지)는 **실행·plan 응답(`/sql`·
> `/explain`)에 적용** 된다. introspection 은 결정 F 로 REST `/schema` 엔드포인트로 분리되며, 그
> 응답은 캐리어를 canonical 로 하되 **v3.0 배포 gateway 의 레거시 `{success, message, data}` 포맷을
> 격리된 단일 어댑터 클래스로 한시 수용** 한다(레거시 sunset 시 클래스·호출부 삭제). 이는 tolerant
> reader 금지의 예외이나 §3-(4)의 취지("이득 0 인 병행 경로의 영속화 방지")를 깨지 않는다 — 수용
> 대상이 *영속* 이 아니라 이미 배포된 v3.0 고객사를 위한 *격리된 sunset 대상* 이고, 제거가 결정 E 의
> 격리 패턴대로 클래스·호출부 삭제로 끝나기 때문이다. `/sql`·`/explain` 은 신규 계약이라 레거시가 없다.

> **정정 (2026-07-28)**: `columns[].type` 의 수용 형태를 두 축으로 넓힌다. 하드 컷오버(캐리어 *구조*
> 단일)는 그대로이고, 넓히는 것은 *타입 필드의 표현형* 뿐이다.
> - **`java.sql.Types` 숫자 코드(`93`, `-9`)를 정식 수용한다 — 영구.** JDBC gateway 는
>   `ResultSetMetaData.getColumnType()` 이 이미 손에 있고, 그것을 토큰으로 옮기는 매핑표를 gateway 마다
>   다시 구현하는 것이 곧 오분류원이다(그 표는 quvi 안에 `ColumnType.fromJdbc` 로 이미 있다). 숫자 코드
>   수용은 tolerant reader 가 아니라 **같은 어휘의 두 번째 표기법**이다 — 해석은 JDBC 직결 경로와 동일한
>   함수 하나로 수렴하며, 병행 *경로* 가 늘지 않는다. 따라서 §3-(4)("이득 0 인 병행 경로의 영속화 방지")에
>   걸리지 않는다.
> - **벤더 원문 타입명(`VARCHAR2`, Oracle `DATE`)은 `db_type=ORACLE` 한정 한시 수용 — sunset 대상.**
>   이는 진짜 tolerant reader 이며 결정 D 의 예외다. 2026-07-15 정정과 같은 격리 패턴을 쓴다:
>   벤더 지식 전부가 `CustomWireTypeResolver` 한 클래스의 private 표 두 개(`VENDOR_PRIORITY_TOKENS`,
>   `VENDOR_TYPES`)에 갇히고, **sunset = 그 표와 `resolve` 의 2·4단계 삭제**로 끝난다. `ColumnType` /
>   `SqlResult` / `reviveValue` 는 벤더 어휘를 모른다(결정 C 의 "소스 네이티브 타입 문자열 운반을 버린다"는
>   판단은 유지 — 벤더 문자열은 캐리어에 실리지 않고 경계에서 소진된다).
>   **sunset 조건**: 해당 고객사 gateway 가 (1) 표준 토큰 또는 (2) 숫자 코드로 전환 배포되면 제거한다.
> - **`java.sql.Types` 상수 *이름* 문자열도 정식 수용한다 — 영구.** `2014` 는 받으면서 그 상수의 이름
>   `"TIMESTAMP_WITH_TIMEZONE"` 은 버리는 비대칭이 있었다. §4.0 의 19개 토큰이 **JDBC 표준이 아니라
>   우리 목록**이라는 사실(17개는 철자가 같지만 `TIME_TZ`/`TIMESTAMP_TZ` 는 줄인 이름이고,
>   `NUMERIC`/`FLOAT`/`NCHAR` 등은 접어서 뺐다) 때문에 **gateway 가 성실하게 표준을 따를수록 깨지는**
>   구조였다. 이름은 숫자와 같은 신호의 다른 표기법이므로 tolerant reader 가 아니다 — 이름을 코드로
>   바꾼 뒤 해석은 `fromJdbc` 한 함수로 수렴하며, 이름↔코드 표는 **`java.sql.Types` 를 리플렉션으로
>   읽어** 만든다(손으로 옮겨적은 사본이 없으므로 두 표기법이 어긋날 방법이 없다 — 테스트가 전량
>   대조로 잠근다). **가이드에도 정식 허용으로 적는다** — 코드는 받으면서 문서로는 금지하면 gateway 는
>   여전히 "JDBC 이름 → 우리 토큰" 변환표를 자기 쪽에 구현하게 되고, 그 사본이 곧 오분류원이다.
>   금지해서 얻는 것이 없다: 벤더 원문명과 달리 이 어휘는 표준이라 dialect 별로 번식하지 않는다.
> - **판정 순서가 계약의 일부다** (최종 순서는 아래 정정 2 참조 — 어휘 선언이 순서를 가른다).
>   어느 어휘에서든 **숫자 코드가 최우선이고 벤더표를 타지 않는다** — `Types.DATE`(91)는 어느 벤더든
>   진짜 날짜-only 이므로 Oracle 연결에서 `TIMESTAMP` 로 승격하면 *오히려 틀린다*. 문자열 `"DATE"`
>   승격(Oracle 에 날짜-only 타입이 없어 오탐 불가)과 숫자 `91` 은 서로 다른 신호다.
> - **값(시각 문자열)의 공백 구분자 수용**은 벤더 문제가 아니라 형식 문제라 dialect 분기를 두지 않는다.

> **정정 2 (2026-07-28) — 벤더 표를 9벌로 넓히고, 못 가르는 충돌은 `meta.typeVocabulary` 로 넘긴다.**
> 위 정정은 Oracle 표 하나만 두고 "다른 dialect 는 실측 불가라 만들지 않는다"고 적었다. 그 판단을 뒤집는다.
> - **표는 사람이 옮겨적지 않는다 — 드라이버에서 기계 추출한다.** quvi 가 번들하는 JDBC 드라이버
>   (ojdbc11 · postgresql · mysql-connector-j · mssql-jdbc) 안에는 벤더 타입명↔`java.sql.Types` 표가
>   이미 있고, 그게 드라이버가 `getColumnType()` 에서 쓰는 바로 그 표다. 그 표를 리플렉션으로 추출해
>   옮겼다(추출용 스크립트는 1회성이라 남기지 않았다 — 재추출 방법은 `CustomWireTypeResolver` javadoc). "실측 불가"의 전제가 틀렸다 — DB 인스턴스가 아니라 **드라이버가** 정본이었다.
>   그래서 이 매핑은 추측이 아니라 **JDBC 직결 경로와 정의상 일치**한다. 드라이버가 없는
>   DB2/SNOWFLAKE/DATABRICKS/REDSHIFT 만
>   문서 기반이고, 그 표에 미검증이라고 적었다.
> - **표로는 못 푸는 잔여가 있다 — 어휘 충돌.** MSSQL `TIMESTAMP`(=rowversion, 드라이버도 `BINARY` 로
>   보고) · BigQuery/Databricks `TIMESTAMP`(=instant) · MySQL `BLOB` · Snowflake `REAL` 은 캐리어 토큰과
>   **철자가 같고 뜻이 다르다.** 충돌이 *dialect 간*이 아니라 *어휘 간*이라 `db_type` 을 알아도 안 갈린다 —
>   같은 연결에서 같은 글자가 두 뜻을 가진다. 그래서 **gateway 가 어느 어휘를 썼는지 밝히게 한다**:
>   응답 `meta.typeVocabulary` = `carrier` | `native` (이미 있던 빈 슬롯을 쓴다).
>   - 초안은 `carrier`/`jdbc`/`native` 셋이었으나 **앞의 둘을 합쳤다.** 캐리어 토큰 19개 중 17개가
>     `Types` 상수와 철자가 같고 겹치는 모든 이름에서 두 표가 같은 답을 내므로, 550개 조합을 대조해도
>     판정이 갈리는 입력이 0건이었다 — 값만 둘이고 하는 일은 하나였다. 실제로 판정을 바꾸는 선언은
>     `native` 하나뿐이다(`carrier` 는 벤더 fallback 과 Oracle `DATE` 승격을 끄는 의미가 남는다).
>     `jdbc` 는 동의어로 받는다 — AUTO 로 흘리면 선언 의도와 다르게 벤더 fallback 이 살아난다.
>   - 선언이 없으면 **캐리어 해석 우선**(종전 동작 유지) — 모르는 상태에서 벤더 해석으로 넘어가면 계약을
>     지킨 gateway 를 깨뜨린다. 관용은 *모호하지 않을 때만* 허용된다.
>   - Oracle `DATE` 만 선언 없이도 승격한다. Oracle 에 날짜-only 타입이 **아예 없어** 두 해석이 충돌할 수
>     없어서다. "승격해도 되는가"의 기준은 벤더가 아니라 **오탐 가능성이 0인가**다.
>   - 모호할 때 정밀도는 **넓은 쪽**(MySQL `FLOAT` → `DOUBLE`). 좁게 잡으면 적재에서 소실되지만 넓게
>     잡으면 무해하다 — 비대칭한 손실이라 기본값도 비대칭이어야 한다.
> - **숫자 코드는 어휘와 무관하게 최우선**이다. 이 전체 문제의 근본 회피책이 "숫자를 보내라"인 이유 —
>   숫자에는 어휘가 없다.
> - **최종 판정 순서** (위 정정의 순서를 대체한다):
>   - 공통: ① 숫자 코드
>   - `native` 선언: ② 벤더 표 → ③ 캐리어 토큰 → ④ JDBC 상수 이름
>   - `carrier` 선언: ② 캐리어 토큰 → ③ JDBC 상수 이름 (벤더 표를 **보지 않는다**)
>   - 선언 없음(AUTO): ② 벤더 우선 토큰(Oracle `DATE` 뿐) → ③ 캐리어 토큰 → ④ JDBC 상수 이름 →
>     ⑤ 벤더 표
>   - AUTO 에서 JDBC 이름이 벤더 표보다 앞인 이유는 정밀도 안전성이다(MySQL `FLOAT` → `DOUBLE`).
>     초판 정정은 `ROWID` 를 근거로 반대 순서를 적었으나, 그 항목이 드라이버 값(`OTHER`)으로 교체되면서
>     근거 자체가 사라졌다.

**결정 E — legacy `List<Map>` 은 `/nl2sql` 응답 wire 하나에만 남고, 단일 어댑터 클래스에 가둔다.**
engine(fstring) 핸드오프·spill store·custom wire·내부 소비처는 **전부** 캐리어로 이행한다. 응답
wire 의 legacy 유지는 한시적이며, 되접기 지점은 어댑터 하나(호출부 2곳: 응답 build · LRO 페이지
read-back)로 강제하고 property 테스트로 잠근다. `ColumnMetadata` 는 캐리어가 아니라 **응답 조립
산물**로 남으며, `physicalType` 을 additive 로 노출한다.

**결정 F (2026-07-15 추가) — Variant A custom API = 기능별 3 엔드포인트.** 고객사 최종 협의로
SQL 실행·plan 조회·스키마 introspection 을 base URL 뒤 `/sql`·`/explain`·`/schema` 세 경로로 분리한다.
`DbConnection.host` 는 base 이며 quvi 가 기능별 suffix 를 붙인다. 종전 단일 POST 엔드포인트(introspection
도 같은 SQL-over-HTTP 로 태우던 모델)를 대체한다.

- `POST {base}/sql` — 실행. `{sql, …}` → 캐리어. (결정 D 그대로.)
- `POST {base}/explain` — plan. `{explain, …}` → 캐리어(rows = dialect-native EXPLAIN). 결정 G.
- `GET {base}/schema/tables` · `GET {base}/schema/table/{tableName}` — introspection(REST, dialect
  는 gateway 내부 고정). 응답 캐리어 canonical + v3.0 레거시 격리 수용(결정 D 정정).

(근거: 세 기능이 요청 형태가 다르다 — 실행/plan 은 POST + SQL string, introspection 은 GET REST +
경로 파라미터. 이를 한 엔드포인트에 겸치면 gateway 구현자가 body 로 mode 분기를 해야 하고, introspection
은 dialect SQL 을 quvi 가 만들어 보내야 해 gateway 가 카탈로그 rewrite 부담을 진다. 엔드포인트를 나누면
introspection 의 dialect 를 gateway 안에 고정할 수 있어 계약이 단순해진다 — v3.0 SQL Proxy 가 이미 그
형태였고, 최종 협의는 그 REST 형태를 유지하되 `/sql`·`/explain` 을 나란히 세운 것이다.)

**결정 G (2026-07-15 추가) — plan 조회 전용 `/explain` 엔드포인트.** predict-timeout / yaja execute 가
CUSTOM transport 에서도 plan_rows 를 얻도록 `POST {base}/explain` 을 신설한다. plan 을 뽑을 SQL 은
`explain` 필드(`sql` 이 아님)로 싣고, gateway 는 자기 dialect 의 EXPLAIN 을 캐리어로 반환한다(rows =
dialect-native plan; Oracle plan_table 투영 / PostgreSQL `EXPLAIN (FORMAT JSON)` 텍스트). 종전 CUSTOM 은
explain 경로가 없어 predict-timeout 이 JDBC 전용이었다 — 이 결정이 그 배제를 해소한다(custom_api.md I7).

**버린 것:**
- **conformance 어휘(`duckDbType`) 를 캐리어 타입으로 재사용** — 값 재사용은 편하나 캐리어가 소스를
  기록하지 못하게 된다(§1 의 lossy 목록). 목적이 다른 둘을 한 필드로 겸하면 *기록* 쪽이 진다.
- **소스 네이티브 타입 문자열 운반** (`ResultSetMetaData.getColumnTypeName()` — `"NUMBER"`,
  `"VARCHAR2"`, `"jsonb"`) — 필요로 하는 소비처가 없고, 소비처가 그 문자열을 해석하려 드는 순간
  벤더 분기가 생긴다(ADR [0004](0004-vendor-neutral-db-portability.md)). `ColumnType.OTHER` 로 충분.
- **custom wire tolerant reader / 병행 노출** — §1 마지막 항목. 이득 0 인 경로의 영속화.
- **`ColumnMetadata` 를 캐리어 헤더로 겸용** — display 타입·label 은 post-execution 산물이라 ingest
  시점에 존재할 수 없다.
- **`/nl2sql` 응답 wire 즉시 전환** — 파트너 계약이라 이번엔 안 한다(§5 비대칭).

## 3. 근거 / Why

**(1) 타입의 목적이 둘이고, 하나로 겸하면 기록이 진다.** *기록*(소스가 무엇이라 했나 — 정밀도 보존·
값 복원·0행 스키마)과 *적재*(DuckDB 에 실을 때 비교 의미를 보존하려면 무엇으로 접어야 하나)는 다른
질문이다. 후자는 본질적으로 lossy 하고 그래야 한다(HUGEINT clamp 는 버그가 아니라 substrate 제약의
정직한 반영). 캐리어가 후자를 들면 전자를 영영 못 한다 — 반대로 전자를 들면 후자는 순수 함수로
파생된다. 그래서 **기록을 캐리어에 두고 적재를 파생으로 내린다.**

> **정정 (2026-07-14)**: 초판은 여기에 "부수 효과: BigQuery `BIGNUMERIC` 이 캐리어에 `DECIMAL(76,38)`
> 로 보존되고 38 clamp 는 적재 시점으로 내려간다"고 적었다. **틀렸다.** 현행
> `fromBigQueryStandardType("BIGNUMERIC") → DECIMAL(38,9)` 는 clamp 가 아니라 **의도적 타협**(정수부
> 예산 확보)이다. 매퍼를 그대로 두고 `fromCarrier(DECIMAL, 76, 38)` 를 먹이면
> `decimalType` 이 `p=min(76,38)=38`, `s=38` → **`DECIMAL(38,38)`**(정수부 0자리)를 내어 정수부가 있는
> 모든 BIGNUMERIC 이 적재 CAST 에서 깨진다. 캐리어가 소스 타입을 충실히 기록하는 것은 유효하나,
> **`decimalType` 에 명시적 precision 예산 규칙이 필요하다**(구현 항목 — 계획서 참조). 이 결정의
> 근거를 바꾸지는 않는다.

**(2) 정밀도를 구하는 건 헤더 *단독*이 아니라 헤더 + 인코딩 규칙이다.** JSON 에는 decimal 이 없다.
`amount` 를 JSON number 로 실으면 받는 쪽이 double 로 파싱해 정밀도가 날아가고(= 현행 custom 결함
그대로), gateway 가 JS 면 직렬화 전에 이미 깨진다. 따라서 wire 는 `DECIMAL`·시각 타입을 **문자열로
싣고, 헤더 타입을 보고 `BigDecimal`/`Timestamp` 로 복원**한다. 헤더가 없으면 `"1234567.89"` 가
문자열 컬럼인지 깨진 decimal 인지 구분할 방법이 없다 — **헤더가 정밀도를 구하는 메커니즘이 정확히
이 복원이다.** 헤더만 달고 인코딩 규칙을 안 정하면 정밀도는 그대로 잃는다.

**(3) 타입은 정확 토큰 enum 이어야 한다.** `"DECIMAL(18,2)"` 같은 문자열로 담으면 `TypeConformanceMapper`
가 그걸 다시 파싱해야 하고, 그건 그 클래스 javadoc 이 **금지 패턴으로 못박은 substring 매칭**
(ADR 0005 부록 A prior-art 가 범한 `contains("INT")` → `POINT`/`MINT` 오분류)을 되살리는 것이다.

**(4) 하드 컷오버 — 병행 노출은 안 고쳐지는 배포를 만든다.** legacy `data` 경로에는 타입 헤더가
없으므로 그 경로로 들어온 결과는 정밀도도 잃고 federation/streaming/validate 자격도 못 얻는다.
병행 수용은 "고쳐지지 않는 배포"를 무기한 유지하는 선택이며, 그 배포에서 이 ADR 의 값이 0 이다.
gateway 가 고객사 자산이라 **동시 배포가 가능**하다는 점이 하드 컷오버를 실행 가능하게 만든다.

**(5) 되접기 지점이 늘면 캐리어 이득은 그 자리에서 소멸한다.** 캐리어 결정 당시의 경고 그대로다 — "어디서도
`List<Map>` 로 재물질화하면 상류 형태 이득은 그 자리에서 사라진다". 그래서 legacy 를 **한 클래스**에
가두고, 그 클래스가 유일한 재물질화 지점임을 property 테스트로 강제한다. 나중에 `/nl2sql` wire 를
올릴 때 **그 클래스와 호출부 2곳을 지우는 것으로 제거가 끝나게** 하는 것이 이 격리의 목적이다.

## 4. 함의 / Consequences

- **`custom_api.md`** — §4.A / §4.B wire contract 의 `data: List<Map<string,object>>` 를
  `columns`(header) + `rows`(positional array) 로 개정. **인코딩 규칙**(DECIMAL·시각 = 문자열,
  BLOB = base64, null 자리 유지, 0행이어도 columns 생존) 명문화. §7 Open questions 의 "columns+types
  헤더 노출 (방향 결정 / 실행 유보)" 항목은 이 ADR 로 해소 → Resolved.
  ⚠️ **spec 이 코드보다 앞선다** — 구현(계획서 Phase 3)까지 코드는 이 wire 를 말하지 않는다.
  gateway 구현자는 이 wire 를 싣는 quvi 릴리스와 **동시 배포**해야 한다.
  - **(2026-07-15 추가)** 결정 F/G 로 §4.A 를 3 엔드포인트(`/sql`·`/explain`·`/schema`)로 재구성.
    I4 를 "SQL payload 는 지정 필드(`sql`/`explain`) string, introspection 은 REST"로 정련.
    I7 의 CUSTOM 수집 경로를 `/schema`(메타)+`/explain`(plan_rows)으로 갱신. §5 에 `/schema` 레거시
    수용 비대칭 추가. gateway guide 도 3 엔드포인트로 동반 개정.
- **`federation.md`** — I1(result-set metadata = 1차 타입원)·I2(무손실)·I4(적재 타입 변환
  규칙 소유)는 **불변**. 다만 그 타입원이 이제 **캐리어 헤더를 경유**하고, DuckDB 타입은 캐리어에서
  파생된다는 것을 §6/Appendix 에 반영. `TypeConformanceMapper` 의 lossy 규칙은 federation 안에 머문다.
- **`nl2sql_runtime.md`** — I9(명시 컬럼·타입 헤더, keySet 재구성 금지, 0행 스키마 보존)는 표현형과
  무관하게 **그대로 유효**. 응답 wire 가 legacy `List<Map>` 을 한시 유지하는 것은 §5 의 의도된
  비대칭으로 기록.
- **파트너 안내문** — `type`(display) 과 신규
  `physicalType`(소스 타입) 의 구분을 명시해야 한다. 값 파싱은 `physicalType` 을 봐야 한다.
- **engine** — fstring 핸드오프가 row-major JSON → header+rows 로 바뀐다. engine 은 subtree 이고
  quvi 가 유일한 클라이언트라 lockstep 변경이 가능하며, quvi integration test(실제 engine 컨테이너
  HTTP)가 계약 회귀를 잡는다.

## 5. 의도된 비대칭 / 예외

- **custom wire 는 하드 컷오버인데 `/nl2sql` wire 는 하위호환.** 둘 다 외부 계약인데 대우가 다르다 —
  의도다. custom gateway 는 **고객사 자산이라 quvi 와 동시 배포가 가능**하고, `/nl2sql` 직접 호출
  파트너는 **독립적으로 배포하는 제3자**라 lockstep 을 강제할 수 없다. 계약을 깰 수 있느냐가 아니라
  *배포 주체를 잡을 수 있느냐*가 가른다.
- **캐리어는 소스 타입을 충실히 기록하는데 federation 적재는 의도적으로 lossy.** 코드만 보면
  "왜 애써 보존한 precision 을 적재에서 버리나" 로 보이지만, 그 lossy 는 DuckDB substrate 제약의
  정직한 반영이고 비교 의미 보존(I2)이 목적이다. 보존과 접기는 다른 레이어의 일이다.
- **`ColumnMetadata` 에 `type` 과 `physicalType` 이 나란히 선다.** 이름만 보면 중복이나, `type` 은
  LLM/SL 이 정하는 표시 어휘이고 `physicalType` 은 드라이버가 말한 소스 타입이다. `type` 이 display
  를 선점한 것은 파트너에게 이미 나간 이름이라 rename 불가 — 문서로 메운다.

- **(2026-07-15) introspection 만 레거시 응답을 한시 수용 — 하드 컷오버의 범위한정 예외.** 결정 D 는
  tolerant reader 를 금지하지만 `/schema`(결정 F)만은 v3.0 `{success, message, data}` 를 격리 어댑터로
  받는다. 기배포 이력이 있는 유일한 경로라서다 — 신규 `/sql`·`/explain` 엔 레거시가 없다. 격리·sunset 은
  결정 E 패턴 재사용(property 테스트로 유일 재물질화 지점 잠금, 제거 = 클래스·호출부 삭제).

- **(2026-07-28) `columns[].type` 은 네 형태를 받는데 가이드는 셋만 적는다.** 캐리어 토큰·숫자 코드·
  JDBC 상수 이름은 가이드에 정식 허용으로 적고, **벤더 원문명만 적지 않는다** — 의도적 비대칭이다.
  기준은 "관용이냐"가 아니라 **"그 어휘가 dialect 별로 번식하느냐"**다. JDBC 이름은 표준이라 표가 하나뿐
  이고 `java.sql.Types` 가 그 표의 원본이라 우리가 관리할 사본조차 없다. 벤더 원문명은 DB 제품 수만큼
  표가 늘고, 실측 가능한 벤더는 Oracle 뿐이라 나머지 9개는 추측이 된다 — 그래서 그것만 문서 밖에 둔다
  (**문서에 없는 관용은 걷어낼 수 있지만 문서에 적힌 관용은 못 걷어낸다**).
  - 초안은 JDBC 이름도 "코드는 받되 가이드엔 쓰지 말 것"으로 적었다. 뒤집은 이유: 문서로 금지하면
    gateway 가 "JDBC 이름 → 우리 토큰" 변환표를 자기 쪽에 구현하게 되는데, **그 사본이 정확히 우리가
    없애려던 오분류원**이다. 금지의 대가가 이득보다 컸다.

## Appendix

### Changelog
- **2026-07-13** — 신규 작성(채택). ADR 0039 가 열어둔 두 미결(캐리어 표현형 · custom wire 실행)을
  함께 닫음. 결정 C(소스 타입 충실 기록, duckDbType 은 파생) / 결정 D(custom wire 하드 컷오버) /
  결정 E(legacy 는 `/nl2sql` 응답 wire 단일 어댑터에 격리). 0039 의 결정 A·B 는 유효 — 대체 아님.
- **2026-07-15** — 고객사 최종 협의 반영. 결정 F(Variant A custom API 3 엔드포인트 분리 —
  `/sql`·`/explain`·`/schema`) / 결정 G(`/explain` plan 조회 신설). 결정 D 범위를 `/sql`·`/explain`
  응답으로 축소하고, introspection 을 REST `/schema`(캐리어 canonical + v3.0 레거시 격리 수용)로 이관.
  custom_api.md §2/§4.A/§4.X/I4/I7/§5·Appendix 및 custom_api_gateway_guide.md 동반 개정.
- **2026-07-28** — 결정 D 두 번째 정정. `columns[].type` 수용 형태 확장: `java.sql.Types` 숫자 코드와
  **상수 이름 문자열** 둘 다 **정식 수용(영구)**, Oracle 벤더 원문명 **한시 수용(격리·sunset)**.
  값(시각 문자열)의 공백 구분자도 수용. 해석은 `CustomWireTypeResolver` 단일 지점으로 수렴하며 판정
  순서(숫자 → 벤더 우선 → 캐리어 토큰 → 벤더 원문 → JDBC 상수 이름)가 계약의 일부다.
  custom_api.md §4.0 및 custom_api_gateway_guide.md §2.2/§3(3형태 병기)/§3.2(신설 — JDBC 상수 이름
  정식 허용 + 접힘 안내)/체크리스트 동반 개정. **가이드가 적지 않는 것은 벤더 원문명 하나뿐**이다
  (위 비대칭).
- **2026-07-28 (2)** — 결정 D 정정 2. 벤더 표를 9 dialect 로 확대하되 **드라이버에서 기계 추출**
  (드라이버 내부 타입표를 리플렉션 추출). 표로 못 푸는 어휘 충돌은
  `meta.typeVocabulary`(`carrier`|`jdbc`|`native`) 선언으로 해소하고, 선언이 없으면 캐리어 해석을
  우선한다(종전 동작 보존). MSSQL `TIMESTAMP`=rowversion 오해석을 바로잡음 — 종전 코드·테스트가 이를
  시각으로 잠그고 있었다. custom_api.md §4.0/§4.A 및 gateway guide §2.2/§3.4 동반 개정.
