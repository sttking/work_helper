# Server Hardware Specification (엔지니어링 산정 model — single source of truth)

> 이 문서가 server sizing의 유일한 도출 근거다. 고객 제출용 단순 견적은 `SERVER_SPEC_BASE.md`가
> 이 model 을 단순화해 파생한다.
>
> **model 을 지배하는 네 가지**
> - **quvi-data heap의 1순위 항은 `C×V`(code mapping 상시 cache)다**(§3.1). SQL 결과는 streaming
>   spill로 `min(Q, 1,000)`에 묶여 있고, 그만큼의 비용은 metadata DB disk 에 산다(§3.2, §3.8).
> - **heap 밖 memory 가 1급 항목이다**(§3.9). federation 의 embedded DuckDB와 문서 함수 문장을 도는 DuckDB는 JVM heap이 아니라
>   native 영역에서 크고, cgroup 한도는 그 둘을 함께 센다. `-Xmx`만 보면 container OOM-kill 이
>   설명되지 않는다.
> - **quvi-data는 단일 JVM process 다**(§1). parsing·similarity·federation·문서 함수 문장이 전부 이 process
>   안에서 돌고, process 격리가 없으므로 **어느 한 항의 폭주가 JVM 전체를 끌고 간다.**
> - **동시성 축마다 상한 장치의 유무가 다르다**(§2.2). 유계인 축은 상한을 그대로 견적에 쓰고,
>   무계인 축(`R`·`N_report`·`C_fed`)은 허용치를 스스로 정해야 한다.
>
> **code 결합 규약 (domain spec의 body-vs-Glossary 규칙과 다름).** 이 문서는 domain 의도 spec이
> 아니라 *code 에서 측정·도출한 sizing model* 이다. 따라서 본문의 class·table·config 키 이름은
> "제거할 code 누수"가 아니라 **각 memory 비용 항의 정체 그 자체**이며 그대로 둔다(예: `V×C×800B`
> 항의 주체가 `CodeMappingService`의 cache 라는 사실). 단 **휘발성 좌표(`.java:line`)는 편집마다
> rot하므로 §부록 "code 근거" 표에만 둔다** — 본문에는 class 명까지만.

---

## 1. 시스템 구조

**container**: `quvi`(quvi-data 의 compose service — JVM 1 process, 유일한 무조건 service) + compose profile 로 켜는
`web-quvi`(admin + chat, 별도 JVM, `with-web`) · `nginx`(`with-nginx`).
metadata DB는 이 compose 밖의 별도 instance 다.

부하 특성:
- **quvi-data**: 실 CPU 사용은 SQL parsing·**DuckDB
  질의(federation·문서 함수 문장)** 다.
- **web-quvi admin part**: traffic 최소, 리소스 거의 안 씀.
- **web-quvi chat part**: BFF로서 quvi-data API를 프록시. CPU 부하 거의 없음(I/O wait).
  memory: 동시 연결당 WebSocket 이중 buffer(브라우저 1 MB + quvi-data proxy 1 MB ≈ 2 MB) + 프록시
  응답 buffer(WebClient max-in-memory). chat workflow의 in-memory state는 quvi-data 쪽
  `Nl2sqlAgentState`에 있다(§3.3).

> **web_quvi는 DB에 붙지 않는다**(ADR 0104). domain 데이터는 전부 `QuviApiClient` 한 seam으로
> 간다. 따라서 **metadata DB connection 은 quvi-data 몫만 센다**(§4.5).

---

## 2. 핵심 변수

### 2.1 데이터 규모 변수

| 변수 | 기호 | 설명 | 확인 방법 |
|------|------|------|-----------|
| **Code Mapping 총 건수** | **C** | 한 version 이 읽는 값 수 — 그 version 의 수기 값(`quvi_code_value`) + 수집 값(`quvi_code_auto_value`, version 들이 함께 쓴다) | `SELECT count(*) FROM quvi_code_auto_value` + active main mapping 의 `quvi_code_value` 행 수 |
| **memory 상주 SL version 수** | **V** | 동시 cache 에 떠 있는 version 수 (main 1 + active branch) | 운영 패턴(편집 중 branch 수) |
| **SQL 결과 최대 행 수** | **Q** | `ExecuteSql` 1회 호출이 DB에서 반환하는 행 수 | 대상 table 규모, query 패턴 |
| **업무 데이터 DB 볼륨** | **D** | 우리가 소유하는 경우의 대상 DB 총 데이터량 | §4.6 |

> **Q의 의미.** streaming spill 이후 단일소스 EXECUTE의 heap 기여는 **min(Q, threshold=1,000)** 으로
> bounded다. Q가 커지면 quvi-data heap이 아니라 **metadata DB**(spill 저장)가 커진다(§3.8). Q가 heap에
> 그대로 비례하는 경로는 §3.2의 "full-result 경로"뿐이다.

### 2.2 동시성 변수

| 변수 | 기호 | 설명 | 상한을 정하는 설정 |
|------|------|------|-------------------|
| **동시 nl2sql 요청** | **R** | quvi에 동시 도달하는 활성 workflow 수 | (traffic) |
| **그중 PROXY 연결 요청** | **R_proxy** | R 중 `PROXY` DbSource 로 SQL 을 실행하는 workflow 수 (≤ R) | (배포의 연결 구성) |
| **AskUserQuestion 대기** | **R_wait** | 사용자 답변 대기로 memory 잔류(TTL 10분) | (HITL 빈도) |
| **R_total** | | R + R_wait | — |
| **Eval 동시 채점** | **R_test** | 동시에 도착한 `SubmitEvalAnswer` 의 채점 | (한도 없음 — 요청 수가 곧 동시성) |
| **동시 federation Query Scope** | **C_fed** | embedded DuckDB instance 수 (§3.9) | `app.federation.max-concurrent-scopes`(기본 0=무제한 ⚠️) |
| **콘솔 대화 session** | **N_bot** | admin agent 동시 session | (한도 없음 — 요청 수가 곧 동시성) |
| **reportAgent 동시** | **N_report** | report 생성/열람 동시 수 | (Tomcat, 무캡) |
| **Query Guard Cycle 동시** | **N_guard** | Query Guard pipeline 동시 | `queryGuardScheduleExecutor`(코드에 고정 1, 설정 아님) |
| **누적 SQL 결과 벌 수** | **E** | workflow 내 동시 잔류 SQL 결과 벌 수 (재시도 누적) | `Setting.agentMaxIterations`(기본 10). 보수값 E=3 |
| **외부 DB 연결 사용자 수** | **U** | 서로 다른 자격증명으로 접속한 누적 사용자 수(§3.6) | `SELECT count(DISTINCT id) FROM quvi_db_connection` |
| **평균 응답 시간** | **T** | workflow 1건 평균 처리 시간(초) | log 측정 |

> **유계인 것과 아닌 것을 구별한다.** `N_guard`는 고정 executor로 실제 강제되므로
> 견적에 상한을 그대로 쓸 수 있다. **`R`·`R_test`·`N_bot`·`N_report`·`C_fed`는 강제 장치가 없다** — 견적은 "허용할
> 동시성 × 단가"로 정하고(§5.4), 그 허용치를 실제로 강제하려면 앞단(L/B·`max-concurrent-scopes`)에
> 장치를 둬야 한다.

### 2.3 AgentState 라이프사이클과 R_total

AgentState는 workflow **정상 완료(성공/실패) 시 즉시 제거**된다. TTL(10분) 잔류는 **NL2SQL
AskUserQuestion** 발생 시에만 적용된다(`Nl2sqlWorkflowRegistry`).

```
R_total = R + R_wait
```

> **R_wait 추정**: `R_wait = R × P_rq × T_wait / T`. 보수적 사이징엔 **R_wait = R (R_total = 2R)**.
> R_test는 ReQuestion을 쓰지 않아 R_wait를 만들지 않는다 — in-flight 활성 동시성에만 더해진다.

### 2.4 Eval 채점 동시성 (R_test)

Eval 채점은 사용자 R과 **별개의 가산적 동시성 소스**다. 같은 heap을 쓰지만 별도 경로(`SubmitEvalAnswer`)로 들어온다.
서버가 질문을 직접 푸는 실행은 없다 — 밖의 agent 가 낸 SQL 을 요청 안에서 채점한다.

```
R_test = 동시에 처리 중인 SubmitEvalAnswer 요청 수   (한도 없음 — 채점 전용 permit 이 없다)
```

- 채점은 `SubmitEvalAnswer` 요청 안에서 돈다. 동시성을 묶는 장치가 따로 없어, 한 run 이 케이스를 병렬로 내면 그만큼 동시에 채점된다.
- test 1건은 정답 비교를 위해 **gold 결과 + pred 결과(E벌)가 평가 동안 동시 상주** → (E+1) 계수
  (`EvalComparisonService`). 채점 spill(`app.eval.compare.spill-dir`, container 기본
  `/app/eval-spill`)이 켜져 있으면 그 행과 비교 중의 정렬본은 채점 1건당 `in-heap-cells`(기본 250,000칸)
  까지만 heap 에 있고 나머지는 disk 로 간다 → **채점 heap ≈ R_test × in-heap-cells × 수십 B**, disk 는
  R_test × `max-spill-size`(기본 5GB). 경로가 비면 종전처럼 **Q가 크면 test SQL은 full-Q heap**이다. PROXY·BigQuery
  gold 는 켜져 있어도 transport 가 결과를 heap 에 모아 넘긴 뒤 disk 로 옮긴다(§3.2 예외 경로).

> **은행 배포 시 C 규모 참고**: 상품코드 10만+, 계정과목 5만+, 거래처/가맹점 50만+, 업종분류
> 1만+ 등. 엔터프라이즈 은행은 **C = 10만~100만+** 을 현실적으로 가정.

---

## 3. memory 소비 항목

### 3.1 Code Mapping 상시 cache — V × C × 800 B  ← **heap 지배항**

`CodeMappingService`는 versionId를 키로 cache 를 유지한다. **C에 비례하는 것은 셋**이다:

```
forwardCache      순방향
reversedCache     역방향(결과 후처리)
retrieverCache    유사도 검색 index (CodeRetriever)
```

`CodeRetriever`는 forward 데이터의 **shallow copy**(inner Map 참조 공유 → 데이터 중복 없음)에
검색용 **사전 계산 index 3종**(tokenIndex/romanizedIndex/invertedTokenIndex)을 추가한다.

```
version 1벌당:  forward C×250B + reversed C×250B + retriever index C×250B  ≈  C × 800 B
Code Mapping 합계 = V × C × 800 B        (V = main 1 + active branch 수)
```

> 같은 class 의 `universeIndex`는 **C가 아니라 version 수에 비례**해
> 무시할 크기다. 위 공식에 넣지 않는다.

cache 키가 versionId라 **multi-version 동시 상주**한다. main은 부팅 시 prewarm(`eagerLoadAll`),
active branch는 편집 시 lazy load. 무효화는 명시적 이벤트(`clearCache`/`clearCacheByUniverse`)로만
일어나므로 branch 머지/삭제 누락 시 stale version이 누적될 수 있다(§6.2, §7.3 모니터링).

| 규모 | C(1 version) | V=1 | V=2 | V=3 |
|------|--------------|-----|-----|-----|
| 소규모 | 1,000 | 0.8 MB | 1.6 MB | 2.4 MB |
| 중규모 | 50,000 | 40 MB | 80 MB | 120 MB |
| **은행(일반)** | **200,000** | 160 MB | **320 MB** | 480 MB |
| **은행(대규모)** | **700,000** | 560 MB | 1,120 MB | **1,680 MB** |
| **극대규모** | **1,000,000** | 800 MB | 1,600 MB | **2,400 MB** |

### 3.2 SQL 실행 결과 — streaming spill로 bounded

`ExecuteSql`(단일소스 JDBC)는 결과를 batch 단위로 흘려 threshold 초과분을 durable store로 spill
한다(`ExecuteSqlHandler`).

```
rows ≤ threshold(1,000)  →  in-heap inline 저장
rows >  threshold        →  전량 quvi_text_store 로 spill, heap엔 표본(rowSampleLimit)만
                            (I5 all-or-nothing: 전부 inline 또는 전부 lazy)
```

threshold 는 `app.nl2sql.result-inline-threshold-rows` 하나이고, chat turn 도 다른 turn 과 같은 값에서 흘린다 —
quvi-data 는 답 문장을 쓰지 않아 결과 전 행을 heap 에 들고 읽는 turn 이 없다.

```
SQL 결과 heap (bounded 경로) = (R_total·E + R_test·(E+1)) × min(Q, 1,000) × 1 KB
```

**예외 — 여전히 full-Q heap (의도된 비대칭):**

| 경로 | 이유 | 상한 |
|------|------|------|
| `PROXY` 연결 | streaming 미지원 | full Q |

```
SQL 결과 heap (full 경로) = R_proxy × min(Q, 100,000) × 1 KB     ← PROXY 활성 workflow 당 1벌
```

> **federation과 BigQuery는 이 표에 없다 — 둘 다 streaming이기 때문이다.**
> federation source 두 갈래(JDBC main·BigQuery)가 모두 bounded-heap이고
> (`FederationQueryExecutor`의 `streamCheckMaterialize*` — fetch-batch → INSERT-batch tee),
> 조립 결과도 `StreamingResultSink`를 타 threshold 초과분을 durable store로 흘린다.
> **PROXY는 federation source로 아예 거부**된다(result-set metadata 미노출 = 무손실 적재
> 타입원 없음). 남은 full-Q heap은 위 한 줄뿐이다.

> **행당 memory**: List\<Map\> 기준 ~1 KB/행(`TYPE_FORWARD_ONLY`, `SqlExecutor`). VARCHAR
> 많은 은행 거래 table 은 2~3 KB.

### 3.3 AgentState (대화이력)

`Nl2sqlWorkflowRegistry.activeAgentWorkflows`가 `Nl2sqlAgentState`를 든다. 정상 완료 시 즉시
제거, AskUserQuestion 시 TTL 10분. `conversationMessages`/`toolHistory`(`ToolCallingAgentContext`)는
append-only, 윈도우/압축 없음.

```
AgentState 대화이력 ≈ 3 MB / workflow  (SQL 결과는 §3.2에서 별도 계상)
```

### 3.4 요청 처리 중 일시 memory (완료 후 GC)

| 항목 | 단가 | 비례 |
|------|------|------|
| SemanticLayer catalog 로드 (workflow 범위, 완료 시 GC) | 1~10 MB | ×R |
| WebClient 응답 buffer (`max-in-memory-size`, PROXY transport 만) | 0~50 MB | ×R |
| **합계(peak)** | **~10 MB / 요청** | **×R** |

### 3.5 기타 agent 타입 (전 agent superposition 시)

모든 agent가 같은 JVM heap을 공유한다. worst-case peak 는 전 타입 합:

| agent | 단가 | 근거 |
|-------|------|------|
| 콘솔 대화 (N_bot) | 10 MB | state + 대화 |
| reportAgent (N_report) | 50 MB (이미지 시 100) | state·VFS·이미지. **web_quvi 쪽 +128 MB dataset buffer 동반**(§4.3) |
| Query Guard (N_guard) | 15 MB | Cycle 당 |

> **reportAgent가 단위당 ~10배 무겁다**(quvi-data 50 + web_quvi 128 ≈ 180 MB/건). 견적을 키우는 주
> 동인은 동시 report 수다(§5.4).

### 3.6 Non-Heap / 고정

| 항목 | 비례 | 단가 |
|------|------|------|
| 사용자별 HikariCP pool (`JdbcTemplateResolver`, max 10/min idle 2, runtime eviction 없음) | ×U | 5 MB |
| WebSocket buffer (`app.websocket.text-buffer-size` 1MB) | ×R | 1 MB (proxy 이중 buffer 를 합하면 연결당 ≈2 MB) |
| Metaspace / Code cache / 메인 HikariCP(max 20) / thread stack | 고정 | ~600 MB |

**고정비의 대부분은 thread stack 이다.**

```
Tomcat 200  +  dbExecutor core 10 / max 50
            +  scheduling 4
```

```
quvi-data NonHeap = U × 5 MB  +  R × 1 MB  +  600 MB
고정 heap(Spring Bean 등) = 100 MB
```

> **U의 의미**: `dataSourceCache`에 runtime eviction이 없어 U는 "앱 수명 동안 접속한 고유 DB
> 자격증명 수"(누적). 앱 재시작까지 idle connection 유지.

### 3.7 container/OS 고정

| 항목 | 크기 |
|------|------|
| web-quvi container(admin + chat) | ~1 GB (+ N_report × 128 MB dataset buffer) |
| nginx container | ~50 MB |
| OS + Docker | ~500 MB |

### 3.8 metadata DB로 이동한 비용

streaming spill이 옮긴 비용은 사라진 게 아니라 `quvi_text_store`(metadata DB)로 갔다.

```
spill 저장량 ≈ (동시 spill된 execution 수) × Q × ~1 KB  + orphan 누적
            namespace: exec:<i>:row:N  (Nl2sqlResultStorageService)
```

- 본문은 `quvi_text_store`에 VARCHAR(4000) chunk로 분할 저장(`TextStoreService`).
- **orphan 누적**: 실패·비대표 spill 행이 정리 안 돼 store에 쌓인다 — metadata DB disk 산정에 누적분
  가산(§6.1). **이것은 §3.9의 DuckDB spill *file* 잔해와 다른 대상이다** — 그쪽은 기동 sweep 이
  회수하고, 이쪽에는 회수 경로가 없다.
- 따라서 **Q↑는 quvi-data heap이 아니라 metadata DB disk를 키운다**. §4.5에서 disk로 반영.

### 3.9 heap 밖 DuckDB (federation · 문서 함수 문장)

quvi-data JVM 안에는 embedded DuckDB 가 두 벌 산다. **둘 다 JVM heap이 아니라 native memory 를 쓰고,
cgroup 한도는 heap과 함께 센다.** `-Xmx`만 맞춰 두고 이 항을 빼면 container OOM-kill의 원인이
설명되지 않는다.

**(a) federation substrate — 설정으로 유계**

workflowId별 독립 in-memory DuckDB(`FederationSubstrate`). `memory_limit`이 **instance 당**이라
peak은 곱이다:

```
federation off-heap peak = C_fed × app.federation.duckdb.memory-limit   (기본 1500MB)
```

- disk spill이 켜져 있다(`temp-directory`, container 기본 `/app/federation-spill`). 가드레일은
  `max-temp-directory-size`(기본 5GB, per-instance) → **peak disk = C_fed × 5GB**.
- `C_fed`를 실제로 묶는 것은 `max-concurrent-scopes` 하나인데 **기본이 0(무제한)** 이다. 현
  `slice.max-rows=100000`에서 per-instance working set이 작아 곱이 도달 불가라 그렇게 둔 것이고,
  **`slice.max-rows`를 올리는 배포는 이 값을 반드시 함께 세운다**(§6.1).
- 비정상 종료(SIGKILL·OOM-kill)는 spill file 을 남기지만 기동 시 sweep이 회수한다. 그 회수 log 가
  뜨는 것 자체가 **직전 종료가 비정상이었다는 신호**다(§7.3).

**(b) 문서 함수 문장 — 문장당 유계**

Document Index 의 항목(이름·설명)은 RDB 에 있고 검색은 호출 때 Java 에서 한다(DuckDB file 도 확장도 없다). 서버가 푼
문서 함수 문장은 `DocumentSqlRunner` 가 **문장마다 새 in-memory DuckDB** 를 열어 돌린다. 연결은 `memory_limit`
(`quvi.document.sql.memory-limit`, 기본 `256MB`, **절대값만** — DuckDB 1.0.0 은 cgroup 을 읽지 못해 percent 표기가
host RAM 기준으로 풀린다, duckdb#15080)와 `threads=1` 을 받고 disk spill 은 꺼져(`temp_directory` 빈 값) 상한을 넘는 문장은
디스크로 내려가지 않고 메모리 부족으로 끝나며, 문장이 끝나면 닫힌다. 문장이 품는 것은 후보 행과 읽은 본문
조각뿐이라 이 항은 작다: 동시에 도는 문서 함수 문장 수 × 256MB 가 상한이고, 그 수는 동시 질문 수(`R`)를 넘지 않는다.

**(c) session 파일 작업 공간 — heap도 cgroup memory 도 아닌 disk**

대화에 올린 파일(`quvi.quvibot.workspace.dir`)은 disk 에 써 off-heap이다.
한도는 memory 가 아니라 작업 공간 disk 용량(보존 기간 `retention-days` 경과 파일 sweep으로 bounded).

---

## 4. memory 산정 공식

### 4.1 quvi-data Heap

```
Heap = V·C·800B                                       ← Code Mapping cache (공유, R_test 무관)
     + (R_total·E + R_test·(E+1))·min(Q,1,000)·1KB    ← SQL 결과 bounded 경로 (사용자+test)
     + R_proxy·min(Q,100,000)·1KB                     ← SQL 결과 full 경로 (PROXY)
     + (R_total + R_test)·3MB                          ← AgentState 대화이력
     + (R + R_test)·10MB                               ← in-flight 피크
     + N_bot·10MB + N_report·50MB + N_guard·15MB        ← 기타 agent (superposition 시)
     + 100MB                                           ← 고정
```

### 4.2 quvi-data Non-Heap / RSS / container

```
NonHeap  = U·5MB + R·1MB + 600MB
OffHeap  = C_fed · federation.duckdb.memory-limit  ( + 문서 함수 문장 ≤ R · document.sql.memory-limit, §3.9(b) )
RSS      = Heap·1.5 + NonHeap + OffHeap    (G1GC 복사/단편화 1.2~1.5배. -Xmx ≥ Heap·1.3)
```

> **cgroup 한도(`QUVI_MEMORY_LIMIT`)는 RSS 전체를 센다.** `-Xmx`는 Heap만 묶으므로
> `-Xmx = container 한도`로 두면 반드시 OOM-kill 된다. 배분 근거는 `/deploy-tuning` skill §1
> "Federation DuckDB out-of-core 설정 §2"의 산식이고, 그 산식의 분모는 **container 8G**다.

### 4.3 web_quvi

```
Heap = 0.7GB(고정) + N_report·128MB        ← dataset page buffer(최대 16000행 × parse/encode 3×, 와이드 row 포함 상한)
RSS  ≈ Heap·1.3 + ~1GB(고정 NonHeap)
```

> container 한도는 `WEB_MEMORY_LIMIT`(기본 1G) + `WEB_MAX_RAM_PERCENTAGE`(기본 75%)다.
> **`N_report`가 실제로 도는 배포는 1G로 부족하다** — 위 공식이 이미 그것을 말한다.

### 4.4 VM 총 memory

**cgroup 한도를 먼저 정하고, VM은 그 한도들을 담을 수 있게 잡는다** — 반대로 하면 한도가
호스트 RAM보다 커져 무효가 된다(§3.9(b)의 DuckDB 함정과 같은 실수).

```
QUVI_MEMORY_LIMIT = quvi_RSS 올림, 여유 ≥25%
VM_Memory         = QUVI_MEMORY_LIMIT + WEB_MEMORY_LIMIT + 0.6GB(OS·nginx)
                  + PG_RSS(metadata DB 동일 VM 시)
                  → 4GB 단위 올림
```

### 4.5 metadata DB (PostgreSQL)

quvi_* table + **spill된 SQL 결과(`quvi_text_store`)**. 내부 connection **20개(quvi-data 단독 —
web_quvi는 DB에 붙지 않는다)**.

| 항목 | 소규모 | 은행(일반) | 은행(대규모) |
|------|--------|------------|--------------|
| Mem | 2 GB | 4 GB | 4 GB |
| vCPU | 2 | 2 | 4 |
| Disk | 40 GB | 100 GB | **200 GB+** (spill+trace+orphan 증가분) |

> **Disk 상향 사유**: streaming spill로 대량 결과가 이 DB에 쌓인다. Q·동시성·orphan 정리 주기에
> 비례. orphan GC 미적용 동안은 보수적으로 크게 잡는다.

### 4.6 업무 데이터 DB (우리 소유 시)

**데이터 볼륨 D가 지배.** Query Guard 가 야간에 무거운 자동생성 분석query 를 지속 실행한다(connection당
최대 200 샘플 × U, execute 3-way 병렬, 각 30s timeout). 야간 idle이 아니라 분석 워크로드가 pool 로
도므로 work_mem·CPU·IO를 넉넉히.

| 데이터 D | Mem | vCPU | Disk |
|---|---|---|---|
| ~100 GB | 16 GB | 4 | D × 1.5 |
| ~1 TB | 32 GB+ | 8+ | D × 1.5 |

> Mem = shared_buffers(~RAM 25%) + work_mem×동시query(64~256MB/query × ~20) + connection.

---

## 5. scenario (worked)

### 5.1 입력값

| | 소규모 | 은행(일반) | 은행(대규모) | 극대규모 ceiling |
|-|--------|------------|--------------|------------------|
| R | 10 | 30 | 30 | 10 |
| R_total (=2R) | 20 | 60 | 60 | 15 |
| R_proxy | 0 | 0 | 0 | 10 (=R) |
| R_test | 0 | 0 | 0 | 16 (가정치) |
| C / version | 1,000 | 200,000 | 700,000 | 1,000,000 |
| V | 1 | 2 | 3 | 3 |
| E | 3 | 3 | 3 | 10 |
| Q | 500 | 5,000 | 10,000 | 30,000 |
| U | 5 | 15 | 30 | 20 |
| C_fed | 0 | 2 | 2 | 4 |
| N_bot/report/guard | 0 | 0 | 0 | 20/10/1 |

### 5.2 quvi-data Heap 계산

```
소규모:    1·1K·800B + 20·3·500·1KB + 0 + 20·3MB + 10·10MB + 100MB
         = 0.8 + 30 + 0 + 60 + 100 + 100 ≈ 291 MB

은행(일반): 2·200K·800B + 60·3·min(5K,1K)·1KB + 0 + 60·3MB + 30·10MB + 100MB
         = 320 + 180 + 0 + 180 + 300 + 100 ≈ 1,080 MB

은행(대규모): 3·700K·800B + 60·3·1K·1KB + 0 + 60·3MB + 30·10MB + 100MB
         = 1,680 + 180 + 0 + 180 + 300 + 100 ≈ 2,440 MB

극대규모(전 agent): 3·1M·800B + (15·10+16·11)·1K·1KB + 10·30K·1KB + 31·3MB + 26·10MB
                  + (20·10 + 10·50 + 1·15) + 100
         = 2,400 + 326 + 300 + 93 + 260 + 715 + 100 ≈ 4,194 MB
```

> 극대규모 열의 `R_test`=16은 **가정치**다 — 채점 동시성을 묶는 장치가 없다(§2.4). 이 열에서 사람이
> 고르는 값은 `C_fed`·`N_report`·`R`·`R_test` 넷이다.
>
> `R_proxy` 는 앞 세 열이 0(업무 DB 를 JDBC·BigQuery 로 붙인 배포)이고 ceiling 열만 `R` 전부를 PROXY 로 둔다.
> PROXY 로 붙인 배포는 앞 세 열에 `R_proxy × min(Q, 100,000) × 1 KB` 를 더한다 — 전부 PROXY 면 은행(일반)
> +150 MB, 은행(대규모) +300 MB 이고, 아래 표의 `QUVI_MEMORY_LIMIT`·VM 칸은 그래도 바뀌지 않는다.

### 5.3 결론 (필요 스펙)

| | 소규모 | 은행(일반) | 은행(대규모) | 극대규모 ceiling |
|-|--------|------------|--------------|------------------|
| quvi-data Heap (§5.2) | 0.29 GB | 1.08 GB | 2.44 GB | 4.19 GB |
| × 1.5 (GC 복사/단편화) | 0.44 | 1.62 | 3.66 | 6.29 |
| + NonHeap (`U·5 + R·1 + 600MB`) | 0.64 | 0.71 | 0.78 | 0.71 |
| + OffHeap (`C_fed × 1500MB`) | 0 | 3.00 | 3.00 | 6.00 |
| **= quvi-data RSS** | **~1.1 GB** | **~5.3 GB** | **~7.4 GB** | **~13.0 GB** |
| `QUVI_MEMORY_LIMIT` (RSS + ≥25%) | 2G | **8G** | **12G** | 20G |
| `-Xmx` (quvi-data, ≥ Heap×1.3) | 1g | 2g | 4g | 6g |
| `QUVI_CPU_LIMIT` | 2 | 2 | 2 | 4 |
| web_quvi RSS / `WEB_MEMORY_LIMIT` | ~1.0 GB / 1G | ~1.0 GB / 1G | ~1.0 GB / 1G | ~3.6 GB / 4G |
| **VM Memory** (한도 합 + 0.6GB, 4GB 올림) | **4 GB** | **12 GB** | **16 GB** | **28 GB** |
| metadata DB Mem/Disk | 2 GB / 40 GB | 4 GB / 100 GB | 4 GB / 200 GB | 16 GB / 500 GB |
| Disk (app VM) | 20 GB SSD | 40 GB SSD | 80 GB SSD | 100 GB SSD |

> 한도는 RSS 위에 **25% 이상 여유**를 두고 잡았다 — §7.3의 감시 임계가 80%라, RSS가 한도의 80%에
> 닿는 순간부터는 정상 운영이 아니라 경보 상태이기 때문이다. **compose 기본값 8G/2는 위 표의
> "은행(일반)" 한 칸**이고, 나머지 칸은 `.env`로 세워야 한다.

> ⚠️ **VM 총량의 절반 가까이가 off-heap DuckDB다**(§3.9). **federation을 쓰지 않는 배포
> (`C_fed`=0)는 그 항이 통째로 빠진다** — 은행(일반) 기준 RSS 2.3 GB, VM 8 GB. 견적이 갈리는
> 첫 분기는 "federation을 켜는가"이지 사용자 수가 아니다.
>
> ⚠️ **`QUVI_CPU_LIMIT` 2는 하한이다.** 1로 내리면 JVM ergonomics가 server-class 판정(≥2 hw
> thread)에 미달해 G1 대신 SerialGC를 고르고(entrypoint는 GC를 명시하지 않는다), federation
> DuckDB의 `threads=0`(auto)도 1 thread 가 된다. §8.

### 5.4 한계당 단가 — "동시성을 늘리면?"

공식이 전 동시성에 선형이라 상한은 "허용 동시성 × 단가". +1당 memory:

| +1 | quvi-data | web_quvi | 합 |
|----|------|----------|-----|
| **federation Query Scope (C_fed)** | **+1,500 MB (off-heap)** | — | **~1.5 GB** ← 최대 |
| **reportAgent (N_report)** | +50 MB | **+128 MB** | ~180 MB |
| user nl2sql (R) | +(3 + E·1MB + 10) ≈ +16 MB | — | 16 MB |
| Eval 실행 (R_test) | +(3 + (E+1)·1MB) ≈ +14 MB | — | 14 MB |
| Query Guard (N_guard) | +15 MB | — | 15 MB |
| 콘솔 대화 (N_bot) | +10 MB | — | 10 MB |

> **단가 1위는 federation Query Scope다** — 2위(reportAgent 180 MB)의 8배이고, 동시에
> **상한 장치가 꺼져 있는 유일한 축**이다(`max-concurrent-scopes` 기본 0). 견적을 키우는 주
> 동인은 동시 federation 조인 수다.

---

## 6. 개선 권장사항

### 6.1 즉시 (P0)

| 항목 | 상태 | 조치 |
|------|------|------|
| JVM heap 명시 설정 | ⚠️ 부분 | 노브(`QUVI_MAX_RAM_PERCENTAGE` → `JAVA_MAX_RAM_PERCENTAGE`) 제공. **기본 25.0 은 종전 ergonomic 값과 같아** "25%만 쓴다"는 증상 자체는 그대로다 — 8G container 에서 heap 2G. 값 상향은 배포처가 §7.1 표대로 정하되 `FEDERATION_DUCKDB_MEMORY_LIMIT` 를 함께 내려야 한다 |
| `max-concurrent-scopes` 기본 무제한 | ⚠️ | 단가 1위 축에 상한이 없다(§5.4). `slice.max-rows`를 올리는 배포는 **반드시** 함께 세운다 |
| spill orphan GC (`quvi_text_store`) | ❌ | 실패·비대표 spill 행 정리 → metadata DB disk 안정화. §3.9의 DuckDB file sweep과 다른 건이다 |
| C·V 파악 | — | `count(*) FROM quvi_code_auto_value` + active main 의 수기 값 수 + cache 엔트리 모니터링 |

### 6.2 중기 (P1)

| 항목 | 상태 | 조치 |
|------|------|------|
| stale version cache GC | ❌ | 상주 version LRU eviction — `C×V`가 heap 지배항이라 V 누수가 곧 heap 누수다 |
| 사용자별 HikariCP pool eviction | ❌ | `dataSourceCache` LRU (U가 단조 증가) |
| `WEB_MEMORY_LIMIT` 1G vs reportAgent | ❌ | §4.3 공식상 `N_report` 를 쓰는 배포는 1G 부족 — 티어별 기본값 분리 |

---

## 7. 운영 설정

### 7.1 -Xmx 설정표 (Q≤5,000, E=3, V=2)

| R \ C·V | ≤100K | ≤400K | ≤1.4M | ≤3M |
|---------|-------|-------|-------|-----|
| ≤10 | 1g | 1g | 2g | 2g |
| ≤30 | 1g | 2g | 4g | 4g |
| ≤50 | 2g | 2g | 4g | 6g |
| ≤100 | 3g | 4g | 6g | 8g |

> **C·V가 -Xmx의 주 동인**(spill 이후 Q는 거의 무관, min(Q,1K)). 단 Q↑는 metadata DB disk를 키운다.
> **이 표는 heap만 정한다** — container 한도는 여기에 NonHeap과 off-heap DuckDB를 더해야 한다(§4.2).
>
> 표는 절대 heap 이고 container 는 비율로 뜬다 — `QUVI_MAX_RAM_PERCENTAGE = 표값 ÷ QUVI_MEMORY_LIMIT × 100`
> (8G container 에 2g → 25, 4g → 50). 기본 25 는 §7.2 의 DuckDB 몫 산정과 맞물려 있어 짝으로 움직인다.

### 7.2 현재 설정 (실제 값)

```yaml
# quvi-data/src/main/resources/application.yml
spring:
  datasource.hikari: { maximum-pool-size: 20, minimum-idle: 2, leak-detection-threshold: 60000 }
  task.scheduling.pool-size: 4
app:
  workflow: { agent-state-expiry-ms: 600000, cleanup-interval-ms: 300000 }
  db-pool: { maximum-pool-size: 10, minimum-idle: 2 }      # 사용자별 외부 DB 풀
  websocket: { text-buffer-size: 1048576 }
  nl2sql:
    result-inline-threshold-rows: 1000          # spill 임계
    streaming-spill-enabled: true               # Layer A on
  federation:
    duckdb:
      memory-limit: 1500MB                      # per-instance, 절대값(percent 금지)
      temp-directory: ""                        # container 는 Dockerfile ENV /app/federation-spill
      max-temp-directory-size: 5GB              # per-instance
      threads: 0                                # 0 = 코어 수 auto
    max-concurrent-scopes: 0                    # ⚠️ 0 = 무제한 (§6.1)
    slice: { max-rows: 100000 }
quvi:
  document: { sql: { memory-limit: 256MB } }   # 문서 함수 문장당 DuckDB 메모리 상한 (§3.9(b))
```

```bash
# quvi-data/entrypoint.sh (현재) — 힙은 고정 -Xmx 가 아니라 비율이다. container 한도가 배포처마다
# 4G~16G 로 갈려 절대값은 그중 하나에서만 맞고 나머지에서는 조용히 과·소 할당이 된다.
exec runuser -u appuser -- java \
    -XX:MaxRAMPercentage=${JAVA_MAX_RAM_PERCENTAGE:-25.0} \   # Dockerfile ENV 기본 25.0
    --add-opens=java.base/java.nio=ALL-UNNAMED \
    -Djava.net.preferIPv4Stack=true \
    ${JAVA_GC_LOG_OPTS} \        # 기본 -Xlog:gc:stdout:time,uptime
    ${EXTRA_JAVA_OPTS} \         # EGRESS_INSECURE_TLS 시 hostname 검증 off
    -jar app.jar
```

```yaml
# docker-compose.yml — container 한도
quvi:      { memory: ${QUVI_MEMORY_LIMIT:-8G}, cpus: ${QUVI_CPU_LIMIT:-2} }
web-quvi:  { memory: ${WEB_MEMORY_LIMIT:-1G},  cpus: ${WEB_CPU_LIMIT:-1},
             JAVA_MAX_RAM_PERCENTAGE: 75.0 }
```

> **비대칭 주의**: `web-quvi`에는 `JAVA_MAX_RAM_PERCENTAGE`가 있고 **`quvi`(quvi-data)에는 없다.** 그래서
> `QUVI_MEMORY_LIMIT`를 올려도 quvi-data heap 은 container 의 25%에 묶여 따라오지 않는다(§6.1 P0).

### 7.3 모니터링

| 메트릭 | 임계 | 조치 |
|--------|------|------|
| JVM heap used / max | >80% | -Xmx 증가 또는 C·V 검토 |
| container RSS / `QUVI_MEMORY_LIMIT` | >80% | off-heap DuckDB 의심 — §3.9 |
| `CodeMappingService` cache 엔트리 수 | > V×3 | stale version 누적 — eviction |
| `quvi_text_store` 행/크기 증가율 | 급증 | spill orphan 누적 — GC(§6.1) |
| activeAgentWorkflows | > (R+R_test)×3 | AskUserQuestion 빈도/TTL |
| HikariCP active | >80% | pool 크기 |

**기동 log 로만 보이는 신호** (메트릭에 안 잡힌다):

| log | 의미 |
|------|------|
| `[federation] 이전 기동의 spill 잔해 회수 - files=…` | **직전 종료가 비정상**(OOM-kill 의심). 반복되면 `QUVI_MEMORY_LIMIT`/`FEDERATION_DUCKDB_MEMORY_LIMIT` |
| `[federation] DuckDB substrate PRAGMA 설정 - …` | 설정된 spill 값. `temp_directory=(spill 끔)` 이면 in-memory 동작. Query Scope 연결마다의 적용 실패는 `PRAGMA 미적용` WARN |
| `[federation] 동시 Query Scope 상한 - N` | `C_fed` 바운드 활성. **없으면 무제한** |

---

## 8. CPU / thread

**`QUVI_CPU_LIMIT` 2가 하한이다.** cgroup `cpus`는 코어 수가 아니라 CFS quota지만, container 인지
JVM의 `availableProcessors()`가 그 quota를 그대로 읽는다. 1로 두면 셋이 동시에 무너진다:

1. **G1 대신 SerialGC** — HotSpot의 server-class 판정은 "≥2 hw thread AND ≥1792MB"이고,
   `entrypoint.sh`는 GC를 명시하지 않아 ergonomics에 맡긴다.
2. **`ForkJoinPool.commonPool` parallelism 0** (`availableProcessors()-1`) — 호출 thread 인라인 실행.
3. **federation DuckDB `threads=0`(auto)이 1** — `C_fed`≈2 전제의 동시 조인이 직렬화된다.

CPU 부하 자체는 낮다(I/O wait 지배). 병목은 코어가 아니라 **thread 수와 그 stack**이다(§3.6).

---

## 부록: code 근거

| 항목 | 위치 | 비고 |
|------|------|------|
| code mapping cache | `service/sl/codemapping/CodeMappingService.java:44,47,50` | 명시적 무효화 |
| CodeRetriever index/shallow copy | `service/sl/codemapping/CodeRetriever.java` | inner Map 공유 |
| streaming spill 경로 / 게이트 | `ExecuteSqlHandler` `shouldStreamSpill` | EXECUTE + JDBC(비 PROXY) + enabled |
| inline threshold | `application.yml` `result-inline-threshold-rows:1000`, `Nl2sqlResultStorageService` | chat turn 포함 모든 turn 이 같은 값 |
| spill 저장소 | `Nl2sqlResultStorageService` → `quvi_text_store` | namespace `exec:<i>:row:N` |
| I5 truncate 금지 | `ExecuteSqlHandler` | `nl2sql_runtime.md I5` |
| federation streaming 2갈래 | `FederationQueryExecutor.java:170-176` | JDBC main · BigQuery |
| federation PRAGMA / spill sweep / scope permit | `FederationSubstrate.java:67,124,137,521` | `SPILL_FILE_PREFIX`, `scopePermits` |
| 문서 함수 문장 연결 | `service/document/DocumentSqlRunner.java` `run` | `memory_limit`(절대값) · `threads=1` · external access 차단 |
| registry / TTL | `Nl2sqlWorkflowRegistry.java:71,182,196` | 완료 즉시 제거, AskUserQuestion 10분 |
| append-only 대화 | `ToolCallingAgentContext` | 상한 없음 |
| executor | `config/AsyncExecutorConfig.java` | dbExecutor 10/50 |
| 설정 기본값 | `QuviSettingDefaults` | `AGENT_MAX_ITERATIONS=10` |
| TYPE_FORWARD_ONLY / setMaxRows | `SqlExecutor` | 행당 1KB / federation maxRows+1 |
| container 한도 | `docker-compose.yml` `quvi`(quvi-data) `deploy.resources.limits` | 8G / 2 cpus |
