# 0040. Supervisor 에이전트 제거 — nl2sql 세션 흡수 — Decision Record

⚠️ **Partially superseded by ADR [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md)** (2026-10-23) — §2 의 "classify/killjoy 는 session-gated 내부 노드" 와 §5 의 그 이중 게이트, §4·Changelog 의 `isResume` 프록시(`conversationContext` 가 채워졌는가): CLASSIFY_INTENT·KILLJOY 는 어떤 turn 에서도 돌지 않는다 — 범위 밖 질문을 거르는 것은 quvi 를 부를지 정하는 orchestrator 의 몫이다. 재개 판정은 재개 진입이 세운 `resumed` 사실로 한다. supervisor 를 걷고 nl2sql 이 `sessionId` 로 session 을 소유한다는 결정은 그대로 유효하다.

> Date: 2026-07-04
> 영향 도메인: conversation.md, web_integration.md, nl2sql_runtime.md, knowledge.md

## 1. 맥락 / Context

chat 진입은 supervisor 라는 별도 에이전트가 소유했다: `SupervisorService`(세션 getOrCreate·
fresh/resume 판정·finish·runtime 첨부 적재), `ExecuteSupervisor`(classifyIntent → relevance 분기 →
NL2SQL in-process 위임 또는 killjoy), `SupervisorWorkflowRegistry`(별도 캐시), `SupervisorAgentState`
(NL2SQL 응답 미러 + waitingChild 라우팅). supervisor 는 자기 workflowId 를 그대로 nl2sql 에 넘겨
같은 workflow tree 를 공유했다 — 즉 supervisor 는 **nl2sql 위에 얹힌 얇은 세션/분류 레이어**였다.

이 이중 레이어가 낳은 비용:
- **이중 상태·이중 체크포인트** (`"supervisorState"` vs `"finalState"`), 이중 registry, 응답 미러
  (sql/columnMetadata/... 를 supervisor state 로 다시 복사) — 한 turn 을 두 곳에서 관리.
- **분류/위임 glue** (delegateToNl2sql/applyNl2sqlResponse/runFresh/runResume) 가 순수 배관.
- MCP per-user 정체성·중단(stop)·CANCELLED 종단·runtime 첨부 등 cross-cutting 배선이 두 레이어에
  갈라져, 한쪽만 고치면 반쪽이 깨지는 함정(예: stop endpoint 는 `/chat` 에만 존재).

## 2. 결정 / Decision

**supervisor 에이전트를 완전히 제거하고, nl2sql 이 optional `sessionId` 를 받아 세션을 직접 소유한다.**

- **세션 판별자 = 요청의 `sessionId` 유무** (client-minted UUID). 별도 flag 없음. 있으면 서버가
  turn lifecycle 소유(fresh/resume 판정 + workflowId 발급 + history 재구성 + finalAnswer/sql/columnLabels
  영속). 없으면 기존 stateless one-shot 경로 그대로.
- **classify/killjoy 는 session-gated 내부 노드**로 nl2sql 그래프 앞단에 삽입. **이중 게이트**:
  config(파이프라인에 스텝 존재) ∧ sessionId 있음 ∧ fresh. 순수-SQL 배포는 스텝 미포함으로 끈다(escape hatch).
- **quvi 는 chat endpoint 없음** — `/nl2sql`·`/ws/nl2sql` 만. raw `Nl2sqlResponse` 만 반환하는 UI-agnostic
  엔진. chat envelope(content[] parts) 포장은 **web_quvi** 가 소유(`Nl2sqlResponse`→envelope reshape).
- rename 없음 — nl2sql 명칭 유지, B2B `/nl2sql` 계약 불변(sessionId 안 보내면 동작 동일).

버린 접근: supervisor 를 유지한 채 배선만 정리 — 이중 레이어의 근본 중복을 남기므로 기각.

## 3. 근거 / Why

supervisor 가 하던 일은 (a) 세션 I/O, (b) 분류/off-topic 게이트, (c) nl2sql 위임뿐이었고, (c)는
in-process 자기위임(같은 workflowId)이라 **레이어 경계가 실체 없는 배관**이었다. classify/killjoy 는
그냥 nl2sql 그래프의 앞 노드로 표현 가능하고(behavior-preserving re-home), 세션 I/O 는 nl2sql 진입
계층으로 흡수하면 이중 상태/체크포인트/registry 가 통째로 소멸한다. 부등호를 뒤집은 요인: 흡수가
**behavior-preserving** 이라는 확신 — classify/killjoy·LLM 호출·finish 분기가 그대로 옮겨질 뿐이라
런타임 동작이 보존된다(단일 원자 PR 로 안전하게 커버 가능).

## 4. 함의 / Consequences

- **`conversation.md`** — fresh/resume 판정·cancel-and-replace·history 재구성이 nl2sql sessionId 진입의
  invariant. 세션모드는 직전-turn 을 trace 에서 재구성한다 (무세션 direct 호출자의 `previousTurns`
  echo 와 대칭 — 단 그 echo 필드는 작성 다음날 제거됐다, Changelog 2026-07-28 참조).
- **`web_integration.md`** — [Supervisor] 그룹 폐기. quvi 는 raw `Nl2sqlResponse`, envelope 매핑은
  web_quvi 소유(구 `AgentResponseMapper.fromSupervisor` 로직 이관). stop(`/nl2sql/{wf}/stop`)·CANCELLED
  종단·스트리밍 wire(`ChatServerToClient`)는 `/ws/nl2sql` 단일 경로.
- **`nl2sql_runtime.md`** — session·classify/killjoy 노드·단일 registry(`Nl2sqlWorkflowRegistry`)·단일
  체크포인트(`"finalState"`). classify 후 conversationContext compose 순서(isResume 프록시 보존).
- **`knowledge.md`** — runtime 첨부 raw→built 변환(`RuntimeAttachmentBuilder`)이 nl2sql 진입 계층
  소유(세션 스코프 duckdbRef). 소비쪽(sqlAgent tool handler)은 불변.

## 5. 의도된 비대칭 / 예외

- **classify/killjoy 는 config ∧ session 이중 게이트** — 노드가 존재해도 sessionId 없으면 안 돎.
  sessionless B2B 에 relevance gate 를 걸면 `/nl2sql` raw 예측성(web I6)이 깨지므로 의도적 비대칭.
- **기존 `WorkflowType.SUPERVISOR` row 는 backfill 안 함** — 읽기가 workflow_type 을 더 안 보고
  sessionId 기준으로 바뀌어 옛 문자열이 무해하게 잔존(과거 trace 보존). 삭제도 안 함.
- **runtime 첨부는 WS 전용** — 공개 REST `/nl2sql` 은 attachment-free 유지(`Nl2sqlRequest` 무변경).
  duckdbRef 가 세션 스코프라 진입 계층만 만들 수 있다.

## Appendix

### Changelog
- **2026-07-04** — 신규 작성. supervisor 제거 + nl2sql 세션 흡수 결정 정착. 구현: 일회성 계획
  `docs/nl2sql_session_plan.md`. PR #794(라벨 일관성·캐시 보호) label-품질 작업을 흡수 아키텍처 위로
  재정착(#794 결정 유지, 진입-계층 좌표로 갱신).
- **2026-07-28** — 직전-turn 주입을 프롬프트 텍스트 블록 → sql_agent 대화 메시지 seed 로 전환.
  `PriorTurn` DTO·`PriorTurnContextRenderer`·`Nl2sqlAgentState.previousTurns`·classify 후 compose 제거.
  새 좌표: `SessionTurn` + `SessionTurnMessageFactory`, seed 는 진입 계층(`Nl2sqlWorkflowRegistry`).
  invariant 는 `nl2sql_runtime.md` I12.
  같은 전환을 라벨 축에도 적용 — `assembleColumnLabels`(세션 전역 `putIfAbsent` 병합 맵) 제거,
  `SessionLabelTurn` + `SessionLabelMessageFactory` 로 LabelNode 의 직전 회차 교환을 재생한다.
  영속 키도 교체 — `WORKFLOW.columnLabels`(전체 columnMetadata) → `WORKFLOW.decidedColumnLabels`
  (LLM 이 정한 컬럼만). 종전 키는 SL/캐시 해소분이 구분 없이 섞여 "LabelNode 가 정한 것"을 복원할 수
  없었고, **그 해소분은 어떤 소비자도 읽지 않았다**(쓰기 1곳·읽기 1곳뿐이었고 web_quvi·novelty·trace 는
  `inputQuestion` 만 본다). 키를 바꿔 도입하므로 옛 turn 은 자동으로 재생에서 빠진다 — 옛 전체-라벨
  행을 LLM 발화로 오인해 재생하는 사고를 막는다. invariant 는 I13.
  무세션 호출자의 `previousColumnLabels` 맵 채널은 무변경 — 세션모드만 맵을 쓰지 않는다.
  - **왜 남아있었나 (기록 없이 사라질 뻔한 경위)**: `PriorTurn` 은 원래 **무세션 direct 호출자
    (SI 플랫폼 등)가 직전 turn 을 client-echo 하는 wire 계약**으로 들어왔다(`48a69305b`, 본 ADR 과 동일
    커밋 — request 필드 + 서버측 trace 재구성이 한꺼번에). 그 request 필드는 **다음날 제거**됐고
    (`e2bbe8601` "fix: rm previous turns column", `columns` 필드도 함께), 남은 DTO·전용 렌더러·전용
    char 예산은 **wire 계약이라는 존재 이유가 사라진 뒤에도 존속**했다. §4 의 "`previousTurns` echo 와
    대칭" 문장이 그 시점부터 dangling 이었다.
  - **의도된 비대칭 (현재)**: 무세션 호출자는 라벨 일관성은 `internalOptions.previousColumnLabels`
    채널로 받지만 **집계식 일관성 채널은 없다**(2026-07-05 이후). 세션 없이 직전 SQL 을 넘길 wire 가
    없으므로, 그쪽은 `conversationContext` inline prepend 로 계속 커버한다 (`conversation.md` §5).
  - **함께 정리된 순서 제약**: classify 후 compose 가 사라지면서 "직전-turn 합성은 classify 이후"
    라는 B+.2 제약도 소멸했다. **`isResume` 프록시(= `conversationContext` 가 채워졌는가)는 그대로
    유효하다** — 다만 그 값의 유일한 생산자가 이제 classify 의 `user_intent` 뿐이므로, 다른 스테이지가
    `conversationContext` 를 쓰기 시작하면 resume 판정이 false-positive 로 깨진다.
