# 0016. Agent state god-object → `AgentDomainState` composition — Decision Record

> Date: 2026-05-14
> 영향 도메인: 코드 구조 — agent state (spec invariant 무변경). `agent/{nl2sql,quvibot,report}`.

## 0. 요약 / TL;DR

모든 tool-calling agent가 공유하던 god-object `AgentState`를 **`ToolCallingAgentContext`
(루프 인프라 공용) + `AgentDomainState`(도메인별 state) composition**으로 분리한다.
한 agent의 도구 핸들러가 다른 agent의 state에 접근하는 일이 컴파일타임에 차단된다.

## 1. 맥락 / Context

`AgentState`는 (a) 에이전트 루프 인프라 필드(workflowId·conversationMessages·
toolHistory·finalAnswer 등)와 (b) nl2sql 도메인 필드를 한 클래스에 섞은 god object
였다. ReportAgent/QuviBot가 같은 `AgentState`를 공유하면 god object가 영구화되고,
새 agent 추가 시 "AgentState 어디에 끼워넣지" 마찰 + cross-agent state 오염이
구조적으로 가능했다. ReportAgent([0015](0015-report-viewspec-authoring-agent-on-vfs.md))를
깨끗한 경계 위에서 출발시키려면 이 분리가 선행돼야 했다.

## 2. 결정 / Decision

- **`ToolCallingAgentContext`** = 모든 tool-calling agent가 공유하는 루프 인프라 상태
  (`AbstractToolCallingNode`가 만지는 cross-cutting 필드만).
- **`AgentDomainState` interface** `{ ToolCallingAgentContext agentContext(); }`.
  도메인별 state(`Nl2SqlAgentState`/`QuviBotAgentState`/`ReportAgentState`)는 자기
  필드만 갖고 이 interface를 구현.
- **`Node<S>` / `AbstractToolCallingNode<S extends AgentDomainState>` / `ToolHandler<S>`
  generic화** — 서브클래스가 도메인 필드에 타입 안전하게 직접 접근.

## 3. 근거 / Why

god object는 (a) 새 agent 추가 시 state 끼워넣기 마찰 (b) 한 agent의 핸들러가 다른
agent의 state를 건드릴 수 있는 오염을 허용한다. composition은 cross-agent 접근을
**컴파일타임에 차단**하고, 새 agent 추가가 기존 state를 건드리지 않게 한다. chat
측의 `Supervisor → NL2SQL` hub-worker 분리와 같은 정신 — 한 클래스가 여러 도메인을
hosting하지 않게 한다.

## 4. 함의 / Consequences

- `agent/*` 코드 구조 변경 — node/handler가 generic `Node<S>`/`ToolHandler<S>`로.
  **spec invariant 변경 없음** (순수 내부 코드 구조 결정 — [0002](0002-monorepo-transition.md)·
  [0003](0003-engine-subtree.md)류). nl2sql/quvibot는 동작 불변(컴파일러 수준 변경),
  report는 이 경계 위에서 신규 출발.

## Appendix

### Changelog
- **2026-06-08** — `docs/coding_agent_for_chart.md` §3.2(2026-05-14)에서 salvage.
  ReportAgent([0015](0015-report-viewspec-authoring-agent-on-vfs.md)) 도입이 강제한
  cross-cutting refactor라 별도 ADR로 분리(전 agent 영향 — 사용자 결정).
