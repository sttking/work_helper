# 0115. SQL 파싱을 JVM 으로 이식한다 — dialect 를 우리가 소유한다 — Decision Record

> Date: 2026-08-25 (제안) · 2026-08-25 (채택 — 부록 A 가 닫혔다)
> 영향 도메인: yaja_and_predict_timeout(§5 invariant 반전), proxy(§6), nl2sql_runtime,
>   sql_eval, code_mapping, semantic_layer, semantic_layer_retrieval, rls, test_infrastructure,
>   service_seam, multidialect_db_verification(신규 축), deployment_channels·deployment(형상)
> 관계: [[0001-smq-deprecation]] §6 의 "의미 분석은 engine sqlglot 위임" 을 부분 대체한다.
>   [[0089-federated-query-agent-authored-per-source-extraction]] 의 cross-dialect 변환 금지는
>   **유지**된다(이 결정은 파서의 거처만 바꾼다). [[0114-answer-template-evaluated-in-quvi]]
>   와 같은 방향이나 독립 — 둘이 합쳐져야 engine lite flavor 가 빈다.

## 1. 맥락 / Context

### 1.1 요청받은 DBMS 가 상류에 없다

DB2 · SAP HANA · Sybase ASE 는 **실제 고객 요청**이고, Tibero 는 이 시장에서 다음 차례다.
sqlglot 26.33 의 dialect 명단 30 개를 성격별로 가르면 비어 있는 자리가 드러난다:

- **범용 OLTP 5** — `mysql` `oracle` `postgres` `sqlite` `tsql`
- **DB 아님 2** — `prql` `tableau`
- **나머지 23 전부 분석 엔진** — athena·bigquery·clickhouse·databricks·doris·dremio·drill·
  druid·duckdb·dune·exasol·fabric·hive·materialize·presto·redshift·risingwave·snowflake·
  spark·spark2·starrocks·teradata·trino

sqlglot 은 SQLMesh(Tobiko Data) 계열 도구다. 대상이 modern data stack 이라 **엔터프라이즈 OLTP
방언이 통째로 비어 있다** — Db2(LUW/z-OS/i) · SAP HANA · Sybase ASE/IQ · Informix · Tibero ·
Altibase · CUBRID · Vertica · Netezza. 우리가 납품하는 곳이 정확히 그쪽이다.

### 1.2 근사가 조용히 틀린다 (2026-08-25 실측)

`DbType` 은 전용 토큰이 없는 방언을 가까운 것으로 근사한다. 그 근사가 어디서 깨지는지 쟀다.

| 대상 | 매핑 | 실측 |
|---|---|---|
| **IBM Db2** | `postgres` | 10 중 5 파싱 실패 + **1 조용한 오파싱** |
| **Sybase ASE** | (없음) `tsql` 시도 | 29 중 7 파싱 실패 + **2 조용한 오파싱** + 재생성 비호환 |
| **SAP HANA** | (없음) | `TOP n` · `WITH HINT` 실패 |
| **Databricks** | `postgres` | 3/3 깨짐 — **전용 dialect 가 상류에 있는데도** |
| Tibero | (없음) `oracle` 시도 | **6/6 통과** |
| Redshift | `postgres` | 4/4 통과 (Postgres 기반이라 근사가 정당) |

깨지는 방식이 셋으로 갈리고, 뒤로 갈수록 나쁘다.

1. **파싱 실패** — Db2 `WITH UR`·`FOR READ ONLY`·`OPTIMIZE FOR n ROWS`·`FINAL TABLE`,
   ASE `*=`/`=*`·`AT ISOLATION`·`COMPUTE BY`·`PLAN`. compile 게이트가 잡아 거절하므로 정직하다.
2. **조용한 오파싱** — 에러 없이 의미가 바뀐다.
   - `SELECT CURRENT DATE FROM SYSIBM.SYSDUMMY1` → `SELECT CURRENT AS DATE …`
     (Db2 special register 가 "컬럼 + alias" 로 읽힌다)
   - `SELECT id FROM emp HOLDLOCK` → `FROM emp AS HOLDLOCK`
     (락 힌트가 alias 로 둔갑. federation 주입본까지 그대로 통과해 **잠금 지시만 사라진 채** 실행된다)
3. **재생성이 그 방언에서 실행 불가능한 SQL 을 만든다** — 가장 나쁘다.
   - `"id"` → `[id]` (ASE 는 대괄호 식별자가 없다 — Microsoft 확장)
   - `CAST(x AS STRING)` → `CAST(x AS TEXT)` (Databricks 비호환)
   - `LIMIT 10` → `FETCH FIRST 10 ROWS ONLY` (Altibase)

(3) 은 dialect 를 추가해도 남는 구조적 문제다. 우리가 재작성에 generator 를 쓰기 때문이고,
방언을 늘릴수록 "파싱을 고쳤나" 와 "재생성이 그 방언에서 도나" 를 매번 함께 검증해야 한다.

### 1.3 상류에 기대는 구조가 우리 납품 일정을 쥔다

sqlglot 의 dialect 서브클래싱(`class Sybase(TSQL)`)은 fork 없이 되고, 이 자체는 값싸다.
그러나 그렇게 만든 방언 4~5 개를 우리가 유지하기 시작하면 "OSS 를 쓴다" 의 이점 — 남이
엣지케이스를 고쳐준다 — 은 그 방언들에서 이미 성립하지 않는다. **우리가 소유하게 될
방언이 상류가 가진 방언보다 많아지는 지점**에서 부등호가 뒤집힌다. 요청 4 건 중 3 건이
상류에 없으므로 그 지점은 이미 지났다.

### 1.4 우리가 쓰는 표면은 sqlglot 의 일부다

`engine/src` 27 개 파일이 쓰는 sqlglot API 는 다섯이다 — `parse`/`parse_one(read=dialect)`,
`exp.*` 노드 조작, `Expression.__eq__` 구조 동등성, `.sql(dialect=)` **같은 dialect** 재생성,
`optimizer.scope.build_scope`. optimizer 21 개 모듈 중 쓰는 것은 `scope.py` 하나다.

## 2. 결정 / Decision

**우리가 쓰는 SQL 파싱 표면을 JVM 으로 이식하고, engine `service/sql/`(2,979줄)과
`/sql/*` 라우터를 폐지한다. dialect 정의를 우리 자산으로 소유한다.**

**옮기는 것** — tokenizer · parser · AST(구조 동등성 포함) · scope 해석 · 같은 dialect 재생성.
방언은 실제로 쓰는 것만: `postgres` `oracle` `tsql` `mysql` `bigquery` `snowflake` `duckdb`,
그리고 신규 `sybase` `db2` `hana` `tibero`.

**옮기지 않는 것** — optimizer(scope 제외) · executor · planner · lineage · diff · transpile ·
schema · jsonpath · serde. 쓰지 않고 쓸 계획도 없다. 특히 **cross-dialect 변환 금지는
그대로 유지된다**(ADR 0089) — 이 결정은 파서의 거처를 바꿀 뿐 계약을 바꾸지 않는다.

**버린 접근:**

- **sqlglot 위에 방언 4~5 개를 서브클래싱해 유지** — §1.3 의 부등호. 값싸게 시작하지만
  유지 주체가 우리로 넘어온 뒤에도 Python 런타임 비용은 그대로 낸다.
- **JSQLParser / Calcite Babel 로 교체** — 2026-06 에 측정으로 닫혔다(brief 0042).
  jsqlparser 는 MSSQL 대괄호 식별자 3/3 실패, Calcite 의 scope 해석은 catalog 를 요구하는데
  우리 입력은 catalog 없이 들어오는 임의 SQL 이다.
- **정규식/경량 자체 파서** — `YajaSqlVariantGenerator` 1,057 줄이 운영 3,200 건을 전수
  통과하고도 silent valid-but-wrong 을 냈다(brief 0042 case (b)). 같은 실패를 반복하지 않는다.

## 3. 근거 / Why

**물량은 재보면 53,874 줄이 아니다.** 필요한 방언만 추리면 공통 뼈대 24,055(expressions
8,924 + parser 8,595 + tokens 1,526 + generator 5,010) + `scope` 927 + `dialect.py` 1,946 +
방언 7 개 7,953 = **약 35,000 줄**. Java 이식 시 1.5~2.5 배.

**개념적 난제가 0 이다.** 어렵다고 꼽았던 셋이 전부 "새로 알아낼 것" 이 아니라 "옮겨 담을 것"
이었다 — dialect-canonical 노드 어휘는 **매핑 테이블**, `build_scope` 는 **927 줄 순수 알고리즘**,
tokenizer 방언 표면은 **인용/escape 규칙 테이블**. Python-ism 넷도 대응이 기계적이다:
런타임 클래스 생성(`type("Parser", base, {})`)→명시적 서브클래스, `args` dict→`Map<String,Object>`
(sqlglot 도 타입 안전성이 없다), TokenType→함수 dict→`Map<TokenType, Supplier<Expression>>`,
`_sql_names` 자동 등록→정적 레지스트리.

**진짜 위험은 "못 한다" 가 아니라 "조용히 어긋난다" 이고, 그건 측정 가능하다.** 포팅의 실패
모드는 컴파일 에러가 아니라 §1.2 (2) 같은 미세한 파싱 차이다. **diff oracle** 로 잠근다 —
Python sqlglot 을 정답지로 두고 같은 SQL 의 AST 덤프와 생성 SQL 을 대조한다. 코퍼스는 이미
있다: gold SQL pool(운영 덤프 3,200 건 실적) · `seed/` · engine `tests/` · sqlglot fixture.
이 하네스는 결정을 뒤집더라도 값이 남는다 — 신규 dialect 검증에 그대로 쓰인다.

**부등호를 결정한 것은 dialect 소유권이다.** 성능도 우아함도 아니다. 요청받은 4 개 중 3 개가
상류에 없고, 근사는 §1.2 처럼 **조용히** 틀린다. 이 제품의 최악의 실패가 "잘 돌면서 그럴듯하게
틀린 답"(`README.md`)인데, 방언 근사는 정확히 그 형태의 실패를 만든다.

## 4. 함의 / Consequences

### 4.1 이 결정이 **하지 않는** 것 — `main.bin` 은 이것만으로 사라지지 않는다

다음 사람이 "sqlglot 이식 = nuitka 제거" 로 읽지 않도록 못박는다. **sqlglot 은 `main.bin`
안에 없다.** `nuitka.sh` 가 `--nofollow-import-to=sqlglot` 으로 컴파일에서 빼고 빌드 후
`main.dist/vendor/sqlglot/` 로 소스째 복사한다(nuitka 가 standalone 컴파일을 못 한다).
`main.bin` 의 내용물은 **fastapi · starlette · uvicorn · pydantic · pandas** 와 engine 자체
코드다. 따라서:

- 이 결정 단독으로는 `main.bin` 의 크기도 존재도 바뀌지 않는다.
- `main.bin` 이 사라지는 조건은 **engine 이 Python HTTP 서비스이길 그만두는 것**이다.
  ADR 0114(f-string → quvi)와 본 결정을 합치면 lite flavor 의 core 의존은 **HTTP 껍데기만
  남는다** — `pandas` 사용처는 `service/fstring/`(0114 로 폐지)과 EK `duckdb/ingest_service.py`
  둘뿐이고, `numpy` 는 engine 소스에서 **아예 쓰이지 않는다**(pandas 의 전이 의존이라
  `requirements-core.txt` 에 실려 있을 뿐이다). 즉 0114 이후 `pandas`·`numpy` 는 core 에서
  EK 로 내려가고, 본 결정이 `sqlglot` 을 걷어내면 lite core 에 남는 것은 fastapi·starlette·
  uvicorn·pydantic·dotenv·requests — **아무 일도 하지 않는 서버**다.
- 그 시점에 engine 에 실제로 남는 기능은 EK(`duckdb`·`document`) · `similarity` · `blobstore`
  뿐이다. `similarity` 는 sqlglot AST 위의 WL 커널(순수 계산 — numpy 도 안 쓴다)이라 본
  결정을 따라 움직일 수 있고, `blobstore` 는 좌표 보관이라 사소하다. **남는 진짜 이유는
  EK 하나로 좁혀진다.**
- **반입 축은 이 결정과 직교한다.** 2026-08-25 실측: relocatable CPython 트리 +
  wheel 설치로 **호스트 Python 의존 0** 인 engine 배포가 된다(`env -i` 격리 기동 확인,
  glibc 최소 요구 2.17 = CentOS 7/RHEL 7 바닥, lite 249MB / full 316MB, 빌드 ~90 초).
  즉 nuitka 는 "Python 경로의 containerless 반입 대가"(ADR 0005)의 **유일한** 형태가 아니다.
  반입 형상 결정은 별건으로 다룬다.

### 4.2 spec 영향

- **`yaja_and_predict_timeout.md` §5 — invariant 가 반전된다.** 현재 본문은 *"SQL 의미 분석은
  engine sqlglot 위임 — in-JVM 자체 파서 금지"* 다. 그런데 그 invariant 의 **이유**(자체 파서는
  set-op·이중인용·백틱·dialect escape 경계에 blind 해 silent valid-but-wrong 을 낸다)는 그대로
  유효하다 — 금지 대상은 *거처(in-JVM)* 가 아니라 *물건(정규식·경량 파서)* 이었다. 재정착 문장:
  **"SQL 의미 분석은 dialect-aware 단일 파서에 위임한다 — 정규식·경량 파서 금지."**
  거처가 JVM 으로 오면서 (a) 변형 생성·(b) selectivity WHERE 분해의 engine 왕복이 사라지고,
  §5 가 소유하던 fail-open 비대칭 중 (b) 의 근거(라이브 경로의 engine 홉)도 함께 사라진다.
- **`proxy.md` §6 · `nl2sql_runtime.md` · `sql_eval.md` · `code_mapping.md` ·
  `semantic_layer.md` · `semantic_layer_retrieval.md` · `access_shaping.md` · `test_infrastructure.md`** —
  *"engine sqlglot"* 좌표가 전부 바뀐다. 계약(무엇이 참인가)은 그대로고 **주체만** 바뀌므로
  본문 수정은 좌표 치환에 가깝다. 단 `access_shaping.md` L147 · `sql_eval.md` L152 · `test_infrastructure.md`
  L715 의 *"셰이핑본은 sqlglot 재생성본이라 원문과 diff 를 떠도 형식 차이에 묻힌다"* 는
  §1.2 (3) 과 같은 뿌리라, 재작성 경로를 텍스트 span 편집으로 내리면 함께 해소된다(별건).
- **`service_seam.md`** — `/sql/*` 라우터가 사라진다. quvi↔engine seam 의 표면이 줄어든다.
- **`multidialect_db_verification.md` — 신규 축이 필요하다.** 이 spec 은 지금 *quvi 자신의
  메타데이터 DB* dialect 만 다룬다(schema-apply·version·silent-skip·runtime-query fault).
  **분석 대상 DB 의 dialect 지원**은 어느 spec 도 소유하지 않는다. 본 결정으로 그 축이
  우리 자산이 되므로 invariant 를 세워야 한다 — §1.2 의 3 계층(파싱 실패 / 조용한 오파싱 /
  재생성 비호환)이 그 spec 의 fault 분류가 된다. 특히 **"조용한 오파싱과 재생성 비호환은
  배포 전에 재현 가능해야 한다"** 가 핵심 invariant 다.
- **`deployment_channels.md` · `deployment.md`** — engine flavor 축(`lite`/`full`)의 의미가
  바뀐다. `lite` 는 "SQL 엔진만" 이었는데 그 SQL 엔진이 나가면 남는 정의가 없다.

### 4.3 코드 영향

- 폐지: engine `service/sql/`(2,979줄) · `routers/sql_router.py` · `dto/analyze_sql_dto.py`,
  그리고 그에 대응하는 quvi 측 engine client 들.
- 이동: `service/similarity/`(1,495줄)는 sqlglot AST 를 입력으로 받으므로 본 결정을 따라갈
  후보다. 단 `wlgraph/kernel.py:72` 의 round-0 라벨이 `type(node).__name__` — **sqlglot
  노드 클래스 이름이 곧 fingerprint 의 알파벳**이다. 어휘가 바뀌면 pool 전량 재색인 +
  품질 재측정(현 hold-out P@1 0.999 / MRR 0.999)이 필요하고, 그 백엔드는 safe SQL pool
  게이트(ADR 0050)라 조용히 나빠지면 관측되지 않는다. **선결 작업으로 `_node_label` 을
  우리가 소유한 라벨 어휘로 분리**해 파서 교체와 fingerprint 어휘를 탈동조시킨다.

## 5. 의도된 비대칭 / 예외

- **generator 를 이식하면서도 "재생성을 줄이자" 가 따로 남는다.** §1.2 (3) 은 재작성에
  generator 를 쓰는 데서 오므로 파서를 옮겨도 남는다. 원문 보존이 invariant 인데 그것을
  *원문과 비교해서* 검증하지 못하고 "같은 dialect 재생성본과 동일" 로 우회하는 현
  구조(`test_no_cross_dialect_translation.py`)가 그 증상이다. 재작성 경로(semi-join wrap ·
  RLS predicate 주입 · identifier rename · literal 치환)를 텍스트 span 편집으로 내리는 것은
  **별건**이고, 그 뒤에는 generator 표면이 줄어 이식 물량도 함께 준다.
- **Tibero 는 `oracle` 로 두어도 된다(6/6 통과), Redshift 는 `postgres` 로 둔다(4/4 통과).**
  전용 dialect 를 만드는 기준은 "이름이 다르다" 가 아니라 **"실측으로 깨진다"** 다.
- **`DATABRICKS` 매핑은 이 결정과 무관하게 지금 고친다.** 상류에 `databricks` dialect 가
  있는데 `postgres` 로 근사해 3/3 깨지고 있다. 한 글자짜리 수정이라 이식을 기다릴 이유가 없다.

## Appendix

### 부록 A. 닫혔다 — 견적이 측정치가 됐다 (2026-08-25)

본 ADR 은 방향을 소유하되 견적을 소유하지 않은 채 제안됐다. 그 세 단계가 모두 끝났고,
**§3 의 물량 가정은 두 번 틀린 것으로 드러났다 — 방향이 아니라 분모가.**

**1. 문법 표면.** 파서가 낼 수 있는 노드 클래스는 699 종인데, 실제로 쓰이는 것은 70~90 종이다.

| 코퍼스 | 등장 클래스 | 노드 90% 를 덮는 수 |
|---|---|---|
| sqlglot `identity.sql` — 상류가 **문법을 훑으려고 일부러 쓴** 것 | 252 | 45 |
| TPC-H + TPC-DS — 표준 분석 벤치마크 | **71** | 16 |
| 우리 repo 안의 SQL | 80 | 11 |

우리 테스트가 빈약해서 나온 숫자가 아니다. TPC-DS 는 표준 분석 벤치마크 중 가장 무거운 축인데도
71 에서 멈춘다. 252 를 건드리는 유일한 코퍼스가 상류의 문법 스윕 픽스처다.

**2. 수직 슬라이스** (`com.daquv.quvi.sqlast`, postgres, tokenizer + parser + AST):

| | 결과 |
|---|---|
| TPC-H + TPC-DS 121 질의 (주 지표) | **121 / 121 = 100%** |
| 상류 `identity.sql` 894 케이스 (보조) | 380 / 894 = 42% |
| 이식본 물량 | **2,732 줄** / 110 파일 |
| 상류의 대응 범위 | 21,769 줄 |
| 소요 | 1 세션 |

`identity.sql` 의 잔여는 이식 범위 밖 문법이 지배한다 — DDL · BigQuery/Hive 확장 · 세션 명령 ·
비트 연산자. 그 수치를 100 으로 올리는 것은 목표가 아니다. 그러려면 상류의 문법 표면 전체를
이식해야 하는데, 그것이 바로 §2 에서 뺀 것이다.

**3. 견적.** §3 은 "약 35,000 줄 × Java 1.5~2.5 배" 로 잡았다. 그 35,000 은 *상류 파일 전체* 의
줄 수였고, 실제로 옮겨야 하는 것은 그 문법을 내는 경로뿐이다 — 실측 **비율 1 : 8**.
그리고 남은 것은 곱셈이 아니라 **덧셈**이다: Generator · Scope(927) · 방언 6 개(파서 골격을
공유하고 Tokenizer 설정과 방언별 예외만 얹는다) · 소비자 이관 7 개.

**유닛 테스트 루프에는 Python 이 들어가지 않는다.** 그 제약의 실제 무대는 CI 가 아니라
`quvi/Dockerfile` 의 `mvn package` 다 — 그 이미지(`maven:3.9-eclipse-temurin-17`)에 파이썬이 없고,
없는 채로 두는 것이 여기서 고른 값이다.

**랜딩 완료 (2026-08-25).** 엔드포인트 일곱이 전부 JVM 으로 넘어왔고 engine `service/sql/` 은
2,979 → 0 줄이다.

**대조와 회귀 잠금을 갈랐다 (2026-08-26).** 랜딩 전까지는 한 물건이 둘을 겸했다 — sqlglot 의
덤프를 골든으로 찍어 두고 통과율(%)로 이식 진행률을 쟀다. 랜딩 뒤 그 겸직은 성립하지 않는다:
진행률은 만료된 지표이고, 상류 덤프와의 글자 대조는 우리를 상류의 인자 이름에 묶는다 —
우리가 **일부러** 갈라선 자리(snowflake 의 `NOT IN` 재작성 · `IS NOT` 중위형 · 상류 내부 인자 7 개)
까지 불일치로 세느라 예외 목록이 자라고 있었다. 게다가 골든을 찍은 장비가 engine 과 함께
사라져 **재현도 확장도 불가능한 스냅샷**이 되어 있었다.

- **회귀 잠금** — `SqlAstGoldenTest`. 골든이 **우리 자신의 산출물**이다(파싱·이름 해소·재생성 SQL).
  매 빌드 돌고, 재생성은 `-Dsqlast.golden.regenerate=true` 로 이 테스트 자신이 한다.
  옳음을 증명하지 않는다 — 지금 동작을 선언하고 말없이 달라지면 잡는다.
- **상류 대조** — `SqlGlotDiffIntegrationTest` + `script/sqlast_port/ast_dump.py`.
  오라클이 **살아있는 sqlglot 26.33.0 프로세스**라 코퍼스가 인자가 된다
  (`-Dsqlglot.corpus=`). 찍힌 1,015 건 밖 — 고객 SQL·새 방언 — 을 재는 자리가 여기다.
  `@Tag("sqlglot")` 이라 유닛 루프에 안 걸리고, `script/integration-test.sh sqlglot` 이 부른다.
  핀은 `script/requirements.txt` 가 들고 **올리지 않는다**(올리면 상류가 바뀐 것을 우리 회귀로 읽는다).

계획 문서는 지웠다.

남은 둘은 다른 곳이 소유한다: **similarity 이관과 engine 삭제**는
`0117-engine-is-retired-similarity-was-the-last-tenant.md`(2026-08-25 랜딩), **신규 방언 격차**는
issue #1303 (고객 요청·데모 계획 대기) — 이슈가 닫힌 뒤(2026-09-08)로는 `../spec/db_connection.md`
Open questions 의 "요청 대기 방언" 이 그 목록을 든다.

### 부록 B. 이 결정과 무관하게 지금 처리할 것

- `DbType.DATABRICKS` 를 `"postgres"` → `"databricks"` (§5).
- `DbType.DB2` 의 `postgres` 근사가 special register 를 조용히 오파싱한다는 사실을 javadoc 에
  명시. Db2 요청이 실재하므로 근사의 위험이 코드 옆에 있어야 한다.

### Changelog
- **2026-08-25** — 신규 작성. dialect 소유권을 부등호로 삼아 SQL 파싱의 JVM 이식을 결정.
  `main.bin` 제거와는 직교함을 §4.1 에 명시(sqlglot 은 nuitka 컴파일 대상이 아니다).
- **2026-08-25** — `채택`. 부록 A 를 측정치로 닫았다: 문법 표면 699 → 실사용 70~90 종,
  postgres 수직 슬라이스가 TPC 121/121(100%), 이식본 2,732 줄 대 상류 21,769 줄(1:8).
  §3 의 "약 35,000 줄" 은 상류 *파일* 의 줄 수였지 이식 대상의 줄 수가 아니었다.
