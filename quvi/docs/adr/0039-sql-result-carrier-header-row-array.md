# 0039. SQL 결과 캐리어 — header+row-array 단일화, Arrow는 federation 적재 경계에 유보 — Decision Record

> Date: 2026-07-03
> 영향 도메인: nl2sql_runtime, federation, custom_api, test_infrastructure

## 1. 맥락 / Context

quvi는 SQL 실행 결과를 단일 형태 — 행마다 `Map`을 묶은 `List<Map<컬럼,값>>`(row-major) — 로
받아 전체에 흘린다. 이 형태가 옳은지는 *소비처에서 역산*해야 할 열린 질문이었다
(선행 [ADR 0038](0038-sql-result-columnar-arrow-interchange.md)이 "Arrow를 columnar-native 경계에
채택"으로 이 열린 질문을 측정 없이·두 결정을 뭉쳐 조기에 닫았다가 **철회**됨). 재개된 논의는
소비처 전수 census를 채택 전제로 완성하고, "row(`List<Map>`) vs columnar(Apache Arrow)" 이분법을
**세 후보 — `List<Map>` / header+row-array / Arrow —** 로 교정한 뒤, 결정 기준을 코드 수정 비용이
아니라 **변경 전후의 intrinsic 리소스(메모리·연산)와 런타임 안전성**에 두고 수렴했다.

핵심 발견:
- **columnar를 native로 소비하는 소비처는 DuckDB(federation) 하나뿐**이다. 나머지는 전부 셀을
  JVM scalar로 꺼내 쓴다(직렬화·row 순회·eval 비교). Arrow columnar 버퍼는 native 소비자에게만
  이득이고, 셀 단위 unpack 소비자에겐 decode 비용만 얹는 순손해다.
- eval(agent-test 결과 비교, `SqlResultEvaluator`)은 columnar-*favoring*(컬럼 벡터 비교)이지만
  비교 자체가 JVM-side scalar(`toString()`/`parseDouble`/정렬)라 **on-heap columnar 자리**다 —
  Arrow를 주면 셀마다 decode해 다시 박싱하므로 반생산적. 컬럼 벡터 추출도 header+row-array의
  positional 인덱싱이 현행 `List<Map>`의 per-cell `row.get(colName)` 해시 조회보다 빠르다.

## 2. 결정 / Decision

이 결정은 그 탐색이 드러낸 **두 개의 직교 결정**을 분리해 각각 닫는다.

**결정 A — 내부 SQL-결과 캐리어 = header+row-array. (즉시 채택.)**
내부 표현을 **header+row-array**로 단일화한다 — 컬럼명·타입을 결과 본문과 분리해 1회 factoring한
헤더(`columns[]`+`types[]`) + positional 행 배열(row 본문). `List<Map>`은 이 형태에 **모든
intrinsic 축에서 지배당하는 legacy form**으로 취급하고, 새 코드는 header+row-array를 캐리어로 쓰며
기존 `List<Map>` 경로는 접점을 지날 때 이행한다(일괄 refactor는 구현 순서 문제이지 이 결정의 대상이
아니다). Arrow도 이 자리를 이기지 못한다 — 아래 §3.

**결정 B — off-heap columnar(Apache Arrow)는 캐리어로 상시 채택하지 않는다. federation 적재
경계 단일 지점에 국한하고, 도입은 유보한다. (유보 결정.)**
Arrow는 **federation ingest 한 곳**(DuckDB `registerArrowStream` → `CREATE TABLE … AS SELECT`
zero-copy columnar scan)에만 둔다. 그리고 **지금은 도입하지 않는다** — 트리거는 *federation 부하
증가*다. 그전까지 federation도 현행 행-batch INSERT 적재(`federation.md` I11.1)를 유지하고,
전 경로가 header+row-array로 통일된다. columnar-native 소스(BigQuery Storage Arrow 등)가 federation
으로 갈 때만 소스~DuckDB를 Arrow end-to-end로 흘려 row carrier를 우회할 수 있으나, 그 Arrow도
federation 경로 안에 갇힌다(같은 소스가 row 소비처로 가면 ingest에서 header+row-array로 하강).

**버린 것:**
- **전면 Arrow(pervasive columnar carrier)** — frequent-small·row-shaped 소비가 지배적인 워크로드에
  이득 없는 비용을 전역에 깐다(§3).
- **`List<Map>` 유지** — header+row-array에 모든 축에서 진다(§3).
- **custom wire(Q1) 즉시 변경** — 아래 §4 custom_api. 방향만 결정, 실행은 유보.

## 3. 근거 / Why

**(1) 소비처 census — columnar가 이득인 곳은 하나.** SQL 결과 소비처를 조작(operation) 기준으로
분류하면 record 순회·직렬화·schema-only·persistence/paging·eval·engine-ingest. 이 중 columnar
버퍼를 *native로 훑는*(JVM으로 셀을 꺼내지 않는) 소비자는 **federation의 DuckDB 하나**다. 나머지는
전부 셀을 JVM scalar로 꺼내므로 columnar packing 이득을 native로 못 받는다.

**(2) 캐리어 승부는 compactness가 아니라 alloc 모델에서 갈린다.** Arrow가 header+row-array보다
*더* compact하다(컬럼별 primitive 연속 패킹, boxing 없음). 그런데도 캐리어로는 header+row-array가
이긴다 — 축이 다르기 때문이다:
- **size 축**은 대량에서만 지배하고, 거기서 Arrow가 이긴다 → **federation(bulk)**.
- **alloc 모델 축**은 frequent-small에서 지배하고, 거기서 on-heap이 이긴다 → **공통 경로**.
  on-heap은 young-gen TLAB 포인터 bump(수 ns, 락·syscall 없음) + "execute→format→discard" 수명이면
  *죽은 young 객체 회수 비용 0*. off-heap Arrow는 arena 할당 + **매 쿼리 명시 release**를 request
  스레드에서 지불, 게다가 작은 N에서는 컬럼당 고정 버퍼(validity/offset/data, 2^n 반올림)가
  amortize되지 않아 **오히려 더 크다**. quvi 워크로드(NL2SQL: 작은~중간 결과를 row-shaped로 표시)는
  frequent-small이 다수라 alloc 모델 축이 지배한다.

**(3) header+row-array ▷ `List<Map>` — 모든 축에서.** `List<Map>`은 행마다 컬럼 키를 반복하고
HashMap 구조(Entry·bucket)를 얹어 대량에서 가장 무겁고, 컬럼/타입 헤더를 map key로 인라인해 타입을
잃고(decimal/timestamp), 빈 결과에선 컬럼 자체를 모른다(첫 행 keySet 재구성 실패). header+row-array는
(a) 헤더 1회 factoring으로 메모리·타입 정밀도·빈-결과 스키마를 동시에 해결(= 정확성, 결정 A의 값),
(b) positional 접근으로 컬럼 추출이 해시 없이 빠르며(eval 실측 이득), (c) on-heap이라 GC-safe. custom
경로의 메타데이터 부재(federation/streaming/validate 배제)도 이 헤더가 푼다.

**(4) Arrow를 federation *한 곳*에만 두면 이득과 안전이 한 점에 몰린다.** Arrow buffer 관리
난이도는 buffer 수명 **span에 비례**한다 — async(Mono/Flux)·retry·cache·multi-hop을 캐리어로 건너면
소유권이 분산 문제가 되지만, federation ingest는 동기·로컬·단일 스코프다. `registerArrowStream` →
CTAS는 DuckDB native 저장으로 **복사 후 Arrow 즉시 release** → 수명이 "federation 전체"보다도 짧은
*소스당 ingest-scan 창*이고, try-with-resources + RootAllocator 누수 리포트로 관리가 사실상 사라진다.
즉 대량(size 이득)이면서 짧은-경계(안전)라 Arrow의 압축 이득이 lifecycle 세금 없이 실현되는 유일한
지점이 federation이다. eval은 columnar-favoring이지만 native 소비가 아니라(scalar unpack) Arrow가
손해 → on-heap columnar. code mapping은 약한 columnar-friendly(컬럼 단위 exact-hash 치환)로 Arrow 불요.

**(5) 왜 B를 지금 도입하지 않고 유보하나.** (i) federation을 안 쓰는 배포 고객이 많다(아키텍트
전언) — 그 배포엔 유일한 native-columnar 소비자가 없어 Arrow 이득이 0. (ii) 현행 federation 행-적재
(I11.1, bounded-heap streaming)가 정확성·안전성을 이미 만족한다. (iii) Arrow 의존성(`arrow-vector`
off-heap + `arrow-c-data`/`arrow-memory`, air-gap 벤더링)은 CLAUDE.md 보수적 의존성 정책과 상충하는
실체 비용이라, 이득이 실측되는 시점(federation 부하 증가)까지 의존성 표면을 늘리지 않는다. capability는
확인됨(`duckdb_jdbc` 1.0.0에 `registerArrowStream` 실재) — buildability가 아니라 **타이밍**의 유보다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md`** — 캐리어 invariant 신설(**I9**): SQL 결과는 컬럼명·타입을 결과 본문과
  분리한 명시 메타로 들고 다니며, 소비처는 첫 행 keySet 재구성으로 스키마를 도출하지 않고, 0행
  결과도 컬럼·타입 스키마를 보존한다. (결정 A를 비즈니스 invariant로 — 표현형 "header+row-array"는
  구현, 여기선 그 형태가 보장하는 *정확성*을 못박는다.)
- **`federation.md`** — federation 적재의 columnar/Arrow zero-copy 경로는 *유보*다. 적재
  *메커니즘*(행-INSERT vs Arrow)은 §6이 이미 "코드 결정"으로 비운 자리이므로 spec 본문 invariant를
  바꾸지 않는다 — I1(result-set metadata 1차 타입원)·I2(무손실)·I4(parameterized/Appender)·I11(단일
  materialize 경로)·I11.1(bounded-heap)은 Arrow 도입 후에도 불변이다. §6에 유보 근거를 이 ADR로
  cross-ref한다.
- **`custom_api.md`** — §4.A wire의 `data: List<Map>`를 columns+types 노출로 올리는 것(Q1)은
  **방향만 결정**(캐리어와 정합 + federation/streaming/validate 자격 해소)하고, 실행은 외부 계약
  변경(I3: variant당 canonical wire)이라 **customer 조율까지 유보**한다. Open questions에 이 ADR로
  포인터를 남긴다.
- **`test_infrastructure.md`** — eval(`SqlResultEvaluator`)은 on-heap columnar 소비(JVM-side scalar
  비교)로 확정 — Arrow 캐리어를 eval에 끌어들이지 않는다. 캐리어가 header+row-array면 eval의 컬럼
  벡터 추출이 현행 `List<Map>` per-cell 해시 조회보다 빠르다(positional). spec 본문 변경 없음(구현
  세부) — 이 ADR이 소유하는 결정 서사.

## 5. 의도된 비대칭 / 예외

- **Arrow가 federation ingest 한 곳에만 존재.** 코드만 보면 "columnar가 좋으면 왜 다른 대량 경로
  (CSV·spill)엔 안 쓰나"로 보이지만, 의도다 — 그 경로들은 셀을 JVM scalar로 꺼내는 row-terminal
  소비라 Arrow가 decode 비용만 얹는다. off-heap을 단일 경계에 가둬 air-gap/의존성 표면을 최소화한다.
- **같은 소스가 목적지에 따라 다른 형태로 하강.** columnar-native 소스(BQ Storage Arrow)가 federation
  으로 가면 Arrow end-to-end(row carrier 우회), 같은 소스가 row 소비처(표시·직렬화)로 가면 ingest에서
  header+row-array로 하강한다. Arrow의 존재는 "columnar 소비자(=federation)로 가는 경로"에만 국한된다.
- **Arrow가 더 compact한데 캐리어는 header+row-array.** 코드만 보면 "더 작은 표현을 왜 기본으로
  안 쓰나"로 보이지만, compactness(size 축)는 bulk에서만 지배하고 캐리어 승부는 frequent-small의
  alloc 모델 축에서 갈린다(§3-(2)). 두 축의 승자가 다르다.

## Appendix

### Changelog
- **2026-07-03** — 신규 작성(채택). 철회된 ADR 0038의 A/B 직교 분해를 계승해
  A(header+row-array 캐리어)를 즉시 채택, B(Arrow columnar-path)를 federation 적재 경계 단일 지점에
  국한하고 부하 증가 트리거까지 유보. eval=on-heap columnar 확정.
