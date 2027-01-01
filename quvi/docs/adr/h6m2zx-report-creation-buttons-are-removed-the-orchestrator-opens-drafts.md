# h6m2zx. 보고서를 만드는 버튼을 걷는다 — 초안은 Orchestrator 가 연다 — Decision Record

⚠️ **Partially superseded by ADR [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)** (2026-10-23) — 결정 4(report agent 와 그 엔드포인트·화면(보고서 수정 등)은 지우지 않는다): 걷었다. 저장된 보고서를 고치는 것도 Orchestrator 다 — `LoadFromCanvas` 로 가져와 고친 것을 초안으로 다시 연다.

> Date: 2026-10-22
> 영향 도메인: chat_workspace · custom_report · ui_ux
> 관계: [k3m7pz](k3m7pz-orchestrator-takes-the-whole-chat-input-and-the-screen-applies-the-edit.md) 가 연 길을 잇는다. 초안을 여는 수단은 [v3c8nq](v3c8nq-orchestrator-opens-and-loads-the-canvas-by-tool-not-by-prompt.md) 의 `OpenInCanvas` 다.

## 0. 요약 / TL;DR

조회 결과 화면의 「새 보고서」·「보고서에 추가」와 빈 보고서 자리의 「마지막 답변으로 보고서 만들기」를 걷고, 운영 설정의 `resultToReport` 자리도 없앤다. 보고서를 만드는 입구는 Orchestrator 하나다.

## 1. 맥락 / Context

Orchestrator 는 report agent 를 쓰던 고객의 요청으로 생겼다. 같은 채팅 영역이 데이터 질의와 보고서 만들기·고치기를 동시에 하는데, 그 둘을 모드로 가르는 화면을 고객이 구분하지 못했다. 두 일을 Orchestrator 하나로 합친 이유다(k3m7pz).

그런데 이 세 버튼은 모드를 가르던 쪽의 입구다 — 결과를 보다가 누르면 quvi 안 report agent 가 돌아 보고서를 만든다. Orchestrator 가 화면 코드를 쓰고 Canvas(보고서 자리)에 초안으로 여는 길(v3c8nq)이 생긴 뒤에는, 같은 요청이 때마다 다른 길로 간다.

## 2. 결정 / Decision

1. 「새 보고서」·「보고서에 추가」(조회 결과 화면)와 「마지막 답변으로 보고서 만들기」(빈 보고서 자리)를 걷는다. 모든 배포에서다 — Orchestrator 가 없는 배포는 보고서를 만들 입구가 없어진다(의도).
2. 운영 설정의 `resultToReport` 자리를 `ChatSurface` 에서 걷는다. 저장은 이름을 키로 한 sparse JSON 이라 배포에 남은 값은 읽히지 않을 뿐 해가 없다.
3. 빈 보고서 자리의 안내는 버튼 대신 채팅에서 말하도록 한다.
4. 이 결정은 report agent(`customReportGenerate`·`customReportRefine` 노드)와 그 엔드포인트·화면(보고서 수정 등)을 지우지 않는다. 그것은 저장된 보고서를 제자리에서 고치는 길과 dataset(칩) 편집이 Orchestrator 로 옮겨 간 뒤의 일이다.

### 버린 접근

- **Orchestrator 배포에서만 정책으로 끄기.** 정책으로 끄는 길은 이미 있었지만, 화면에서 두 입구가 공존하는 것이 문제의 원인이라 배포마다 갈리게 두지 않는다.

## 3. 근거 / Why

모드를 가르던 입구를 남겨 두면 "보고서는 어디서 만드는가" 에 답이 둘이다. 입구를 하나로 두면 사용자는 만들고 싶은 것을 채팅에 말하기만 하면 된다.

## 4. 함의 / Consequences

- **`custom_report.md`** — 초안 생성 요청을 보내던 화면이 없어졌다. `/custom-report/generate` 는 호출하는 화면이 없는 채로 남는다(report agent 은퇴 때 함께 정리).
- **`chat_workspace.md`·`nl2sql_runtime.md`** — 초안을 여는 기존 길(`createNew`)만 남는다.
- **보고서에 dataset 을 더하던 길**(`Dashboard.addDataset`)은 부르는 화면이 없어졌다.

## 5. 의도된 비대칭 / 예외

- Orchestrator 가 없는 배포에서는 새 보고서를 만들 수 없다. 이미 저장된 보고서는 계속 열리고 갱신·공유된다.

## Appendix

### Changelog
- **2026-10-22** — 신규 작성.
