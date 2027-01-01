# e7etyh. Orchestrator 는 NL2SQL 의 node 로 두고, 답 작성 node 의 custom context 를 이어받는다 — Decision Record

⚠️ **Partially superseded by ADR [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)** (2026-10-23) — 결정 2 의 대신 받기의 형태: ORCHESTRATOR 가 RESPONDENT·NODATA_RESPONDENT 를 고른 항목을 대신 받는 것이 아니라, 저장된 그 두 이름을 읽을 때 ORCHESTRATOR 로 읽는다. 실리는 자리는 같다.

⚠️ **Partially superseded by ADR [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md)** (2026-10-20) — §2 결정 1: ORCHESTRATOR 는 ANALYTICS 쪽 node 다. 결정 2(답 작성 node 의 custom context 를 받는다)는 유효하다 — NL2SQL 항목을 함께 읽는다.

⚠️ **Partially superseded by ADR [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md)** (2026-10-23) — §2 결정 2 의 전제(답 작성 node 가 도는 turn 과 orchestrator 가 답을 쓰는 turn 이 갈린다): RESPONDENT·NODATA_RESPONDENT 는 걷혀 어떤 turn 에서도 돌지 않는다. ORCHESTRATOR 는 그 두 node 를 고른 기존 custom memory·skill 을 여전히 받지만, 그 두 node 는 새 항목에 선택지로 서지 않는다. 대신 받기 규칙과 결정 3 은 그대로 유효하다.

> Date: 2026-10-20
> 영향 도메인: agent_custom_context · nl2sql_runtime · pipeline
> 관계: [8ip7y9](8ip7y9-orchestrator-calls-agents-in-turn-and-keeps-results-in-one-turn.md) 이 세운 ORCHESTRATOR node 의 custom context 를 정한다.

## 1. 맥락 / Context

ORCHESTRATOR 가 서는 turn 에는 RESPONDENT·NODATA_RESPONDENT 가 돌지 않고 orchestrator 가 답을 쓴다(8ip7y9). 그런데 custom memory·skill 은 고른 node 에만 실린다(`agent_custom_context.md` I7). 그래서 운영자가 답 작성 node 에 걸어 둔 지시("수치는 정수로")는 그 turn 에 말없이 빠졌다.

ORCHESTRATOR 를 별도 PipelineType 으로 떼면 이 혼선이 사라지는지도 검토했다.

## 2. 결정 / Decision

1. **ORCHESTRATOR 는 NL2SQL 의 node 로 남는다.** 별도 PipelineType 을 만들지 않는다.
2. **ORCHESTRATOR 는 RESPONDENT·NODATA_RESPONDENT 를 고른 custom memory·skill 도 받는다.** 여러 자리로 닿은 항목도 한 번만 실린다. 맡긴 조회의 SQL agent 가 load 한 skill 본문도 받는다 — 답 작성 node 가 받는 것과 같다.
3. **`Skill` 은 ORCHESTRATOR 에 기본으로 붙는다.** 등록은 그 node 를 고른 skill 을 받아 주므로, 도구가 없으면 그 skill 은 영영 목록에 서지 못한다.
4. 답 작성 node 의 응답 형식·f-string 설정은 옮기지 않는다. 그 turn 의 답 모양은 orchestrator prompt 가 정한다.

## 3. 근거 / Why

- 런타임은 PipelineType 마다 실행기 하나로 node 를 나눈다. orchestrator 는 같은 turn 의 실행 안에서 돈다 — 타입을 떼면 이 규칙을 굽혀야 한다.
- 타입만 바꾸면 orchestrator 를 조립하는 쪽이 NL2SQL 의 node 목록에서 그 node 를 찾지 못한다. 그러면 orchestrator 가 조용히 꺼진다. ORCHESTRATOR 를 적은 custom context 도 조용히 실리지 않는다. version 마다, 개인 행마다 데이터를 옮겨야 한다.
- 빠지는 지시의 문제는 방향이 반대다 — 답 작성 node 몫이 답을 쓰는 orchestrator 에 실려야 한다. 타입을 떼면 둘이 더 멀어진다.
- node 를 묻지 않는 창구가 적는 값("받는 node 전부")은 손대지 않는다. ORCHESTRATOR 는 기본으로 꺼진 optional node 라, 그 값에 ORCHESTRATOR 가 들었든 아니든 그 항목은 답 작성 node 를 거쳐 2 로 orchestrator 에 닿는다.

## 4. 함의 / Consequences

- 노드 화면은 답 작성 node 를 고른 항목을 ORCHESTRATOR 에도 "실림" 으로 센다.
- 이미 생성된 version 의 ORCHESTRATOR node 배선에는 `Skill` 이 저절로 붙지 않는다. 기본 배선은 node 를 만들 때만 적용되기 때문이다. 그런 배포는 Pipeline 화면에서 붙인다.

## 5. 의도된 비대칭 / 예외

- 대신하는 관계는 한 방향이다. ORCHESTRATOR 를 고른 항목이 RESPONDENT 에 실리지는 않는다.
