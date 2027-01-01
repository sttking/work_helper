# 0005. federation 실행 모델 — materialize-into-DuckDB (in-JVM)

> Date: 2026-06-04
> 영향 도메인: `knowledge.md`, `nl2sql_runtime.md`, `federation.md`(신규·예정). [[0004-vendor-neutral-db-portability]] 의 downstream.

## 0. 요약 / TL;DR

고객 DB 를 *제자리·read-only* 로 쓴다 → **단일 dialect/중앙화가 원천 불가** → (a) source
레벨 단일-쿼리 federation 불가(= 부분질의로 거른 slice 를 materialize 후 DuckDB 에서 조인),
(b) "모든 걸 한 SQL 로"라는 통일 명분 소멸 → 비정형 문서는 SQL 이 아니라 *read primitive*
로 읽는다. multi-source join 은 **pushdown 으로 거른 slice 에 한정(+초과분은 정직하게 거부)**
하므로 무거운 분산 연산이 *범위 밖* — DuckDB single-node 로 충분. 거기에 **JAR 로 반입되는
배포 용이성**(컨테이너 불요)까지 → **조인 엔진 = 임베디드 DuckDB, quvi-JVM 거주.** Trino/Spark
등 상시 서버는 *우리가 안 하기로 한 대규모 federation* 에서나 우월하므로 base 부적합(§3 flip
조건 시 재검토), 고객이 *이미* 보유하면 위임.

## 1. 맥락 / Context

QUVI 는 출범 이래 **backend 를 가로지르는 질의를 한 번도 실행한 적이 없다** — 한
connection 에 SQL 문자열 하나를 쏘는 게 전부였다. 그런데 두 종류의 federation
요구가 쌓여 있다:

| 케이스 | 양쪽 | 비대칭 |
|--------|------|--------|
| **C1. EK ⋈ 메인** | 구조화 EK(이미 DuckDB, I17) + 메인 DB(Oracle/PG/…) | 한쪽이 이미 로컬·작음 |
| **C2. 메인-A ⋈ 메인-B** | 서로 다른 외부 DB 둘 (예: Oracle + Snowflake) | 양쪽 다 원격·클 수 있음 |

- C2 는 **꾸준한 고객 요청이었고 "불가능"으로 거절**해왔다. 거절의 진짜 이유는
  기술 난이도가 아니라 *중립 join substrate 자체가 없었다는 것* — quvi 는 한
  backend 에 SQL 하나 쏘는 모델뿐이었다.
- 현 spec 은 federation 을 거부한다: `knowledge.md` **I21**(v1 구조화
  EK 테이블은 단독 질의만, 메인 DB 와 혼합 금지). EK 는 구조화돼 DuckDB 에 살고
  (**I17**), DuckDB 경로의 dialect 주인은 agent 다(**I20**).
- **이번에 C1 업데이트가 들어온다.** 그런데 C1 을 켠다는 것 = knowledge
  Appendix 의 (나) *materialize-into-DuckDB federation* 을 **처음 켜는 일**이다.
  즉 처음으로 *중립 join substrate + 멀티 backend slice 적재 경로* 가 생긴다 →
  C2 가 "불가능" → "같은 substrate 에 source 를 하나 더 끼우는 것"으로 바뀐다.

따라서 결정해야 할 것: **I21 의 거부를 풀 때, 어떤 실행 모델·엔진·런타임으로 가는가.**
이 결정은 knowledge·ExecuteSql 실행계층·DB portability 를 가로지르고
(cross-cutting), 한 번 엔진을 고르면 되돌리기 비싸다(맥락 상실 비용 큼) → ADR.

## 2. 결정 / Decision

**(1) base 실행 모델 = materialize-into-DuckDB.**
각 source-side 부분질의를 quvi 의 *기존 벤더중립 read-only 연결*로 실행 → 결과
slice 를 임베디드 DuckDB temp 로 적재 → **DuckDB SQL 로 조인**. (2026-06-09 정정:
federation 시 agent 는 메인 dialect 단일 SQL 을 쓰고, 시스템 planner 가 분해 +
DuckDB dialect transpile 을 수행한다 — 분해 주체는 spec `federation.md` I13 소유.)

**(2) 조인 엔진의 런타임 소유권 = quvi JVM (`duckdb_jdbc`), engine(Python) 아님.**
EK *적재*용 DuckDB 는 engine(Python·pandas)에 남는다. write-ownership 을 분리한다:

- **engine = EK 파일의 유일한 writer** (파일 파싱→DuckDB, 적재 시점)
- **quvi = federation temp 의 유일한 writer** (SQL 결과→자기 DuckDB 인스턴스, 질의 시점)
- cross-access 는 **read-only** (DuckDB 는 임베디드라 동일 파일 동시 다중-writer 불가;
  "1 read-write XOR N read-only" 규칙을 시간 분리로 충족).

**(3) federation *서버*는 QUVI 의 base 배포 산출물에 포함·운영하지 않는다** — Spark /
Trino / StarRocks / Doris / Ray / Drill. (금지가 아니라 *base 미포함*: 우리가 반입·상주
운영하지 않는다는 뜻.) 우리가 직접 반입하는 건 **JAR / nuitka 바이너리뿐**. 고객이 *이미*
운영 중인 MPP/federation 엔진이 있으면 JDBC backend 로 **위임**한다((e) optional fast-path
— 그건 *고객이 운영하는* 인프라지 우리가 반입한 게 아니다).

**(4) DuckDB ATTACH scanner 는 미채택 — materialize 단일 경로.** (2026-06-09 비준 시 refine:
종전 "PG/MySQL 한정 fast-path 로만" 에서 *완전 미채택* 으로 좁힘.) scanner 는 PG/MySQL 만 커버하는
반쪽 최적화라 열린 backend 집합(Oracle·Tibero 등)을 못 덮는데, 두 적재 경로(scanner pull vs
materialize)를 동시 유지하는 복잡도 대비 이득이 없다. materialize 단일 경로가 quvi 가 JDBC 로
붙는 모든 backend 를 한 방식으로 커버한다.

**(5) agent 인터페이스 = discover / query / read 3 primitive.** 단일-dialect 중앙화가
불가하므로 "모든 접근을 한 SQL 로"는 성립하지 않는다. modality 별로 가른다:
- **discover** = `GetTableSchema` (구조화 테이블 + EK 목록 `ListEK` 흡수)
- **query** = `ExecuteSql` (고객 DB dialect *또는* DuckDB dialect — router 판정; 정형 +
  keyed 반정형)
- **read** = `GetEK` (비정형 산문 — NL2SQL agent 에게 산문 읽기는 query 가 아니므로 SQL 로
  흡수하지 않고 read primitive 로 유지)

**(6) federation 도메인 경계 = "주소지정 가능한 조인 키" 유무 (이진 술어).** key 가 있으면
(정형이든 keyed 반정형이든, leaf 가 JSON·blob 이어도) federation(DuckDB) 대상. key 가 없는
비정형은 federation 대상이 아니며 **agent 가 직접 읽는다(RAG 미채택 — QUVI 기결).** key 없는
콘텐츠에서 키를 *제조*하는 것은 retrieval 의 일이고, federation 은 언제나 키 달린 레코드만 본다.

버린 접근: (a) Spark류 분산, (b) federation 서버 자체 반입(Trino/StarRocks/Doris/Ray),
(c) ATTACH-scanner-as-base, (d) push-into-source(한쪽 DB 에 temp 적재), (e) hand-rolled
Java heap join. 후보별 기각 사유는 §3 표.

## 3. 근거 / Why

기준의 **서열**이 핵심이다. resource·type·SQL 능력보다 위에 *계약 게이트* 가 있다:

**① 반입 가능성(deliverability) — 최상위 게이트.**
QUVI 는 air-gap 고객사마다 on-prem 반입된다. **JAR/바이너리는 들고 들어가 bare OS
에서 돌지만, 컨테이너는 고객사에 k8s/docker 가 *있어야* 돈다 — 없는 곳이 많아 그
자체가 기술 협상 항목**이 된다. 이것이 **engine 이 nuitka 를 쓰는 이유 그 자체**(컨테이너
못 쓰는 환경용 단일 바이너리). federation 엔진이 이 모델을 깨면 제품의 배포 우위를
깬다. → `duckdb_jdbc` 는 quvi pom 의 **JAR 한 줄**, quvi JVM 안에서 돌아 신규 컨테이너
0, **nuitka 도 불필요**(JAR 이 공짜로 containerless). engine 거주였다면 nuitka 우회를
거쳐야 같은 containerless 를 얻는다.

> ⚠️ **하중 이전 (2026-08-20, ADR [[0100-federation-engine-gate-reassessed-after-blobstore-precedent]]).**
> ① 은 **폐기되지 않았다** — Spark 급 클러스터는 여전히 여기서 즉사한다. 다만 *"컨테이너 = 즉시
> 탈락"* 이라는 **판정 형태**는 ADR 0047 §3(tier segmentation — "기능을 원하는 고객 = 새 인프라를
> 꺼리지 않는 고객")이 뒤집었고, weed companion 이 실제로 반입됐다. 그래서 **① 은 더 이상 Trino 를
> 단독으로 기각하지 못한다** — 그 기각의 하중은 ②(coverage — 적재 경로 이중화)·④(크리덴셜·게이트
> 우회)와, 0100 이 승격시킨 **⑤ JVM 임베더블 대안 부재**로 옮겨갔다. 기각 *결론* 은 전부 유효하다.

**② coverage — 열린 backend 집합.**
고객이 조합할 backend 집합(Oracle·HANA·Teradata·Tibero·DB2…)을 우리가 못 고른다.
**materialize 는 quvi 의 평범한 read-only SELECT 결과 *row* 를 적재할 뿐 — row 레벨엔
dialect 가 없어** quvi 가 JDBC 로 붙는 모든 backend 를 자동 커버. scanner/connector
커버리지(DuckDB extension·Trino connector 존재 backend)는 ⊊ — Tibero 등 국내 다수
DB 를 못 덮는다.

**③ bounded best-effort + 정직한 거부 — QUVI 는 Palantir-scale 이 아니다.**
federation 의 본질은 "데이터가 커서 분산 필요"가 아니라 "**dialect 가 달라 공통
pushdown 타깃이 없다**"이다. QUVI 의 조인 대상은 대개 큰 쪽을 먼저 거른 selective
join 이고, 이건 semi-join reduction 으로 *정확히* 푼다. budget 안에서 정확히 못
끝내는 join 은 **조용히 자르지 말고 명확히 거부**(I21 의 정신). → federation 서버의
"뭐든 조인" power 가 *불필요*하다. 안 쓸 power 를 위해 상주 서비스 비용을 내는 건
나쁜 거래.

> ⚠ 정밀: "slice 가 작아 안 무겁다"는 *물리 법칙이 아니라 가드레일의 결과*다. 양쪽 다
> 크고 선택 필터가 없는 join 은 slice 가 안 작아질 수 있고, 그 답은 *더 무거운 엔진*이
> 아니라 **pushdown-first 플랜 + 초과분 refuse**다. 따라서 "DuckDB 로 충분"의 진짜 전제는
> 엔진이 아니라 **이 가드레일** — 관리해야 할 1급 변수는 엔진 tier 가 아니다.

**④ read-only + 보안 seam.**
연결은 read-only(`ExecuteSql` compile gate 가 capability 로 강제). materialize 는
기존 감사된 quvi 연결로 SELECT 만 쏘고 자격증명을 단일 보유 + gate 를 유지한다.
서버 엔진은 source 자격증명을 자기 catalog 에 복제 + federated SQL 을 gate 우회로
source 에 직접 쏜다 — 은행 audit 표면 증가.

(부수: OOM 은 join 엔진이 아니라 *공급 경로*(JDBC 버퍼링·quvi↔engine 전송)에서
난다. in-JVM 이면 큰 쪽 slice 가 JVM 밖으로 안 나가 cross-process hop 이 소멸 —
②③④ 와 별개로 in-JVM 을 지지.)

### 기각 후보 — 한 줄 사유

| 후보 | 버킷 | 기각 사유 |
|------|------|-----------|
| **Spark** | 분산 컴퓨트 | 컨테이너/클러스터 반입 — ① 위반. batch 본업, scale 과대 |
| **Trino** | 상시 서버 federation | federation-first 지만 별도 무거운 프로세스(반입·크리덴셜 복제·gate 우회 — ①④), Tibero 등 미커버(②). *우리가 반입* 금지, (e) 위임만 |
| **StarRocks / Doris** | 상시 서버 federation | C++ BE + 클러스터(① 더 강하게 위반), 웨어하우스 본질 = 거부한 platform 길. Trino 에 dominated |
| **Apache Drill** | 상시 서버 (schema-free SQL) | Trino 동급(서버 반입 — ①) + 반정형은 DuckDB 와 중복, 비정형은 *이해*를 못 더함(blob fetch 뿐). grep 안 하는 우리 EK 접근엔 명분 0 |
| **Ray** | 분산 컴퓨트 | SQL·federation 부재(I20 깨짐) — 카테고리 오류. federation 관점 Spark 보다 나쁨 |
| **Polars** | 임베디드 라이브러리 | DuckDB 의 진짜 peer(SQL·streaming 이제 있음)이나 **JVM 바인딩 없음**(engine 거주 강제) + SQL 성숙도 낮음 + EK substrate 비공유 |
| **Calcite** | in-process JVM | 컨테이너 0(① 통과)이나 *planner-only* — 실행엔진 직접 붙여야, 대용량 약함. DuckDB-in-JVM 이 완성엔진+spill 로 우위 |
| **DuckDB ATTACH scanner** | (II) pull-scanner | PG/MySQL 만 → 열린집합 미커버. **미채택**(2026-06-09): materialize 단일 경로로 단순화 — 이중 적재 경로 복잡도 대비 이득 없음 |
| **hand-rolled Java heap join** | in-process | heap 이 DuckDB 보다 *먼저* OOM(spill 없음) + multi-way/집계 부재 |

> 위 후보는 전부 *어느 **엔진**이 조인하나* 축이다 — **조인을 SQL 로 쓰나 agent 가 저작한 범용
> 코드로 쓰나**(매체 축)는 본 ADR 의 심문 대상이 아니었고 전제였다. 그 축의 결정과 근거는
> [[0099-federation-substrate-medium-sql-over-authored-code]] 가 소유한다.

### Trino 는 "기각"이 아니라 *조건부* — flip 조건

Trino 는 DuckDB 보다 *못한* 게 아니라 **우리가 안 하기로 한 regime(대규모·다source·고동시성
federation 을 상시 서비스로)에서 우월**하다. 품질 격차가 아니라 category mismatch 이며, 그
mismatch 는 제품 stance(query-time agent + containerless on-prem + bounded)에서 내려온다.
아래가 뒤집히면 Trino 재검토 trigger:

1. federation 이 *소수 → 주력·상시·무거운* 워크로드가 됨
2. ~~고객사가 대체로 컨테이너 런타임 보유(deliverability 게이트 해소) 또는 보유 고객용 별도 tier 수용~~ — **소진 (2026-08-20, ADR 0100): 두 번째 절이 발화했다. 더 이상 판정에 쓰지 않는다.**
3. 조인이 *상시 단일노드 초과*(양쪽 다 크고 selective filter 없음)
4. 제품이 "NL2SQL agent" → "federation/analytics 플랫폼"으로 피벗
5. 동시 federated-query 부하가 resource governance 요구

(이 upside 일부는 (e) "고객 보유 엔진 위임"으로 *우리가 안 깔고도* 흡수된다.)

> **재검토 판정 기준 교체 (2026-08-20, ADR 0100).** #2 소진 후 남은 #1·#3·#4·#5 는 전부 수요 측이며,
> 지금 측정 가능한 것은 #3 뿐이다. 그래서 판정 기준은 **실측 거부율** — 거부 경계를 substrate 의
> 실측 capacity 까지 올렸을 때도 거부가 유의미하게 남는가 — 로 바뀌었다. 그 전에 들를 정거장으로
> **DuckDB companion 프로세스**가 선택지에 등록됐다(0100 §2(4)).

## 4. 함의 / Consequences

- **`knowledge.md`** — I21(federation 거부)은 *EK 가 federation 에
  참여하는 규칙은 `federation` 도메인 소관* 으로 재프레이밍된다. EK 는 owner
  가 아니라 *참여자*(C2 엔 EK 가 아예 없으므로 federation 은 EK 하위가 될 수 없다).
  Appendix 의 (나) materialize 경로가 base 로 승격.
- **`nl2sql_runtime.md` (ExecuteSql)** — 테이블→backend 판정에서 "둘 이상이면 거부"
  가 "둘 이상이면 materialize 플랜 생성"으로 바뀐다(seam 위치 동일, 동작만 거부→플랜).
  read-only·single-statement gate 유지. DuckDB 는 "quvi 가 실행하는 또 하나의 JDBC 타깃".
- **`federation.md` (신설 — 2026-06-09)** — federation 실행
  semantics·invariant (bounded-refuse=조용한 truncation 금지, load-time 타입 conformance,
  result-set metadata 1차 타입원, 키 비식별 무손실 적재, source-qualified namespace, Query
  Scope temp lifecycle, materialize 단일 경로, EK row 핸드오프)의 홈. 현재형 invariant 만,
  근거는 본 ADR 이 소유. C2 plan·가드레일은 그 spec 의 Open question 으로 미정.
- **[[0004-vendor-neutral-db-portability]]** — 본 ADR 의 ①(반입 가능성)·②(coverage)
  논증은 vendor-neutral·DB-compat 결정의 직접 downstream.

### 실행 흐름 (요약)

| 데이터 | 처리 | 실행/저장 |
|--------|------|-----------|
| 고객 DB — 단일 source | source 에서 직접 실행(pushdown), 결과 반환 | **DuckDB 안 씀** (대다수) |
| 고객 DB — multi-source / 결과 간 후처리 | source 별 부분질의(pushdown) → slice 적재 → 조인·후처리 | **quvi-JVM DuckDB** (federation temp) |
| 고객 보유 정형/반정형 (DB 아님) = 구조화 EK | 파일 파싱 → DuckDB 적재(I17) | **engine 적재** → EK DuckDB store |
| 비정형 (EK) | 저장 → **agent 직접 읽기** (RAG 아님) | text store, `GetEK` read |

C1(EK⋈메인)은 join 시점에 quvi-JVM DuckDB(메인 slice) + engine EK DuckDB(EK)가 합류
(read-only ATTACH 또는 작은쪽 row 핸드오프 — thinking 노트 미결). C2(메인-A⋈메인-B)는 양쪽 다 quvi
JDBC 라 전부 JVM 안.

### agent 인터페이스 / EK 저장–접근 분리

- agent 표면 = **`GetTableSchema`(+`ListEK`) / `ExecuteSql` / `GetEK`** (결정 §2(5)). read 를
  ExecuteSql 로 흡수하지 않는다 — NL2SQL agent 에게 산문 읽기를 SQL 로 시키는 건 부자연
  (Trino 의 "다 SQL로"는 *중앙화 lakehouse 패러다임*의 산물이고, 우리는 그 패러다임이 아니다).
- **EK 비정형 저장 위치(현 `quvi_text_store` vs DuckDB)는 *internal* 자유 선택** — agent
  인터페이스(read primitive)와 분리. DuckDB 로 옮기면 textstore 청킹(VARCHAR4000)이 사라지나,
  agent-저작 digest 는 ingest-재생성 EK 파일과 분리된 *durable* DuckDB(소유=quvi-JVM)가 필요
  → thinking 노트 미결.

## 5. 의도된 비대칭 / 예외

- **push-into-source 봉쇄 (코드만 보면 "왜 한쪽 인프라를 안 쓰나").** 한쪽 DB 에 temp
  를 써넣어 그 엔진이 조인하면 인프라를 재활용하는데도 안 쓴다 — 연결이 read-only
  (ExecuteSql capability)라 *길이 막혀 있어서*다(어색해서가 아니라).
- **같은 DuckDB 가 engine(Python)·quvi(JVM) 양쪽에 — 중복으로 보이나 의도.** 두
  use-case 의 자연스러운 런타임이 반대다: *파일 파싱*은 Python 압도(pandas/openpyxl),
  *JDBC source 조인*은 JVM(quvi 가 연결 보유). 대가 = 두 DuckDB 의 파일포맷 major
  버전 lockstep(공유 파일 ATTACH 시).
- **in-JVM federation 은 nuitka 불필요, engine EK 적재는 nuitka 필수 — 같은 DuckDB
  인데 한쪽만 nuitka.** JAR 이 공짜 containerless 라서. nuitka 는 결함이 아니라
  *Python 경로의 containerless 반입 대가*(①).

## Appendix

### 부록 A. 타입 conformance prior-art — chat_quvi PostProcessNode (타입 conformance 미결 골격)

federation 적재 시 **"DB 결과 row → DuckDB 타입" 매핑의 유일한 전례.** 과거 `old/chat_quvi`
(weak-NL2SQL 시절: 여러 SQL → DuckDB 등록 → LLM 이 join SQL 생성)의 `PostProcessNode.java`·
`QueryResultUtil.java` 에 있던 것 — `old/` 가 삭제돼도 타입 conformance 미결(타입 규칙 표) 출발점이
사라지지 않도록 박제. **현 코드베이스엔 JDBC slice→DuckDB 명시 타입 매핑이 없다**(engine EK
적재는 `ingest_service.py` 의 pandas dtype 자동추론뿐).

**매핑 ① 메타 타입 문자열 → DuckDB** (현 quvi 의 `ColumnMetadata.type` 은 LabelNode 가 LLM 으로
채우는 *soft string* — 신뢰도 낮음):

```java
private String getDuckDbType(String columnType) {
    if (columnType == null) return "VARCHAR";
    String t = columnType.toUpperCase();
    if (t.contains("BIGINT") || t.contains("LONG"))        return "BIGINT";
    else if (t.contains("INT"))                            return "INTEGER";
    else if (t.contains("DOUBLE") || t.contains("FLOAT8")) return "DOUBLE";
    else if (t.contains("FLOAT"))                          return "FLOAT";
    else if (t.contains("DECIMAL") || t.contains("NUMERIC")) return "DECIMAL";
    else if (t.equals("NUMBER"))                           return "DOUBLE";   // ⚠ 정밀도 손실
    else if (t.contains("BOOL"))                           return "BOOLEAN";
    else if (t.contains("TIMESTAMP") || t.contains("DATE") || t.contains("TIME")) return "TIMESTAMP";
    else                                                   return "VARCHAR";
}
```

**매핑 ② 런타임 값 instanceof → DuckDB** (메타 없는 컬럼, *첫 행 값*으로 추정 — 첫 행 null 이면
오판): `Integer→INTEGER, Long→BIGINT, Double→DOUBLE, Float→FLOAT, Boolean→BOOLEAN,
Number→DOUBLE(BigDecimal 등), Date/Timestamp→TIMESTAMP, else VARCHAR`. (BigQuery
`FieldValue`→Java 매핑도 `QueryResultUtil` 에 있음 — BQ source 시 재사용 후보, `NUMERIC→double`
정밀도 손실 동일.)

**lossy gap (= 타입 conformance 미결 "dialect→DuckDB 변환 규칙 표"의 초안 골격)** — federation 에서 두
dialect 가 join 키로 만나면 silent 오답:

| 원본 | legacy 결과 | 손실 | 정답 방향 |
|------|-------------|------|-----------|
| Oracle `NUMBER`, `NUMBER(38)` | `DOUBLE` | **정밀도·정수성** (38자리→double 15~16자리) | `DECIMAL(p,s)` 보존, scale=0 이면 `HUGEINT`/`BIGINT` |
| `DECIMAL`/`NUMERIC` | `DECIMAL`(p,s 없음) | DuckDB 기본 `DECIMAL(18,3)` 절단 | 원본 `(p,s)` 전달 |
| `TIMESTAMP WITH TIME ZONE` | `TIMESTAMP` | **tz 소실** | `TIMESTAMPTZ` |
| `DATE`/`TIME` | `TIMESTAMP` 뭉갬 | 날짜≠시각 소실 | `DATE`/`TIME` 분리 |
| substring 매칭 (`contains("INT")`) | 오탐 | `POINT`·`MINT` 류 오분류 | 정확 토큰 매칭 |
| 첫 행 값 추정 | 첫 행 null 시 오판 | 컬럼 전체 오타입 | 컬럼 스캔 or JDBC `ResultSetMetaData` |

**핵심 교훈** (규칙 표 작성 시 출발점):
1. 적재 타입원은 `ColumnMetadata.type`(soft) 이 아니라 **source JDBC `ResultSetMetaData.getColumnType()`
   (정확한 `java.sql.Types`)** 를 1차로.
2. 적재 방식 — legacy 의 **문자열 concat mega-INSERT 는 채택 금지** (SQL-injection·`value.toString()`
   정밀도/지수표기 손실·단일 거대 statement 의 heap OOM) → **DuckDB Appender / parameterized batch**.
3. 전체 verbatim 코드는 `old/chat_quvi/.../workflow/supervisor/node/PostProcessNode.java`
   (+ `.../util/QueryResultUtil.java`) 및 git 이력.

### Changelog
- **2026-06-09 (b)** — federation 분해 주체 반전(agent-facing
  vs SL-투명 중 SL-투명 채택): agent(단일 SQL 거부 + 재작성 안내) →
  **시스템 federation planner**(단일 SQL 자동 분해 — 테이블 분류·단일테이블 WHERE conjunct
  pushdown·DuckDB transpile). invariant 소유는 spec `federation.md`(I8·I13). 본 ADR 의
  엔진/토폴로지 결정(§2(1)~(4))은 무변경 — 기각한 것은 *상시 federation 서버*이지 분해 plan 이
  아니다(§3③ 이 이미 pushdown-first 플랜을 전제). §2(1)의 "transpile 불필요" 서술을 정정(agent 는
  메인 dialect, transpile 은 시스템).
- **2026-06-09** — **비준(제안 → 채택)**. scanner fast-path 를 *완전 미채택*
  으로 좁힘(§2(4)·§3 기각표) — materialize 단일 경로 확정. §4 의 "federation.md(신규·예정)"
  를 실제 신설로 갱신: federation 의 구현 세부 invariant(result-set metadata 1차 타입원·키 비식별
  무손실 적재·EK row 핸드오프·Query Scope temp lifecycle·source-qualified namespace·semi-join
  reduction v1 미적용·bounded-refuse)는 그 spec 이 소유. C2 plan·가드레일만 미정(그 spec Open
  questions). (§3③ 의 "semi-join reduction" 은 엔진 선택 당시의 근거 서사로 보존 — 현재형 v1 범위는
  spec I9 가 소유.)
- **2026-06-04** — 신규 작성(Status: 제안). 엔진/토폴로지 선택을 leaning 확정으로
  기록. 9-turn 설계 논의(knowledge thinking 노트)에서 *결정+기각 대안* 부분을 ADR 로
  승격; opens 는 §6 으로 분리. 실제 구현 커밋 시 `채택`으로 승격 예정.
- **2026-06-04** — 보완(여전히 제안). §0 요약 추가; §2 에 (5) agent 인터페이스 3-primitive·
  (6) 도메인 경계(키 이진 술어) 추가; §2(3) "반입 금지"→"base 미포함+위임" 톤다운; §3 에
  Drill 기각 행·Trino flip 조건·bounded 가드레일 정밀화; §4 에 실행 흐름표·인터페이스/EK 저장
  분리; §6 에 EK 저장 locus 추가. (인터페이스·도메인 경계·문서 read modality 논의 반영)
- **2026-06-04** — `knowledge-storage/thinking/quvi_duckdb_type_conformance_legacy.md`(prior-art 참조)를
  **부록 A** 로 통합 (thinking 은 제품 prior-art 의 집이 아님). 타입 conformance 미결 링크를 부록 A 로 재지정.
- **2026-06-08** — §6 Out of scope 섹션 제거 (ADR=결정한 것만 원칙, [docs/AGENTS.md](../AGENTS.md)).
  opens 7항목은 thinking 노트 `knowledge-storage/thinking/federation_execution_model.md`가
  홈. 위 2026-06-04 entry의 '§6' 언급은 그 시점 기록.
