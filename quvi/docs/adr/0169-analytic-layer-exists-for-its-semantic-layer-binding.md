# 0169. Analytic Layer 는 Semantic Layer 와의 참조 결합 때문에 존재한다 — skill 로 접지 않는다 — Decision Record

⚠️ **Superseded by ADR [p76ee9](p76ee9-semantic-context-replaces-the-analytic-layer.md)** (2026-10-27) — 전체: Analytic Layer 는 은퇴했고 분석 주제는 Semantic Context 의 Skill 이다. 이 ADR 이 지킨 것 — 참조 없이 서는 이름은 소리 없이 낡는다 — 은 살아남아, 식별자 참조 대신 `[[...]]` 인용의 양방향 rename cascade·Check references 가 진다(SL-I32·SL-I33·SL-I38).

> Date: 2026-09-24
> 영향 도메인: analytic_layer · semantic_layer · agent_custom_context
> 관계: [0152](0152-skill-is-one-mechanism-loaded-by-the-skill-tool.md) 가 정한 skill 기제와 소비 방식이 같다. 이 결정은 그 둘이 왜 따로 사는지를 정한다.

## 0. 요약 / TL;DR

Analytic Layer 는 skill 에서 착안했고, agent 가 소비하는 방식도 skill 과 같다. 그래서 custom skill 로 접자는 방향을 검토했다. **접지 않는다.** 둘을 가르는 것은 하나다. Analytic Layer 는 Semantic Layer 의 element·expression 을 식별자로 쥐고, skill 본문은 이름을 compile 되지 않는 문자열로 쥔다. Semantic Layer 가 바뀌면 전자는 따라 바뀌고 후자는 아무 신호 없이 낡는다. **이 결합이 Analytic Layer 의 존재 이유** 이고, 그래서 결합을 지키는 것이 이 domain 의 중심 invariant 가 된다.

## 1. 맥락 / Context

intent review 가 분석 context 의 create·update 에서 child 의 참조 대상이 실재하는지 검사하지 않는다고 짚었다. 없는 id 를 보내도 분석 참조가 get-or-create 로 생기고 dangling child 가 저장됐다. 화면의 자동완성이 살아 있는 대상만 보여 주는 것에 기대고 있었다. import 도 EXCLUDED·DEPRECATED element 에 이름이 맞으면 그대로 참조를 만들었다. validation 은 실재만 보고 질의 표면 여부는 보지 않았다.

이 결함을 고치기 전에 더 근본적인 질문이 나왔다. Analytic Layer 는 skill 에서 착안한 개념이다. agent 가 목록에서 이름과 설명을 보고, 고른 것의 본문을 당겨 와 SQL 작성 방향을 잡는다. `ListAnalysisContexts`·`GetAnalysisContext` 두 tool 과 그것을 켜는 분석 mode memory 는 skill 기제를 손으로 만든 모양이다. 그리고 quvi 에는 이미 universe·user 두 소유의 custom skill 이 있다. 그렇다면 table 다섯 개, cascade, version 복사, export/import, validation 을 지는 Analytic Layer 는 왜 필요한가.

spec 과 ADR 어디에도 이 질문의 답이 없었다. spec 은 Analytic Layer 를 "Semantic Layer 위의 catalog" 라고만 적었다.

## 2. 결정 / Decision

1. **Analytic Layer 를 custom skill 로 접지 않는다.**
2. **Analytic Layer 의 존재 이유를 Semantic Layer 와의 참조 결합으로 정착시킨다.** spec 의 본질 절이 이것을 첫 명제로 든다.
3. **중심 invariant 를 하나 세운다.** 분석 context 의 child 는 언제나 그 version 의 질의 표면에 살아 있는 element 또는 expression 을 가리킨다. element 는 실재하고 INCLUDED, expression 은 실재. 입구(create·update 거부)·전파(cascade)·안전망(validation) 세 관문이 같은 기준으로 이 명제를 지키고, import 도 살아 있지 않은 대상에는 매칭하지 않는다.
4. **자격 판정을 둔다.** Semantic Layer 참조에 매달린 것만 Analytic Layer 에 들어간다. 참조 없이 서는 분석 지시(절차·순서·멈출 조건·어조)는 custom skill 이나 분석 mode memory 에 쓴다. 새 field 를 더할 때는 "이 값은 Semantic Layer 가 바뀔 때 따라 바뀌어야 하는가" 를 묻는다.

버린 접근: **Analytic Layer 를 custom skill 한 kind 로 흡수하고, 본문에 적힌 이름은 텍스트 스캔 WARN 으로 감시한다.** 코드와 저장 구조가 크게 줄고 dangling 참조 부류의 결함이 통째로 사라지는 장점이 있었다.

## 3. 근거 / Why

Semantic Layer 는 compile 되는 code 가 아니다. 그 위에 prose 로 쓴 이름이 낡는 것을 감시할 수단은 사람이 보러 오는 WARN 뿐이다. rename·EXCLUDED·삭제가 일어나는 순간과 누군가 그 WARN 을 읽는 순간 사이에, agent 는 틀린 지시를 따른다. 그 틀림은 SQL 이 실패하는 형태로도 나오지 않는다. 사라진 축을 조용히 빼고 분석하거나, 가려진 column 을 다시 부르려다 다른 경로로 돈다.

Analytic Layer 의 참조는 식별자라 rename 을 비용 없이 따라가고, 질의 표면에서 내려가는 전이는 cascade 가 걷는다. Semantic Layer 가 바뀌는 그 순간에 Analytic Layer 도 맞춰진다. 이 보증은 skill 로 옮기면 얻을 수 없다.

부등호를 정한 것은 이것이다. 구조 비용(table·cascade·version 복사·export)은 한 번 지면 고정이다. prose 부패의 비용은 Semantic Layer 가 편집될 때마다 쌓이고 관측되지 않는다. Semantic Layer 는 운영자가 끊임없이 편집하는 catalog 다.

그리고 이 근거가 1 의 결함을 critical 로 만든다. 결합이 존재 이유라면 결합이 깨지는 입구는 부수 결함이 아니라 존재 이유의 구멍이다. cascade 는 이미 저장된 참조를 지킬 뿐이라, 입구가 열려 있으면 보증은 저장 시점에 이미 깨진다. 살아 있음의 기준을 세 관문이 같게 쓰는 것도 같은 이유다. 전파가 EXCLUDED 를 걷는데 입구가 EXCLUDED 를 받으면, 저장 직후의 상태가 cascade 를 한 번 거친 상태와 다르다.

## 4. 함의 / Consequences

- **`analytic_layer.md`** — 본질 절이 Semantic Layer 에 묶인 분석 의도 catalog 로 정체를 세운다. 결합 절·중심 invariant 절·자격 판정 절이 새로 선다. create·update 수반 invariant 가 "살아 있지 않은 대상을 가리키면 요청 전체를 error 로 거부" 로 바뀐다. validation 의 살아 있음 기준이 중심 invariant 와 같아진다. import 의 warning+skip 비대칭에 근거가 붙는다.
- **`semantic_layer.md`** — 바뀌지 않는다. status cascade 가 분석 참조를 걷는다는 기존 서술이 이 결정의 전파 관문이다.
- **`agent_custom_context.md`** — 바뀌지 않는다. 참조 없이 서는 분석 지시의 거처가 custom skill 이라는 것이 Analytic Layer 쪽 자격 판정에서 가리켜진다.

## 5. 의도된 비대칭 / 예외

- **CRUD 는 거부하고 import 는 skip 한다.** import 의 이름은 다른 version 에서 온 것이라 매칭 실패가 정상이고, CRUD 는 운영자가 지금 고른 대상이라 매칭 실패가 오류다. 처분은 반대지만 둘 다 살아 있지 않은 참조를 저장하지 않는다.
- **분석 context 자신은 cascade 에서 보존된다.** child 가 걷혀 anchor 가 없는 broken 상태가 될 수 있다. 참조가 틀린 것과 분석 주제가 비완전한 것은 다른 문제다. 전자는 결합의 붕괴라 막고, 후자는 catalog 품질 문제라 validation 이 드러내고 운영자가 정리한다.

## Appendix

### Changelog
- **2026-09-24** — 신규 작성.
