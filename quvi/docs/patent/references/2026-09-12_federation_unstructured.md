# 선행기술 조사 — 비정형 지식 + 이종 소스 연합

> 조사일: **2026-09-12**. 웹 검색 기반 **1차 스크리닝**이며 정식 선행기술조사가 아니다 (한계는 맨 끝).
> 조사 범위: `docs/spec/federation.md` + `docs/spec/unstructured_element.md` 조합.
> 이 조사로 쓴 청구항: `../claims/federation_unstructured_knowledge.md`

---

## 1. 🟡 인접 선행기술 — 회피 가능하나 청구항 좁히기 필요

### 1.1 Tableau (Salesforce) — federated query optimization

| | |
|---|---|
| 문헌 | [US11636108B1](https://patents.google.com/patent/US11636108B1/en), [US12099506B2](https://patents.google.com/patent/US12099506B2/en) |
| 양수인 | Tableau Software LLC |
| 우선일 | **2019-03-18** |

**청구 1 요지**: 여러 데이터 소스 각각을 federation engine 후보로 두고 복수의 연합질의 계획을 생성 → 각 계획에 대해 **remote cost / local cost / data transfer cost** 특징벡터 구성 → 회귀모델을 훈련해 런타임 예측 → 최적 federation engine 선택.

**대비**: QUVI는 **중립 기판(임베디드 DuckDB) 고정**이라 *엔진 선택이라는 단계 자체가 없다*. 구성이 다르다.

**주의**: *"비용 추정으로 federation을 제어한다"* 는 상위 개념은 선점돼 있다.
- ❌ 예산 청구항을 **"비용/런타임 예측"** 으로 쓰면 저촉 위험
- ✅ **"초과를 의미 어휘(semantic vocabulary)의 rewrite signal로 반환하여 에이전트가 해당 추출을 좁히고 push-down을 늘리도록 강제"** + **"예산은 load에만 걸리고 read에는 걸리지 않아 초과 추출도 질의에는 응답"** + **"거부는 도구 실패가 아닌 성공 응답의 필드이며 정확한 총 행수를 보고"** 로 좁히면 구별됨

### 1.2 Palantir — 온톨로지 흡수 계열

| 문헌 | 내용 |
|---|---|
| [US10614086B2](https://patents.google.com/patent/US10614086) | Orchestrated hydration of a knowledge graph |
| US20250077899A1 | data hydration — source graph → domain graph 2단 변환, 컴파일러 기반 매핑 프로파일 |
| [US9589014B2](https://patents.google.com/patent/US9589014B2/en) | Creating data in a data store using a dynamic ontology |

**대비**: 비정형 포함 모든 타입을 **온톨로지로 흡수**하는 방향. QUVI는 **정반대** — 조인 경로에서 명시적으로 배제한다.
→ 저촉 위험이 낮을 뿐 아니라, **"업계는 흡수로 가는데 우리는 배제를 택했다"가 진보성 논거로 쓸 수 있는 대비**다.

### 1.3 ⚠️ 가장 위협적인 두 건 — 청구항 전문 확인 필요

| 문헌 | 검색에 걸린 문구 | 위협 대상 |
|---|---|---|
| [US8914414B2](https://patents.google.com/patent/US8914414B2/en) — *Integrated repository of structured and unstructured data* | *"identifiers can include **row identifiers** identifying a row of data in the relational database"* | **row key** (한 행 = 한 origin) |
| [US9367610B2](https://patents.google.com/patent/US9367610B2/en) — *Knowledge registry systems and methods* | 온톨로지 엔티티 ↔ **DB 컬럼 식별자** 매핑, 수집 레코드에 row identifier | **지정 단위=컬럼 / 소스 단위=행 분리** |

이 둘이 청구항 1의 "각 행을 개별 원천으로 등록"과 청구항 2(행 키 좌표)에 가장 가깝다. **정독 필요.**

---

## 2. 🟢 검색 범위에서 비어 보이는 자리

> **비정형 데이터 컬럼을 에이전트 스키마에서 제외하고, 그로부터 생성되어 원천 변경에 따라 갱신되는 지식 문서를 데이터베이스 추출과 동일한 적재 경로로 조인 엔진에 적재한다.**

이 구성의 특허를 찾지 못했다. 업계가 전부 반대 방향이라는 것이 방증이다:

| 진영 | 비정형 처리 방향 |
|---|---|
| [Microsoft Fabric DW](https://blog.fabric.microsoft.com/en-us/blog/working-with-unstructured-text-in-fabric-data-warehouse-with-built-in-ai-functions-preview/) | 컬럼에 AI 함수를 **직접** |
| Snowflake Cortex AISQL / BigQuery AI | 동일 |
| Palantir | 온톨로지로 **흡수** |
| 통상의 ETL | 추출 → 필드 매핑 → join/aggregate |
| **QUVI** | **배제하고 파생물로 참여** |

체크섬 증거 규칙(테이블 전역 집계를 변경 토큰으로 **명시 거부**)과 load 네임스페이스 분리도 유사 구성이 검색되지 않았다.

---

## 3. 특허는 아니나 진보성 공격 재료가 되는 문헌

| 문헌 | 공개 | 위협 |
|---|---|---|
| [arXiv:2605.27785 — *A Query Engine for the Agents*](https://arxiv.org/pdf/2605.27785) (Kenny Daniel, Hyperparam) | **2026-05-28** | 에이전트용 쿼리 엔진, **로컬 materialize(DuckDB-WASM)**, **row limit를 에이전트 피드백으로 사용**. 우리 예산-리라이트 축과 개념적으로 가장 근접하다. 다만 클라이언트 사이드 Iceberg/Parquet 대상이며 이종 백엔드 federation은 아닌 것으로 보임 (원문 정독 필요) |
| [FDABench](https://arxiv.org/pdf/2509.02473), [AgenticDataBench](https://arxiv.org/pdf/2607.01647), AgenticData, [Data Agents: Levels, SOTA, Open Problems](https://arxiv.org/html/2602.04261v1) | 2025–2026 | **"이종 데이터 위 데이터 에이전트"가 이미 벤치마크를 가진 연구 카테고리.** 상위 개념으로 청구하면 자명성 공격을 받는다 |
| [QUITE](https://arxiv.org/html/2506.07675v3) | 2025-06 | LLM 에이전트 기반 쿼리 리라이트 |
| [Mallet](https://dl.acm.org/doi/10.1145/3663742.3663973) | 2024 | LLM 규칙 생성 기반 SQL dialect 번역 — 우리가 *삭제한* 방향의 선행기술 |

---

## 4. 이 조사의 한계

- 웹 검색 기반 스크리닝이다. **KIPRIS 미검색**, 청구항 전문 검색 아님.
- **미공개 출원(출원 후 18개월 비공개)은 원리적으로 잡히지 않는다.**
- Google Patents를 웹 검색 경유로 접근해 커버리지가 얕다.
- 일본·중국 문헌 미검색.
- **정식 선행기술조사를 대체하지 않는다.** 위 리드를 변리사에게 넘기는 용도다.
