# d5wk9v. chat 의 Orchestrator 는 데이터·보고서 두 표면의 client 이고, 보고서 표면은 데이터를 묻지 않는다 — Decision Record

⚠️ **Superseded by ADR [p4k9dm](p4k9dm-data-surface-takes-the-saved-query-tools-and-is-called-data.md)** (2026-10-22) — 본문 전체: 보고서 표면이 없어져 Orchestrator 는 데이터 표면 하나의 client 다.

> Date: 2026-10-22
> 영향 도메인: mcp_server_forward · nl2sql_runtime · custom_report · pipeline · ui_glossary
> 관계: [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) 결정 12(Orchestrator 는 데이터 표면의 client)를 **넓힌다** — 데이터 표면 하나에서 데이터·보고서 두 표면으로. 같은 ADR 의 token·익명 배포·좌표 결정(13~15)은 그대로다. [8ip7y9](8ip7y9-orchestrator-calls-agents-in-turn-and-keeps-results-in-one-turn.md) 이 세운 "데이터를 조회한 뒤 그 결과로 보고서를 만든다" 는 순서는 이 결정에서도 그대로고, 보고서를 만드는 길만 `MakeReport` 에서 보고서 표면으로 바뀐다.

## 1. 맥락 / Context

Orchestrator 가 하는 일은 데이터를 조회한 뒤 그 결과로 보고서를 만드는 것이다. 지금은 두 일이 한 표면에 섞여 있다 — 데이터 표면(`/mcp/nl2sql`)이 데이터 조회와 `MakeReport`(저장 전 초안을 화면으로 보낸다)를 함께 내고, 보고서 저작 도구(`AddDataset`·`WriteFiles`·`SaveReport` 등)를 내는 보고서 표면(`/mcp/report`)은 Orchestrator 가 쓰지 않는다.

두 표면은 한 일의 두 단계다. 데이터 조회는 데이터 표면이, 보고서 저작은 보고서 표면이 맡는 것이 각 표면의 이름과 맞는다. 그런데 보고서 표면에는 자기 `AskData` 가 있었다. 이 표면만 연결한 밖의 agent 가 데이터를 얻을 다른 문이 없어서 넣어 둔 것인데, 보고서 저작 자체와는 상관이 없다. 두 표면을 함께 연결하는 client 에는 같은 이름의 도구가 둘이 되어, 모델이 어느 쪽을 부를지 고르게 된다.

## 2. 결정 / Decision

1. **Orchestrator 는 데이터 표면과 보고서 표면 둘의 client 다.** 표면마다 client 하나이고(token 의 audience 가 표면마다 달라 한 token 으로 두 표면을 부를 수 없다), 둘 다 항상 실제 MCP(loopback HTTP)로 부른다. 보고서 표면의 주소는 `quvi.orchestrator.report-mcp-url` 로 바꾼다.
2. **보고서 표면은 `AskData` 를 갖지 않는다.** 데이터는 데이터 표면의 `AskData` 로 받고, 그 답의 `workflowId`·`index` 를 `AddDataset` 에 넘긴다. `AddDataset` 은 공용 결과 저장소에서 호출자의 답인지만 본다 — 어느 표면이 조회했는지 보지 않는다.
3. **보고서 표면의 도구는 Orchestrator 에게 `quvi_report__` 접두사를 붙여 낸다.** 이 표면의 `ListFiles`·`ReadFile` 이 Orchestrator 자신의 작업 공간 파일 도구와 같은 이름이다. 데이터 표면의 도구는 이름을 바꾸지 않는다. 표면으로 나가는 호출에는 접두사를 뗀다.
4. **Orchestrator 는 `MakeReport` 를 쓰지 않는다.** 데이터 표면에서 `GetAnswer`·`CancelAnswer`(폴링은 client 가 맡는다)와 함께 모델에게 내지 않는다. 보고서는 보고서 표면으로 만들고 `SaveReport` 로 저장하며, 저장한 보고서의 url 은 모델이 답에 적는다. `MakeReport` 자체는 데이터 표면에 그대로 있다 — 밖의 orchestrator 의 계약을 건드리지 않는다.
5. **보고서 표면이 붙지 못해도 Orchestrator 는 선다.** 그 turn 은 데이터 도구만 갖는다. 데이터 표면이 붙지 못하면 종전처럼 Orchestrator 없이 돈다.
6. **배선 화면은 내장 MCP Server 행을 표면마다 한 줄씩 비춘다.** 보기만 하는 행이라는 성질은 그대로다.

### 버린 접근

- **보고서 표면에 `AskData` 를 남기고 Orchestrator 에서만 숨기기.** 표면이 쓰지도 않는 도구를 계속 안고 가고, 이 표면만 연결한 client 가 없다면 남길 이유가 없다.
- **`MakeReport` 와 보고서 표면을 함께 내기.** 같은 일(보고서 만들기)에 길이 둘이다 — 하나는 저장 전 초안을 화면으로 보내고 하나는 바로 저장한다. 모델이 고르게 두면 같은 요청이 때마다 다른 길로 간다.
- **접두사 없이 충돌하는 이름만 빼기.** 보고서 표면의 `ListFiles`·`ReadFile` 을 빼면 초안 파일을 읽을 수 없다.

## 3. 근거 / Why

두 표면은 각자 한 가지 일을 맡고, Orchestrator 가 그 둘을 차례로 부른다. 8ip7y9 가 세운 "여러 agent 를 차례로 거치는 일은 하나의 층이 진다" 는 구조가 표면 단위로 바뀐 것이다. 바깥이 겪을 일을 우리가 먼저 겪는다는 m8qx2c 의 축도 넓어진다 — 밖의 agent 가 두 표면을 함께 연결해 데이터를 조회하고 보고서를 만드는 길을 chat 이 먼저 탄다.

## 4. 함의 / Consequences

- **`mcp_server_forward.md`** — §8a 의 `AskData`(I-R5b)가 사라지고, §8c 가 두 표면의 client·접두사·부분 연결을 말한다(I-O1·I-O5~O7).
- **`nl2sql_runtime.md` I18·`custom_report.md`·`ui_glossary.md`** — 보고서를 만드는 길과 내장 MCP Server 행.
- **밖의 client** — `/mcp/report` 만 연결해 쓰던 client 는 `AskData` 를 잃는다. 그런 client 가 없다는 것이 이 결정의 전제다.
- **`MakeReport` 의 화면 전달 경로**(`OrchestratorState.reportAttempted`·`DataSurfaceToolHandler` 의 초안 전달·`Nl2sqlAgentState.reportDraft`)는 Orchestrator 가 더는 타지 않는다. 지우는 일은 이 결정에 넣지 않았다.
- **도구 목록이 길어진다** — 보고서 도구 열두 개가 보고서와 상관없는 turn 에도 실린다. 덜어야 하면 Tool Policy 로 끈다.
- **초안이 turn 을 넘는다** — 초안은 text_store 에 살지만 MCP session 은 turn 마다 새로 열려 read-before-edit 증거가 사라진다. 모델이 `draftId` 를 이어 들고, 고치기 전에 다시 읽게 된다.

## 5. 의도된 비대칭 / 예외

- **저장한 보고서는 화면에 자동으로 열리지 않는다.** 종전 `MakeReport` 의 초안은 답과 함께 화면의 보고서 자리에 열렸다. 이제 url 이 답에 적힐 뿐이다. ⚠️ 이 비대칭은 ADR [k3m7pz](k3m7pz-orchestrator-takes-the-whole-chat-input-and-the-screen-applies-the-edit.md) 가 닫는다 — 저장 결과를 화면이 연다.
- **접두사는 보고서 표면에만 붙는다.** 데이터 표면은 밖의 orchestrator 와 같은 이름을 쓴다는 규칙(I-O1)을 지키고, 이름이 겹치는 쪽에만 예외를 둔다.
