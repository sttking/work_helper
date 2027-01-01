# 0020. 외부 nl2sql 계약의 HITL-state 노출 — additive `status` 필드 (A2A `input-required` 어휘 mirror)

⚠️ **Partially superseded by ADR [0173](0173-nl2sql-response-lists-every-sql-and-has-no-representative.md)** (2026-09-26) — §2 의 additive·하위호환 field 유지와 §5 의 resume 진입: `status` 는 additive 가 아니고 값은 A2A v1.0 표기(`TASK_STATE_*`)다. `success`·`currentTool` 은 없어진다(`reQuestionMessage` 는 남는다). `/nl2sql/resume` 도 없어졌다. 상태를 명시 field 로 내고 A2A 어휘를 따른다는 방향은 유효하다.

> Date: 2026-06-16
> 영향 도메인: `nl2sql_runtime.md`(외부 응답 contract), `conversation.md`(direct caller resume). [[0009-agent-response-envelope]] 의 "외부 nl2sql 계약 불변" 비대칭을 *additive 로 유지한 채* 확장.

## 1. 맥락 / Context

QUVI 는 답을 바로 못 줄 때 사용자에게 되묻고(ReQuestion) 대기한다 — 이게 QUVI 의 HITL(명료화 되물음). 내부 chat 경로는 통합 envelope `AgentResponse` 가 이 상태를 `status=NEEDS_INPUT` + `interrupt` 로 명시 노출한다([[0009-agent-response-envelope]]). 그러나 B2B 협력사가 chat UI 없이 직접 호출하는 `/nl2sql` 의 응답은 flat `Nl2sqlResponse` 이고, 여기엔 그 상태 필드가 없다 — ADR 0009 가 "외부 계약은 변경 비용·리스크가 달라 불변"으로 envelope 적용을 제외했기 때문.

그 결과 외부 호출자는 응답만 보고 "(a) 최종 답인지 (b) 되묻는 중(HITL 대기)인지"를 프로그램으로 구분할 깨끗한 신호가 없다. 실제로는 `currentTool == "ReQuestion"` + 비어있지 않은 `reQuestionMessage` 로 *감지는 가능*하지만, 이는 내부 도구 이름이 외부 계약의 de-facto 상태 신호 역할을 하는 implicit·미문서화 경로라 계약으로 약하다. (발단: 외부 협력사 지적 — "응답 구조로 HITL 여부를 못 가른다, 표준 프레임워크엔 그 필드가 있다.")

표준 지형: LangGraph(`__interrupt__`)·Google ADK(`long_running_tool_ids`)는 *framework-internal runtime* 신호라 외부 wire 계약의 컨벤션이 아니다. **외부로 나가는 상태 신호를 컨벤션으로 가진 건 A2A(Agent2Agent) 프로토콜의 `TaskState` enum(`input-required`/`auth-required`) 뿐이다.**

## 2. 결정 / Decision

**외부 `/nl2sql` flat 응답에 HITL 상태를 명시 `status` 필드로 additive 노출하고, 값 어휘는 A2A `TaskState` 를 mirror 한다 — 단 A2A 프로토콜 자체는 채택하지 않는다.**

- **`Nl2sqlResponse.status`** 추가 — `completed` | `input-required` | `failed`. wire 표기는 A2A 정본 소문자-하이픈(`Nl2sqlStatus` enum + Jackson `@JsonValue`).
  - ReQuestion 되물음 중 → `input-required`, error → `failed`, 그 외 완료 → `completed`.
- **additive only.** 기존 `success`/`currentTool`/`reQuestionMessage` 불변 — `reQuestionMessage` 가 needs-input payload(되묻는 내용) 역할을 그대로 한다. `status` 는 implicit 신호를 명시 필드로 *승격*한 것이라 옛 호출자는 모르는 필드로 무시(forward-compat).
- **어휘만, protocol 은 아니다.** A2A 의 Task 객체·JSON-RPC 메서드·서버 보유 task 상태(stateful task lifecycle)는 채택하지 않는다.
- **resume = 기존 workflowId-keyed ephemeral + stateless fallback. durable 은 미도입.** direct 호출자는 두 경로로 재개한다 — (1) **`/nl2sql/resume`**(원 호출의 `workflowId` + 사용자 답 `newQuestion`): 서버가 workflowId 로 in-memory 대기 state 를 찾아 직전 맥락 그대로 이어간다(ephemeral, 단일 프로세스 · TTL ~600s, `Nl2sqlWorkflowRegistry`). (2) **`/nl2sql` 재호출**(사용자 답을 새 질문으로, history 를 `conversationContext` 에 prepend): 완전 stateless 라 (1)이 만료돼도 항상 동작하는 durable fallback. 이미 존재하는 메커니즘이라(축 C-(c)) 본 결정은 이를 *추가하지 않고 명문화*만 한다. 서버 보유 state 를 durable(장시간·cross-process)로 끌어올리는 것(C-(b))은 미도입.
- **enum 은 닫지 않는다.** 미래 인증류 HITL 을 위해 `auth-required`(A2A) 자리를 비워둔다 — 지금 구현하진 않되 enum 설계가 단일값으로 굳지 않게.
- 버린 접근: (i) 전체 envelope 화(`/nl2sql` → `AgentResponse`) — ADR 0009 외부 계약 불변과 정면 충돌, breaking. (ii) A2A 프로토콜 전면 채택 — sessionless 와 충돌(§3). (iii) QUVI-native `NEEDS_INPUT` 문자열을 그대로 외부 노출 — 외부로 나가는 상태 신호의 벤더 중립 표준은 A2A 라, interop 어휘를 택함.

## 3. 근거 / Why

- **외부 신호의 표준은 A2A 뿐.** "내부 agent 를 어떻게 짓느냐"는 LangGraph/ADK 가 표준격이지만 그건 runtime-internal 이다. "외부로 상태를 어떻게 알리느냐"의 벤더 중립 wire 컨벤션은 A2A 의 `input-required` 가 유일 — 외부 계약에 mirror 할 대상은 후자.
- **additive 가 ADR 0009 비대칭을 지킨다.** flat 계약을 안 깨고(옛 호출자 무시) 구분 가능성만 더한다 — ADR 0009 의 "외부 nl2sql 불변" 원칙을 *완화가 아니라 유지*. (envelope 화였다면 완화였을 것.)
- **전체 A2A 가 아닌 이유.** A2A 는 stateful task 모델(서버가 `taskId` 로 task 상태 보유, `tasks/resubscribe` 로 재개)이다. 외부 `/nl2sql` 은 `conversation.md` 가 의도적으로 sessionless 로 둔 경로 — 서버 보유 task 상태를 도입하면 그 비대칭이 깨지고, LangGraph 식 durable interrupt machinery(checkpoint 직렬화·복원)가 필요해진다. 현 HITL 은 *짧은 인터랙티브 세션 안의 명료화 되물음*이라 그 machinery 는 과한 비용(YAGNI). 그래서 *상태 어휘*만 빌리고 *resume/task 생애주기*는 안 받는다.
- **벤더 종속 회피.** `CLAUDE.md` 의 외부 필드 vendor-neutral 제약과 정합 — A2A 는 open standard 라 특정 SDK 모양 종속이 아니다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md`** — §3 에 새 invariant I7(외부 응답 HITL-state 필드) 추가. I6(single mirror + executions[]) 의 additive shape 의 연장.
- **`conversation.md`** — §5 의도된 비대칭에 "direct caller 의 needs-input resume = caller 책임(서버 보유 키 없음)" bullet 추가. 기존 "conversation history 입력 비대칭"의 연장선.
- 코드: quvi `dto/nl2sql/Nl2sqlStatus`(신규 enum, `@JsonValue`) + `Nl2sqlResponse.status`(필드) + `Nl2sqlWorkflowExecutor.toResponse`(파생 한 줄). 유일 빌드 사이트라 한 곳 수정으로 `/nl2sql`·`/nl2sql/resume`·supervisor 위임 전 경로 커버.
- **web_quvi `QuviNl2SqlResponse`** 는 quvi `Nl2sqlResponse` 와 별개 DTO(facade)라 무영향 — 원하면 독립적으로 status 를 채택.
- 옵션 A-(a)/(b) + B(A2A) + C-(c)(기존 ephemeral `/nl2sql/resume`) + C-(a)(stateless fallback) 조합. C-(b) durable 은 미도입.

## 5. 의도된 비대칭 / 예외

- **내부 `NEEDS_INPUT`(enum name 대문자) ↔ 외부 `input-required`(A2A 소문자-하이픈)** 의 어휘 분리는 의도적이다 — 내부 envelope 은 QUVI-native 어휘(ADR 0009), 외부 계약은 interop 표준(A2A). 매핑은 `NEEDS_INPUT ↔ input-required` 1:1. 두 곳을 같은 문자열로 강제하지 않는다(내부 소비자와 외부 소비자의 표준이 다름).
- **durable interrupt-resume 은 채택하지 않는다.** 외부 호출자 resume 은 ephemeral(`/nl2sql/resume`, in-memory · TTL ~600s) + stateless 재호출(`conversationContext`)까지이고, durable(장시간·cross-process 보존)은 아니다. 이를 durable 로 끌어올릴 정당화 트리거 = (i) 시간 단위 write-승인형 HITL 또는 (ii) multi-worker 수평 확장(재개가 pause 한 프로세스와 다른 워커에 떨어짐). 그 트리거가 오면 별도 ADR 로 연다 — 그 자리는 `Nl2sqlAgentState.toPersistedStateMap()` 이 이미 audit-grade 로 열어둔 seam.

## Appendix

### Changelog
- **2026-06-16** — 신규 작성. 외부 `/nl2sql` 에 additive `status`(A2A `input-required` mirror) 결정 + 기존 resume 경로(ephemeral `/nl2sql/resume` + stateless `conversationContext` 재호출) 명문화. A2A 프로토콜 전면 채택·durable interrupt-resume 은 §5 트리거 시 별도 ADR.
