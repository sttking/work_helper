# 0001. SMQ (Semantic Model Query) IR 폐기 — Decision Record

⚠️ **Partially superseded by ADR [fjeyzg](fjeyzg-the-system-stops-converting-literals-the-agent-writes-code-values.md)** (2026-12-04) — §5 `code_mapping.md` 항목의 "시스템이 유사도 검색으로 자연어 literal 을 codeValue 로 변환": 시스템은 literal 을 바꾸지 않는다. agent 가 `RetrieveCodeMapping` 으로 후보를 받아 골라 코드값을 쓴다. 유사도 검색은 후보를 좁히는 데 남고, SMQ 폐기와 FixSmqRule 폐기는 그대로 유효하다.

> Date: 2026-05-08 (결정) / 2026-05-10 (마지막 보강)
> 영향 도메인: nl2sql_runtime, semantic_layer, code_mapping, pipeline, quvibot, sl_version, trace, test_infrastructure
> Changelog: Appendix 참조.

## 1. 목적 / Why

본 spec은 일반적인 invariants/contracts 문서가 아니라 **결정 기록(Architecture Decision
Record)**이다. NL2SQL 파이프라인의 핵심 IR이었던 **SMQ(Semantic Model Query)를 폐기하기로
한 결정**을 단일 출처로 박는다. 다른 spec들은 본 결정을 ground truth로 받아들이고, 자기
도메인에서 그 결과로 무엇이 invariant가 되는지를 따로 정착한다.

이 결정 기록이 별도 spec으로 존재해야 하는 이유: SMQ의 폐기는 표면 변경이 아니라 NL2SQL
설계의 근본 가정 변경이다. "왜 SMQ가 있었나"를 모르고 코드베이스에서 SMQ를 보는 사람은
"이 IR이 LLM 한계에 대응한 *결정의 산물*이었다"는 맥락을 잃기 쉽고, 이전 결정의 맥락을
잃으면 새 결정도 같은 함정에 빠진다.

## 2. 결정 요약

- **결정**: SMQ를 NL2SQL의 IR로 사용하지 않는다. AGENT는 자연어 질문 + Semantic Layer 카탈로그
  context를 받아 raw SQL을 직접 작성·실행·재시도한다.
- **시점**: 2026-05-08 결정. 코드/스키마 정리는 후속 PR.
- **연계**: 같은 시점에 WORKFLOW mode + SmqTest 도메인이 별개 결정으로 폐기됨
  (`docs/spec/test_infrastructure.md`, `docs/spec/quvibot.md`의 changelog 참조). 두 결정은
  독립적이지만 정리 PR은 함께 진행.

## 3. SMQ가 존재했던 이유 — 탄생의 맥락

SMQ는 NL2SQL 파이프라인이 처음 만들어진 시점의 **LLM 능력 한계**를 보완하기 위한 IR이었다.
구체적으로:

- **당시 LLM은 복잡한 SQL을 한 번에 정확히 작성하지 못했다.** 다중 JOIN, 윈도우 함수, dialect
  특이 문법, 식별자 정확성에서 신뢰할 수 없는 결과를 냈다.
- **SMQ는 이 한계를 IR-기반 컴파일로 해결했다.** LLM은 전체 SQL을 작성하는 대신 SMQ —
  `select` / `group_by` / `where` / `order_by` / `joins` / `limit` 6개 필드 중심의 단순 JSON
  IR — 만 작성하고, **engine의 SmqToSql 컴포저가** 12-단계 파이프라인 (Proj/Agg/Deriv 3-layer
  CTE)으로 dialect 정확성·JOIN 경로·집계 패턴을 책임지고 컴파일했다.
- **이를 위해 SMQ는 의도적으로 표현력을 제한했다.** 식별자를 `ModelName__elementName` /
  expression bare name으로 좁혀 raw 컬럼·테이블·alias 사용을 차단했고, FROM 절을 노출하지
  않으며, default-join을 engine이 자동 적용해 LLM이 JOIN 그래프를 직접 그릴 필요를 없앴다.

이 trade-off는 그 시점에 정당했다. **표현력을 깎고, 이 시스템에만 있는 문법을 하나 더
늘리는 대가로 정확성을 얻었다.** 단순한 조회는 SMQ로 충분히 풀렸고, 복잡한 패턴은 *agent가
SMQ 결과 SQL의 컬럼 표현식·JOIN 패턴을 학습한 뒤 최종 SQL을 직접 조합하는*
convention(`SubmitFinalSql`)으로 우회했다. 다만 두 대가의 청구서가 같은 시점에 오지는
않았다 — 표현력은 처음부터 알고 깎은 것이었지만, **"문법을 하나 더 늘렸다"는 쪽의 비용은
운영이 쌓인 뒤에야 드러났다**(§4).

## 4. SMQ를 폐기하는 이유 — 관리 부담이 먼저다

폐기 결정을 이끈 것은 **관리 부담**이다. 표현력 ceiling은 그 다음 문제이고, LLM 능력 향상은
폐기의 *이유*가 아니라 폐기를 가능하게 한 *배경*이다. 이 순서를 뒤집어 읽으면("LLM이 좋아져서
IR을 버렸다") 다음에 또 사설 IR을 도입할 때 같은 함정에 빠진다 — 판단 기준은 모델 성능이
아니라 **"이 문법을 읽고 써야 하는 주체가 몇이고, 그들이 그걸 감당하는가"** 였다.

### 4.1 1차 이유 — 사설 문법 하나가 만드는 관리 부담

SMQ는 이 시스템 안에서만 통용되는 새 문법이었고, 그것을 읽고 써야 하는 주체는 SQL을 생성하는
LLM 하나가 아니었다.

- **QuviBot이 SMQ를 이해하기 어려워했다.** 실패 분석·회귀 판정을 맡은 QuviBot은 실패한 시도를
  읽고 *무엇이* 틀렸는지 판정해야 하는데, 판정 대상이 SQL이 아니라 SMQ JSON이면 층이 하나
  늘어난다 — SMQ 자체가 틀렸는지, SMQ→SQL 컴파일 결과가 틀렸는지, 둘 사이의 간극이 원인인지.
  SQL은 모델이 대량으로 학습한 공용어지만 SMQ는 사설 문법이라, 같은 모델이 SQL에서 내는 판정
  품질을 SMQ에서는 내지 못했다. 실패 원인이 `complex_query` 같은 뭉뚱그린 버킷으로 흘러간
  것도 이 때문이다 — 원인 분류가 흐려지면 개선 루프 자체가 둔해진다.
- **고객·운영자도 새 문법을 배워야 했다.** SMQ는 내부 구현 디테일에 머물지 않았다. Semantic
  Layer를 정의·검수하고 틀린 답을 디버깅하려면 담당자가 SMQ를 읽을 수 있어야 했고,
  `ModelName__elementName` 같은 disambiguation 인공물, 6개 필드의 의미, engine이 자동으로
  채워주는 default-join의 동작까지 알아야 했다. **"SQL은 아는데 SMQ는 처음 본다"** 는 반응은
  그대로 도입·운영 장벽이 됐다. 고객이 이미 아는 언어(SQL)로 시스템을 설명할 수 있다면, 그
  자체가 제품의 관리 비용을 내리는 결정이다.
- **코드 자산의 유지비는 같은 문제의 다른 얼굴이다.** engine의 SmqToSql 12-step composer,
  parser, SemanticManifest 직렬화, SmqPostProcessor (CodeMapper / FixSmq),
  MinimalManifestExtractor, GoldSmqDateResolver, SmqThinkNode, `nl2smq.*` / `smq_think.*`
  prompt 자산, 그리고 이 모두를 검증하는 SmqTest 도메인 (이미 별개로 폐기됨) — 전부 "SMQ가
  IR"이라는 가정 위에 쌓였고, SQL로 단일화하면 통째로 사라지는 비용이다.

### 4.2 2차 이유 — 표현력 ceiling

문법을 유지하는 값을 치르고도, SMQ로 표현할 수 없는 패턴은 그대로 남아 있었다. 아래 목록은
`docs/prompt/think/smq_think.system.prompt` + `docs/prompt/quvibot/analyze_failure.agent.system.prompt`
에 명시돼 있었고 quvi-bot의 `failureType=complex_query` 분류로 집계돼 왔다:

- CTE / WITH 절 (engine이 *생산*은 하지만 SMQ가 *소비*는 못함)
- 다단계 서브쿼리 (예: 상위 N개 식별 후 상세 조인)
- UNION ALL
- 고급 윈도우 함수
- 재귀 CTE
- CROSS JOIN

**결과: "탐색 도구"라는 명목으로 SMQ를 통과시키는 단계 자체가 production 정확성을 떨어뜨린다.**
agent는 SMQ로 표현 가능한 *간단한 쿼리만* 잘 풀고, 표현 불가능한 패턴에서는 SMQ 결과 + 직접
SQL 작성의 두 단계를 잘못 합치거나 SMQ 형태로 무리하게 욱여넣다 실패했다. 그리고 이 실패는
4.1의 판정 문제와 맞물린다 — 표현 한계로 실패한 건과 다른 이유로 실패한 건이 같은 버킷에
쌓이면, 어느 쪽도 고쳐지지 않는다.

### 4.3 배경 — LLM 능력 향상이 해결책을 열었다

위 두 문제는 SMQ가 *풀어주던* 문제(초기 LLM이 복잡한 SQL을 한 번에 못 씀)가 여전히 살아
있는 한 감수할 수밖에 없었다. 부등호를 뒤집은 것이 모델 능력 향상이다 — 지금의 LLM은 dialect
인지, 다중 JOIN, 윈도우 함수, 서브쿼리, CTE, UNION ALL 등 **SMQ 단독으로는 표현 불가능했던
패턴까지 raw SQL로 직접 작성한다.** 즉 능력 향상은 폐기를 정당화한 이유가 아니라, 이미 청구서가
와 있던 관리 부담을 *치우는 것이 가능해진* 조건이다. SMQ가 지키던 정확성을 잃지 않고 문법
하나를 통째로 걷어낼 수 있게 됐다.

## 5. 폐기 결정의 함의 — 다른 spec에 미치는 영향

본 결정은 다음 도메인에 직접 영향을 준다. 각 도메인의 invariants는 자기 spec에 정착되며,
본 spec은 그 결과를 cross-reference로 묶는다.

- **`nl2sql_runtime.md`** — AGENT 실행 모델이 IR 컴파일 흐름에서 raw SQL 직접 작성 흐름으로 단일화.
  `convertSmqToSql` / `submitFinalSql` 두 단계 구분이 사라지고, agent는 NL2SQL 진입 → SQL 작성
  → 실행 → (실패 시) 수정 재실행의 단일 루프로 동작.

- **`semantic_layer.md`** — Semantic Layer의 역할이 "SMQ → SQL 변환의 입력 manifest"에서
  **"agent에 보여주는 카탈로그"**로 좁아진다. 결과:
  - `INTERNAL` element 비대칭 폐기. SMQ가 element를 직접 노출했고 INTERNAL은 expression
    안에서만 참조 가능한 *agent 비공개* 컬럼이었다. agent가 raw SQL을 쓰면 모든 컬럼은
    동등하게 prompt에 노출되며 비대칭의 근거가 사라진다. **이 약속은 v1.6.1에서 ElementType
    4-way → 3-way (INCLUDED/EXCLUDED/DEPRECATED) 단순화로 이행됨** (§8 + `semantic_layer.md`
    §3).
  - default-join 자동 적용 폐기. engine이 JOIN을 자동으로 채워주는 메커니즘은 SMQ 컴파일
    단계의 책임이었고, raw SQL에서는 agent가 JOIN을 직접 작성한다. 등록된 default-join은
    "권장 JOIN 패턴 hint"로 prompt context에 포함될 수 있으나 자동 적용은 없다.
  - expression의 의미는 좁아진다. SMQ에서 expression은 metric으로 직접 참조되는
    first-class IR symbol이었으나, raw SQL 모델에서는 "공통 SQL snippet DRY 헬퍼"로
    의미가 좁아진다. agent가 expression 정의를 prompt에서 보고 inline해 사용한다.
  - `engine`의 SmqToSql 파이프라인 (parser, composer, smq2sql_service) + manifest 직렬화는
    runtime 경로에서 사라진다. semantic graph의 관리·조회 API는 유지.

- **`code_mapping.md`** — 도메인은 *살아남되 의미가 명확해진다*; FixSmqRule은 *폐기*.
  - **CodeMapping (살아남음, 가치 명료화)**: 핵심 가치는 자동 매핑 변환이 아니라 **유사도 검색**
    이다. agent가 자연어 literal을 SQL에 작성한 후, 시스템이 `analyze_sql` AST(§6)로 식별한
    WHERE 절·비교 자리에서 *유사도 검색*으로 자연어("카뱅")를 매칭된 name("카카오뱅크")의
    codeValue로 변환. SMQ 시절 silent SQL rewrite와 달리 (a) parser-resolved 자리에서만,
    (b) 변환 사실을 trace에 명시 노출. 이전 spec의 "forward는 prompt 노출만"은 정정 — 시스템이
    유사도 검색을 책임지는 게 quvi의 핵심 차별점.
  - **FixSmqRule (폐기)**: 도메인 비즈니스 룰을 SMQ 수정으로 자동 적용하던 메커니즘은 raw SQL
    모델에서 sqlglot AST 분해 후 수정으로 옮겨야 하는데, 그 정확성·안전성이 부족해 entity·룰·
    관련 admin CRUD 자체를 폐기. 도메인 룰이 필요한 케이스는 prompt instruction 또는
    application 코드로 옮긴다.
  - **CodeMapping은 SL-versioning 그대로 유지**. SL Version 단위 격리·import/export 대상에
    남는다. 변하는 것은 forward 적용 메커니즘(silent rewrite → AST-resolved + similarity
    search)뿐.

- **`pipeline.md`** — `SMQ_THINK` NodeType이 사라진다 (`AGENT_THINK`로 rename). AGENT pipeline의
  NodeType 매트릭스가 단순화되며, agent 도구는 `nl2sql_runtime.md` §4에 명시 contract로 정착
  (`GetTableSchema` ← `GetModelData` rename, `ExecuteSql` ← `SubmitFinalSql` rename + 의미
  단순화, `ReQuestion` 유지, `ConvertSmqToSql` 폐기).

- **`quvibot.md`** — `failureType` 분류 체계가 재조정된다:
  - `complex_query` (SMQ 한계로 단일 호출에 표현 불가) → 의미 폐기. raw SQL 직접 작성에서는
    "복잡함" 자체가 실패 원인이 되지 않으며, 실패 시 *왜* 실패했는지(컬럼 미정의, JOIN 누락,
    dialect 오류 등 다른 원인)로 분류된다.
  - `expression_missing` — INTERNAL 비대칭이 사라지므로 의미 변경. 모든 column이 element로
    노출되는 모델에서 "필요 expression이 노출되지 않음"의 의미가 좁아진다 (expression이
    정의되지 않았다 = catalog gap).
  - `name_mismatch`, `join_missing`, `model_selection_error` 등은 raw SQL 모델에서도 그대로
    의미가 있다.

- **`sl_version.md`** — SL Version 관리 대상 entity 목록에서 `FixSmqRule` 제거 (entity 자체
  폐기). 나머지 entity(Models/Elements/Expressions/Joins/CodeMapping)는 그대로 유지되며
  version 격리 자체의 invariants는 영향 없음.

- **`trace.md`** — Node 종류 enumeration에서 `SmqThink` 사라짐. 4계층 구조(Session/Workflow/
  Node/Generation)와 ID 소유권 invariants는 영향 없음.

- **`test_infrastructure.md`** — 이미 SmqTest 폐기 후 SQL test 단일 도메인으로 정착됨. SMQ
  폐기로 인한 추가 변경 없음 (단, "pred = AGENT 최종 SQL"의 표현이 더 단순화 가능).

## 6. Engine 책임 전환 — `smq2sql` → `analyze_sql`

SMQ 폐기로 engine의 책임 자체가 바뀐다. 이전엔 **"SMQ JSON을 받아 dialect-specific SQL을
컴파일"**하는 책임이었다면, 이제는 **"raw SQL fragment를 받아 semantic 메타데이터를 추출"**
하는 책임으로 전환된다. 이 메타데이터는 expression 검증·DEPRECATED cascade impact·code
mapping 결과 컬럼 인식 등에 쓰인다.

이 변환은 **SMQ 12-step 컴파일에 비하면 훨씬 가볍다** — sqlglot AST 한 번의 파스로 끝난다.
Java jsqlparser는 dialect 커버리지가 ANSI/PostgreSQL 위주라 multi-dialect agent SQL을
안정적으로 파싱하지 못한다 (`custom_api.md` I5에 이미 명시). engine은 이미 sqlglot 기반이
므로 책임을 넘기는 것이 자연스럽다.

> *Note*: agent SQL이 wrapping 식별자를 쓸 때 원본 이름으로 substitute하는 SQL rewrite는
> wrapping 설계의 일부이며 `semantic_layer.md` §1.5에서 정착한다. 본 spec의 책임 전환 결정은
> "SMQ 컴파일 폐기 + analyze_sql로 의미 분석 단일화"까지이며, rewrite의 구체 단계는
> wrapping/expression 도메인 spec에서 다룬다.

### 신규 endpoint (sketch)

```
POST /sql/analyze
{
  "sql":  "<raw SQL fragment>",
  "dialect": "postgresql" | "mysql" | "oracle" | "mssql" | "bigquery" | "snowflake" | ...,
  "manifest_content": { ... }    // 선택: 있으면 catalog cross-reference
}
```

Response:
```json
{
  "success": true,
  "parse": { "valid": true, "errors": [] },
  "references": {
    "columns": [ {"table": "orders", "column": "amount"}, ... ],
    "tables":  ["orders", "products", ...],
    "bare_names": ["total_revenue", ...]     // 컬럼/테이블/alias에 안 잡힌 식별자
  },
  "features": {
    "has_subquery": true,
    "has_window_function": false,
    "has_cte": false,
    "has_union": false
  },
  "validation": {                            // 2026-07-27 제거 (↓ Changelog)
    "unresolved_columns": [...],
    "unresolved_names":   [...],
    "deprecated_columns": [...]
  }
}
```

구체 endpoint 이름·필드 set·response shape은 engine 측 구현 PR에서 확정되며, 본 spec은
*책임 전환의 의도와 단일 출처*만 정착한다. wrapping rewrite·code mapping forward 변환 등의
구체 변환 단계는 각자의 도메인 spec에서 정의된다 (`semantic_layer.md` §1.5, `code_mapping.md`
§4).

### Engine에서 폐기되는 자산

- `service/semantic/parser/` (SMQ JSON parser — engine 측의 SMQParser)
- `service/semantic/composer/` (SMQ → SQL 12-step composer)
- `service/semantic/smq2sql_service.py`
- `service/semantic/legacy_compat.py` (`normalize_smq`)
- `service/semantic/utils/distribute_smq.py`, `inline_converter.py`
- `dto/smq2sql_dto.py`
- `routers/semantic_router.py` / `semantic_router_v2.py`의 `/smq2sql` endpoint
- `test_manager/run_smq2sql_test.py`, `executor/smq2sql_executor.py`

### Engine에서 유지·재사용되는 자산

- sqlglot 의존성 (오히려 더 핵심 — multi-dialect SQL 파싱의 single source).
- `service/semantic/types/SemanticManifest` (catalog cross-reference에 재사용).
- `service/semantic/types/expression_type.py` 일부 (type 추론 보조 — 필요 시).
- `service/semantic/utils/metadata.py`의 sqlglot 기반 SQL 메타데이터 유틸.

### Quvi 측 SQL 참조 추출 모듈

quvi는 `analyze_sql` endpoint를 호출하는 client 모듈을 갖는다. 이 모듈은 다음 위치에서
재사용된다 (`semantic_layer.md` §4):

- Expression validation (admin UI · validate API)
- DEPRECATED/EXCLUDED status cascade preview / 적용
- Code mapping reverse 결과 컬럼 인식 (`code_mapping.md` I7)
- 그 외 agent SQL audit · trace · 정합성 점검

quvi 측 jsqlparser 사용은 *Custom API SQL 작성 시 식별자/literal 인라인 가드* (`custom_api.md`
I4) 같은 서명 검증 / 가벼운 lint에 한정된다. 의미적 분석은 모두 engine sqlglot로 위임.

## 7. 의도된 비대칭 / 예외

- **`use_converted_query` fast path 폐기**. SMQ 컴파일 결과를 그대로 제출하던 fast path는
  `SubmitFinalSql.use_converted_query` 옵션 형태로 존재했고, raw SQL 직접 작성 모델에서는
  의미 없음. agent는 항상 SQL을 직접 만들어 제출.

- **SMQ 한계로 우회하던 사용자 안내 문구**는 모두 사라진다. "복잡한 쿼리는 분해하여 각
  단계에서 ConvertSmqToSql을 활용하세요" 같은 prompt 지시문은 폐기되고, "Semantic Layer 정의를
  바탕으로 SQL을 직접 작성하세요"로 단일화.

- **ElementType은 3-way로 단순화된다 (v1.6.1)**. INTERNAL은 SMQ-IR 보호막 역할이었으므로
  SMQ 폐기와 함께 정리. 남는 카테고리는 `INCLUDED` (NL2SQL에 노출), `EXCLUDED` (NL2SQL 범위
  밖), `DEPRECATED` (DDL drift). numeric→INTERNAL 자동 분류도 폐기 — 모든 import 컬럼은
  INCLUDED, 노이즈 컬럼은 운영자가 명시 EXCLUDED. 자세히는 `semantic_layer.md` §3 + 본 spec
  §8.

- **Expression의 의미 확장**. SMQ가 컴파일할 수 있는 *scalar SQL expression* 제약이 사라져,
  expression이 진짜로 *모든 가능한 SQL snippet* 라이브러리가 된다 (subquery 패턴, JOIN 패턴,
  UNION, 윈도우 함수, CASE WHEN 분기 등). agent는 이를 reference material로 사용. 자세히는
  `semantic_layer.md` §4.

- **`Model__elementName` syntax 폐기**. SMQ engine의 disambiguation 인공물이라 SMQ와 함께
  사라진다. expression `expr`은 raw SQL fragment(실제 `table.column` 식별자 사용). element
  `name`은 순수 human label로 좁아짐. `SemanticPatterns.MODEL_FIELD_PATTERN`, `ExprRewriter`
  의 Model__field 치환 같은 정규식 자산 폐기. 단 "SQL fragment → 컬럼 참조 추출" 기능은
  engine sqlglot로 이전되어 살아남는다 (§6).
  Analytic Layer의 AnalyticRef display name도 이 폐기에 포함된다 — `Model.element`
  (dot, model.name + element.name) form으로 통일됨 (`analytic_layer.md` §4.2). 이전 spec이
  "Analytic Layer에서는 cross-system label로 살아남는다"고 적었으나 그 rationale은 정정됨
  (SMQ-era 잔재가 두 코드 경로 — `AnalyticRefService.resolveDisplayName`,
  `RefKeyResolver.toDisplayName` — 에 남아 있다가 v1.6.x에서 정리).

## 8. 후속 정리 — Join 모델 단순화 (v1.6.0)

SMQ 폐기 후 default-join auto-apply는 이미 폐기됐고 join은 prompt context의 권장 hint
역할만 남았다. 이 결과로 v1.6.0에서 join 데이터 모델을 단순화:

- **제거**: `from_model_name`, `to_model_name`, `left_column`, `right_column`,
  `is_default`, `join_key`. `JoinColumnUtils` 폐기.
- **유지/단순화**: `expr`(NOT NULL, ON 절 표현 그대로 — composite은 ` AND ` 결합),
  `join_type`, `description`.
- **검증/cascade**: admin이 join을 추가/수정할 때 quvi가 engine `analyze_sql`을 호출해
  expr의 `references.tables`/`references.columns`를 카탈로그와 cross-check.
  element 삭제 시 cascade preview도 동일 references 캐시로 처리.
- **마이그레이션**: Liquibase customChange (`SimplifySemanticJoinMigration`)가 모든 row를
  4-tuple → expr 합성. 코드에 legacy reader 없음.
- **prompt 출력**: `<TYPE> ON <expr>` 한 줄 형식. (→ v1.6.3에서 `joinType`까지 폐기, prompt가 `<expr>` 단독으로 — §10)

이 단순화의 의미: SMQ 시절엔 4-tuple이 IR composer에 정확히 매핑됐기 때문에 정당했지만
agent가 raw SQL을 쓰는 모델에서는 결국 `from + ' AND '.join(...)` 형태로 변환되어
prompt에 들어갈 뿐이라 분리 보관이 의미 없음. UI·DB·코드 3중 단순화 + composite/non-equi
조인 자유 표현.

자세한 사양은 `semantic_layer.md` §5. 옛 4-tuple export의 import 호환은 `JoinExprSynthesizer` 클래스 javadoc 참조 (자동 expr 합성).

## 9. 후속 정리 — ElementType 단순화 (v1.6.1)

§5에서 약속한 "INTERNAL element 비대칭 폐기"의 실제 이행. SMQ-composer라는 매개층이 사라진
raw SQL 모델에서 INTERNAL의 *기능적 정당성*이 상실됨을 근거로, ElementType 4-way → 3-way
단순화:

- **제거**: `VISIBLE`, `INTERNAL`. 자동 분류 룰(`SlImportService.classifyElementType`,
  numeric → INTERNAL) 폐기.
- **유지**: `INCLUDED` (NL2SQL에 노출 — 이전 VISIBLE+INTERNAL을 흡수), `EXCLUDED`,
  `DEPRECATED`. `isInactive()` 그대로 (`EXCLUDED || DEPRECATED`).
- **마이그레이션**: Liquibase `v1.6.1/001-element-type-rename-internal-to-included.xml`이
  CHECK 제약 완화 → row UPDATE (`VISIBLE`/`INTERNAL` → `INCLUDED`) → text_store snapshot
  JSON SQL REPLACE → 최종 CHECK 조이기 4단계로 atomic 적용. 코드에 legacy reader 없음.
- **GetTableSchema 응답**: 이전 INTERNAL 비대칭(`expr` 본문이 schema에 없는 컬럼을 참조)이
  사라짐. 모든 INCLUDED 컬럼이 columns에 노출되고 expression body의 식별자가 columns에 등장
  한다는 invariant 회복.
- **컨텍스트 절감 책임 이양**: 이전엔 INTERNAL이 PK/FK·내부 카운터 등 노이즈 컬럼을 자동
  가렸으나, agent perspective에서는 표식이 없어 *그저 빠진 컬럼*이었음. v1.6.1에서 이 책임은
  `EXCLUDED`로 통합 — 운영자가 admin UI에서 명시 분류.

이 단순화의 의미: SMQ 시절엔 INTERNAL이 IR composer의 보호막으로 정당했지만 raw SQL 모델에서
expression이 first-class IR symbol에서 SQL snippet 라이브러리로 의미가 좁아지면서, INTERNAL
컬럼이 expression body로 어차피 prompt에 등장 → columns에서만 가리는 비대칭은 agent의 추론에
노이즈만 추가. v1.6.0 join 단순화(4-tuple → expr 단일)와 같은 정신의 후속 정리.

자세한 사양은 `semantic_layer.md` §3. **본 절은 ElementType 정리의 *마지막* 단계이지 시작이 아니다** — `{DIMENSION, MEASURE}` 를 버리고 이 enum 을 가시성 축으로 재정의한 결정은 2026-03-23 로 SMQ 폐기보다 6주 앞서며, SMQ composer 가 살아 있는 채로 내려졌다 ([0105](0105-no-metric-dimension-pre-classification.md)). 두 결정을 인과로 묶어 읽지 말 것 — §4 가 경고하는 것과 같은 종류의 역방향 독해다. SMQ 시대 export(`MEASURE`/`DIMENSION`)와 v1.6.1 이전 export(`VISIBLE`/`INTERNAL`)의 import 호환은 `SlExportImportService#parseElementType` javadoc 참조 — 모두 `INCLUDED`로 자동 변환.

## 10. 후속 정리 — Join/Expression 추가 단순화 (v1.6.3)

§8(join v1.6.0)·§9(ElementType v1.6.1)에 이은, 같은 "raw SQL 모델에서 SMQ-era 잔재 컬럼
제거" 정신의 마지막 정리. v1.6.3에서 dead column 3개 제거 (각 changeset에 상세 rationale 주석
보유 — `quvi/.../db/changelog/v1.6.3/00{1,2,3}-*.xml`):

- **join `join_type` 폐기** (`v1.6.3/001`). §8는 join을 `expr`(ON-boolean) + `joinType` enum +
  `description`으로 단순화했으나, join은 룰베이스 절 조립이 아니라 **agent context hint**다.
  `expr`의 의미를 "FROM 절 뒤에 그대로 붙는 join 절 SQL fragment 한 줄"로 확장하면
  CROSS/USING/NATURAL/LATERAL/APPLY/non-equi predicate까지 한 줄로 포괄되고 `joinType`은
  dead column이 된다. → prompt 출력이 `<TYPE> ON <expr>`에서 `<expr>`(join 절 전체) 단독으로
  바뀜. 현재 사양: `semantic_layer.md` §5.
- **expression `type` 폐기** (`v1.6.3/002`). SMQ 시절 expression은 element(=column)의 대체물
  이라 type(NUMBER/STRING/…)을 가질 의미가 있었으나, raw SQL 모델에서 expression은 임의
  fragment(scalar / subquery / WHERE 조각 / 복합 패턴)라 단일 type로 모델링 불가 — dead column.
- **expression `name`/`label` 폐기** (`v1.6.3/003`). expression identity = `expr` 본문 (join과
  동일 패턴). agent가 expr body를 자기 SQL에 inline하므로 name은 runtime 식별자가 아니며,
  별도 name/label 컬럼은 의미를 잃는다. 현재 사양: `semantic_layer.md` §4.

이 정리의 의미: §8/§9과 같은 정신 — SMQ-IR이라는 매개층이 만들어낸 구조적 잔재(타입 분류,
이름 기반 식별, joinType enum)가 raw SQL 모델에서 dead column이 됨을 확인하고 DB·코드·UI
3중 제거. SMQ 폐기 후속 정리는 v1.6.3로 종결.

## Appendix

### Changelog

- **2026-08-21** — **§4 재작성 (append-only 예외 — 사용자 지시로 본문 교체).** 폐기 이유의
  *순서와 강조*가 틀려 있었다. 기존 §4는 "LLM 능력 향상 → 표현력 ceiling → (부수적으로) 유지비"
  순으로 읽혀 폐기의 1차 동인이 모델 성능인 것처럼 보였으나, 실제 결정을 이끈 것은 **관리 부담**
  이다 — QuviBot이 사설 문법 SMQ를 읽고 실패 원인을 판정하기 어려웠고(원인 분류가
  `complex_query`로 뭉뚱그려짐), 고객·운영자도 SL 정의·검수·디버깅을 위해 SQL 외에 SMQ라는 새
  문법을 배워야 했다. 표현력 ceiling은 2차, LLM 능력 향상은 이유가 아니라 *해결을 가능하게 한
  배경*으로 재배치(§4.1/4.2/4.3). 사실관계·결정·후속 정리 기록은 변경 없음. §3 말미에 "두 대가의
  청구서가 같은 시점에 오지 않았다"는 연결 한 줄 추가.
- **2026-07-27** — §6 응답 스키마에서 **`validation` 블록 제거**(`unresolved_columns`/
  `unresolved_names`/`deprecated_columns`). 소비자가 처음부터 없었다 — quvi
  `AnalyzeSqlEngineClient.getValidation()` accessor 만 존재하고 main·test 통틀어 호출처 0건,
  `getRaw()` 우회 경로도 `parse` 키만 읽으며, JS/HTML·engine 내부에도 참조가 없었다
  (`dev`·`release/v3.0` 양쪽 동일). manifest 대조 검증은 실제로는 quvi 쪽 카탈로그 검증
  경로(`references` 소비)가 담당해 왔다. engine `_validate_against_manifest`·DTO
  `ValidationInfo`·Java accessor 를 동시 삭제하고 **두 라인에 같이 적용**(라인 간 응답 스키마
  비대칭 방지). §6 의 책임 전환 결정 자체는 유효 — 없어진 것은 아무도 읽지 않던 파생 필드 하나다.
- **2026-06-29** — §6에 yaja in-JVM 예외 서브섹션을 추가했다가 **같은 날 되돌림(reverted)**. 추가의 전제는
  "지점 A/B silent drift = 0"이었으나, 후속 standalone harness 가 지점 A(`YajaSqlVariantGenerator` regex)에서
  **인용 토큰 내 아포스트로피 × special-op → keep 컬럼 silent drop**(유효하지만 의미 틀린 변형, 게이트 통과)을
  재현해 그 전제가 반증됨. "측정상 0 → 정착된 예외"가 아니라 "현 분포에서만 0인 *열린*
  문제"라 §6 위임 원칙을 그대로 두고 **그 결정을 재오픈**. 잠금 테스트는 known-gap 재현으로 유지
  (`YajaSqlVariantGeneratorDialectLockTest`, `DistributionFeatureExtractorDialectLockTest`).
- **2026-06-14** — 역사 보강(코드 정리 아님): SMQ IR(`metrics/groupBy/filters/orderBy/limit`)을
  한글 라벨 표(지표/조건/분류 기준/정렬 기준/개수 제한)로 분해해 사용자에게 보여주던 표시 기능
  (`Dsl2label.java` → `SmqLabel.java`)이 SMQ 폐기 때 **조용히 함께 사라졌던** 사실을 기록 — 어떤
  spec/ADR에도 남지 않았던 history다 (옛 standalone `chat_quvi` repo: 2025-10-11 생성 `72128b4`
  → 2025-12-14 rename `8f0edd7` → 2026-01-25 삭제 `3ebe534`, 삭제 커밋 메시지가 삭제를 드러내지
  않음). 이 표시 기능은 **raw SQL 파생 뷰**(SMQ-IR 의존 없이 engine `analyze_sql`의
  `clause_breakdown` 기반, best-effort 요약)로 재도입됐고 의도는 `docs/spec/query_breakdown.md`에
  정착. 옛 `Dsl2label`은 SMQ JSON 입력 전제라 포팅 불가 — 역사 참고용.
- **2026-06-02** — §10 추가 (v1.6.3 join/expression 추가 단순화 — `join_type`·expression
  `type`·`name`/`label` dead column 제거). code-comment 감사에서 식별: v1.6.3 changeset 주석이
  rationale를 보유하나 본 ADR은 "v1.6.1 종결"로 멈춰 있었음. §8 prompt-출력 항목에 forward
  pointer, Status에 v1.6.3 반영.
- **2026-05-10** — §7 `Model__elementName` 폐기 항목에 Analytic Layer 적용 범위를 명시. SMQ
  폐기 시점에 같이 정리되어야 했던 두 코드 경로 (`AnalyticRefService.resolveDisplayName`,
  `RefKeyResolver.toDisplayName`) 가 dot form (`Model.element`) 으로 정정됨. `analytic_layer.md`
  §4.2 의 잘못된 "cross-system label 로 살아남는다" rationale 도 함께 정정.

- **2026-05-08** — 신규 작성. SMQ (Semantic Model Query) IR 의 탄생·제약·폐기 결정의 맥락을
  단일 spec 으로 정착. 다른 spec (`nl2sql_runtime.md`, `semantic_layer.md`, `code_mapping.md`,
  `pipeline.md`, `quvibot.md`, `sl_version.md`, `trace.md`, `test_infrastructure.md`) 은 본
  결정의 결과를 자기 도메인에서 어떻게 반영하는지를 다룬다. 같은 시점 보강: ElementType
  4-way (VISIBLE/INTERNAL/EXCLUDED/DEPRECATED) 는 DDL 큐레이션 카테고리이므로 살아남는다는 점,
  expression 이 SMQ-제약을 벗고 *모든 SQL snippet 라이브러리* 로 의미 확장된다는 점,
  `Model__elementName` syntax 폐기, engine 책임이 "SMQ → SQL 컴파일" 에서 "raw SQL → semantic
  메타데이터 추출" 로 전환된다는 점 (§6) 을 명시.

### Cross-reference (다른 spec의 본 결정 적용 위치)

- `nl2sql_runtime.md` §3 Invariants — AGENT 단일 실행 모델 (raw SQL 직접 작성)
- `semantic_layer.md` §3·§4 — catalog 역할로 좁힘. ElementType 3-way (INCLUDED/EXCLUDED/
  DEPRECATED) — DDL 큐레이션 카테고리. v1.6.1에서 INTERNAL 폐기 (§9). Expression의 표현력
  *확장* (모든 SQL snippet 가능). `Model__elementName` syntax 폐기. default-join 자동 적용
  폐기 (권장 hint로).
- `code_mapping.md` §3 I6 — forward 변환은 AST-resolved 자리에서 유사도 검색 기반 후처리.
  FixSmqRule 폐기.
- `pipeline.md` §Appendix 매트릭스 — SMQ_THINK 행 제거 (AGENT_THINK로 대체)
- `quvibot.md` 변경: failureType 분류에서 `complex_query` 의미 폐기. `expression_missing`의
  의미는 v1.6.1 이후 "필요한 expression이 catalog에 없음 = catalog gap"으로 좁아짐 (INTERNAL
  폐기로 "표현 불가능한 컬럼" 의미가 사라짐).
- `trace.md` §2 Vocabulary — Node enumeration에서 SmqThink → AgentThink
- `sl_version.md` §3 I1 / §5 — 관리 대상 entity 목록에서 `FixSmqRule` 제거. 나머지 entity의
  runtime 사용 경로만 변경.

### Glossary 매핑 (코드 ↔ spec)

본 spec은 결정 기록이라 직접 코드 매핑은 없다. 폐기되는 코드 자산의 목록은 후속 정리
PR의 git log / `nl2sql_runtime.md` 등 도메인 spec의 glossary에서 추적.
