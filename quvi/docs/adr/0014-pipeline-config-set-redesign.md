# 0014. Pipeline — DB-driven topology → setting당 node config 집합 (v1.9.2) — Decision Record

> Date: 2026-05-29
> 영향 도메인: `pipeline.md`

## 0. 요약 / TL;DR

pipeline 모델을 "DB-driven node/edge topology 정의" 에서 **"pipeline = setting 당 node
config 집합"** 으로 재편한다(v1.9.2). topology 는 코드 소관으로 명문화하고, 매트릭스
위반을 "거부/throw" 가 아니라 "구조적 불가능 + 분류는 단순 필터" 로, 빈 setting 을
"throw" 가 아니라 "lazy default 시드" 로 바꾼다.

## 1. 맥락 / Context

구 모델은 DB 에 DAG topology / EdgeCondition / Resolver 를 정의하고, 노드 0건이면
fail-fast throw 하며, SystemDefault 시드 invariant 를 강제했다(구 I5~I7, I11~I16).
topology 를 DB 가 들고 있으면 노드 0건·시드 부재 같은 런타임 throw 위험 + DB↔코드 drift
가 상존했다.

## 2. 결정 / Decision

1. **DB-driven pipeline/node/edge 정의 폐기 → "pipeline = setting 당 node config 집합".**
   topology 는 **코드 소관**으로 명문화(I4). 구 DAG topology / EdgeCondition / Resolver
   fail-fast / SystemDefault 시드 invariant 전면 교체.
2. **매트릭스 invariant 교체** — "위반 거부/throw"(구 I2/I3) → "위반은 구조적 불가능,
   분류는 단순 필터"(I3).
3. **빈 setting 정책 교체** — "throw" → "lazy default 시드"(I6).
4. **PipelineType 재편** — 구 UTILS 폐기 → YAJA / GOLD_DIGGER 분리, CHART_METADATA 독립.
5. **LABEL required → optional** — NL2SQL optional 노드 = MODEL_SELECTOR / LABEL /
   SQL_NOVELTY. column label 적용/생성 분리. (ANSWER_EVALUATOR → SQL_NOVELTY rename.)

## 3. 근거 / Why

- topology 를 DB 가 들고 있으면 런타임 throw(노드 0건)·시드 부재·DB↔코드 drift 가 상존.
  **topology 를 코드 소관으로 옮기면 위반이 구조적으로 불가능**해지고, 분류는 단순
  필터로 환원된다 — "거부할 상태" 자체가 사라진다.
- lazy default 시드로 빈 setting 의 fail-fast 를 제거 — 신규 setting 도입 마찰 감소.

## 4. 함의 / Consequences

- **`pipeline.md`** — I3/I4/I6 전면 교체, PipelineType 재편, LABEL optional, NodeType ↔
  PipelineType 매트릭스를 "구조적 불가능 + 단순 필터" 모델로.

## Appendix

### Changelog
- **2026-06-08** — `docs/spec/history/pipeline.md` sidecar(2026-05-29 v1.9.2)에서 salvage.
  history/ 폐지 backfill — 결정은 2026-05-29.
