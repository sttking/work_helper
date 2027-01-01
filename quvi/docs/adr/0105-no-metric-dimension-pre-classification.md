# 0105. metric/dimension 사전 분류를 두지 않는다 — 역할은 질문의 속성이다 — Decision Record

> Date: 2026-03-23
> 영향 도메인: semantic_layer (§1·§3 ElementType), analytic_layer (§2.3·§2.4 역할 분리)

> **backfill 기록 (2026-08-23).** 이 결정은 당시 ADR 없이 실행됐다. 남은 흔적은 커밋
> `9bb795344` "feat: element visible" 과, 그 이행 계획서였던 `docs/plan/v3.0/VISIBLE_INTERNAL.md`
> (커밋 `b747a22d8` 로 등록, `2bbea6c2f` 로 삭제) 뿐이다. 그 계획서는 *무엇을 바꾸는지*만 적었고
> *왜 그 방향인지*는 적지 않았다. 근거 재구성의 출처는 계획서 본문 + 커밋 이력
> (`25ee563af` → `9bb795344`) + `PRODUCT_ARCHITECTURE.md` §"No metric/dimension split" —
> 모두 Daquv 자신의 기록이다.
> **늦게 적었을 뿐 결정은 2026-03-23 에 일어났다.**
>
> ⚠️ 이 결정은 **ADR 0001(SMQ 폐기)의 결과가 아니다.** 6주 앞선다 — §3(1) 참조. 두 결정을
> 인과로 묶어 읽으면 근거를 통째로 잃는다.

## 1. 맥락 / Context

`ElementType` 은 2026-03-14 (`25ee563af` "graph: start") 에 **`{DIMENSION, MEASURE}`** 로 태어났다.
BI 시맨틱 레이어(Looker / dbt MetricFlow / Cube)의 표준 어휘를 그대로 가져온 것이다.

그 레이어들에서 이 구분은 문서가 아니라 **컴파일러 입력**이다. 사용자가 UI 에서 "지역별 매출"
을 클릭하면 엔진이 SQL 을 조립해야 하는데, 무엇을 `SUM()` 안에 넣고 무엇을 `GROUP BY` 에 넣을지
를 그 딱지 말고는 알 방법이 없다. 딱지가 없으면 클릭이 SQL 이 되지 않는다.

문제는 **QUVI 에서 이 딱지가 처음부터 그 일을 하지 않았다**는 것이다. 이행 계획서
(`VISIBLE_INTERNAL.md`) 가 당시 상태를 이렇게 적었다:

> 현재 `ElementType` 은 `{DIMENSION, MEASURE}` 로 구분되지만, 실제 시스템 동작과 일치하지 않는다.
> - DIMENSION: LLM 프롬프트에 포함됨
> - MEASURE: LLM 프롬프트에 포함 안 됨
> - `isExcluded` boolean: 아예 안 쓰는 원소
>
> 실제 의미는 "데이터 타입 분류" 가 아니라 **LLM 에 대한 가시성**이므로 …

즉 `MEASURE` 는 "집계 대상" 이 아니라 "프롬프트에서 감출 것" 이었다. BI 라벨을 쓰고 있었지만
실제로 실린 의미는 가시성이었고, 두 축이 한 enum 에 겹쳐 있었다.

여기서 갈림길이 섰다:

- **(A) 타이핑을 고쳐서 살린다** — `MEASURE` 가 실제로 "집계 가능한 값" 을 뜻하게 만들고,
  가시성은 별도 축으로 분리한다. BI 관례와 정렬된다.
- **(B) 타이핑을 버리고 가시성만 남긴다** — enum 이 *실제로 하고 있던 일*의 이름을 준다.

## 2. 결정 / Decision

**(B) 를 고른다. 스키마 항목에 metric/dimension 역할을 사전 분류하지 않는다.**

- `ElementType` 에서 `DIMENSION` / `MEASURE` 를 제거하고 가시성 축으로 재정의한다
  (당시: `VISIBLE` / `INTERNAL` / `EXCLUDED`. 현재: `INCLUDED` / `EXCLUDED` / `DEPRECATED`
  — ADR 0001 §9).
- 마이그레이션 매핑 (계획서 원문): `DIMENSION + isExcluded=false → VISIBLE`,
  `MEASURE + isExcluded=false → INTERNAL`, `* + isExcluded=true → EXCLUDED`.
- **역할은 질의 시점에 정한다.** 카탈로그는 *어떤 컬럼과 SQL 조각이 존재하는가*만 말한다.
  그 항목이 SELECT 대상인지 집계 대상인지 필터인지 GROUP BY 축인지는 **질문이 정한다.**

**버린 접근**: 시맨틱 레이어 위에 클릭-투-차트 컴파일러를 얹는 길. 사전 분류 없이는 "지역별
매출" 클릭 한 번을 SQL 로 컴파일할 수 없다. 이 길은 이 결정과 함께 닫혔고, 되살리려면 §3 을
먼저 반박해야 한다.

## 3. 근거 / Why

**(1) 컴파일러가 없어서가 아니다 — 컴파일러가 있는데도 붙이지 않았다.**

이 결정은 2026-03-23 이고, SMQ 폐기(ADR 0001)는 2026-05-08 이다. **6주 앞선다.** 결정 시점에
SMQ composer 는 멀쩡히 살아 있었고, 무엇을 집계하고 무엇으로 묶을지 알아야 SQL 을 만들 수
있었다. 그런데도 그 정보를 스키마 항목에 붙이지 않고 **SMQ IR 의 필드 배치**
(`select` / `group_by` / `where` / … — ADR 0001 §3) 로 질의마다 정했다.

따라서 "우리는 컴파일러가 없으니 딱지도 필요 없다" 는 이 결정의 근거가 **아니다.** 그 서술은
결과를 보고 거꾸로 붙인 설명이고, 인과가 뒤집혀 있다. 근거는 처음부터 (2) 였다.

**(2) 역할은 컬럼의 속성이 아니라 질문의 속성이다 — 사전 분류는 원리적으로 닫히지 않는다.**

`매출액` 은 교과서적인 measure 다. 그런데:

- **WHERE 에 온다** — "매출액이 1000만원 이상인 품목은?"
- **GROUP BY 에 온다** — "매출액 구간별 품목 수는?"

여기서 흔한 반론은 *"'매출액 구간'을 파생 dimension 으로 만들면 되지 않나"* 다. 그러면 그
파생 항목이 다시 같은 문제를 낳는다:

- **'매출액 구간'이 SELECT 대상이 된다** — "품목이 가장 많은 매출액 구간은?"

파생 dimension 을 하나 만들 때마다 그것도 모든 역할을 돈다. **탈출구가 닫히지 않는다.** 역할을
스키마에 고정하려는 시도는 유한한 단계에서 끝나지 않으므로, 그 구분은 스키마 층에서 성립하지
않는다.

**(3) 사전 분류는 질문을 잃는다.** (2) 의 귀결이다. measure/dimension 은 **BI 차트를 위해**
만들어진 구분이다 — 차트는 축과 값이 미리 갈려 있어야 그려지고, 그 전제 위에서는 분류가 제약이
아니라 문법이다. NL2SQL 은 그 전제를 갖지 않는다. 질문이 임의 형태로 들어오는 자리에 차트용
제약을 얹으면, 분류를 어기는 질문이 **표현 불가능해지는 것이 아니라 그냥 답을 못 받는다.**
얻는 것(컴파일 가능성)을 이미 다른 방법으로 갖고 있는 상황에서 이 거래는 성립하지 않는다.

**(4) 폐기 비용이 최소였다.** 딱지의 1급 consumer 가 없었다 — 프롬프트 가시성 게이트가 유일한
실사용이었고, 그건 (B) 에서 이름만 바뀐 채 그대로 살아남는다. 즉 이 축을 지워도 깨지는 흐름이
없었다.

## 4. 함의 / Consequences

- **`semantic_layer.md`** — 카탈로그는 *존재*만 말하고 *역할*은 말하지 않는다. §1 의 "컴파일러의
  입력 manifest 가 아니라 agent 의 prompt context" 가 이 결정의 현재형 표현이고, §3 의 3-way
  `ElementType` 은 가시성 축만 남은 결과다. element 에 역할·집계 타입 컬럼을 추가하자는 제안은
  본 ADR §3(2) 를 먼저 반박해야 한다.

- **`analytic_layer.md`** — QUVI 에서 역할(anchor / measure / axis)이 붙는 유일한 자리다. 다만
  붙는 대상이 **컬럼이 아니라 AnalysisContext(질문의 형태)** 라는 점이 본 결정의 직접적 귀결이다:
  - §2.3 invariant — *"같은 element 를 두 context 의 measure/axis 가 함께 참조해도 AnalyticRef
    row 는 1개만 존재"*. 같은 컬럼이 한 분석에선 측정값, 다른 분석에선 축일 수 있다는 것이
    데이터 모델에 이미 들어가 있다. 멱등성 규칙으로 읽히지만 **근거는 본 결정**이다.
  - §2.4 — *"이 분리는 논리적이다 … anchor 도 axis 도 결국 GROUP BY 차원 후보 중 하나일 뿐"*.

- **코드** — `ElementType` enum 에서 BI 어휘가 사라졌다. SMQ 시대 export 의 `MEASURE`/`DIMENSION`
  값은 import 하위호환으로만 남아 전부 `INCLUDED` 로 흡수된다
  (`SlExportImportService#parseElementType` javadoc — ADR 0001 §9).

## 5. 의도된 비대칭 / 예외

- **`analytic_layer.md` §2.4 가 measure 를 "보통 `SUM`/`COUNT` 가능한 numeric" 으로 서술하는 것은
  본 결정과 충돌하지 않는다.** 그것은 *운영자가 이 분석에서 무엇을 측정하려 하는지*의 서술이지
  컬럼에 붙은 타입이 아니다. 같은 컬럼이 다른 context 에서 axis 로 등장하는 것을 아무것도 막지
  않는다 (§2.3). 붙는 대상이 컬럼이면 위반이고, context 면 아니다 — 이 선이 판별자다.

- **외부 카탈로그를 들여올 때 measure/dimension 딱지를 만나는 것은 정상이다.** dbt/LookML 산출물
  에는 그 축이 있다. 들여오되 **스키마 항목에 옮겨 붙이지 않는다** — description 으로 녹이는 것이
  이 결정과 정합한 흡수 방식이다.

## Appendix

### Changelog
- **2026-08-23** — backfill 작성. 결정 시점 2026-03-23 (`9bb795344`). 원문 출처 = 삭제된
  `docs/plan/v3.0/VISIBLE_INTERNAL.md` (git history) + `PRODUCT_ARCHITECTURE.md`
  §"No metric/dimension split".
  `semantic_layer.md` §"관련"·§3 과 ADR 0001 §9 가 가리키던 dangling `VISIBLE_INTERNAL.md`
  참조를 본 ADR 로 대체한다.

### Cross-reference
- [`0001-smq-deprecation.md`](0001-smq-deprecation.md) §9 — ElementType 4-way → 3-way. 본 결정의
  *후속* 정리이지 원인이 아니다 (§3(1)).
- `../spec/semantic_layer.md` §1, §3 — 현재형 invariant.
- `../spec/analytic_layer.md` §2.3, §2.4 — 역할이 붙는 자리.
