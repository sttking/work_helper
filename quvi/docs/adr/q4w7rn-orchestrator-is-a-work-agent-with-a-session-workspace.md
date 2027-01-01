# q4w7rn. 내부 Orchestrator 는 작업 공간을 가진 업무 agent 다 — Decision Record

> Date: 2026-10-21
> 영향 도메인: nl2sql_runtime · pipeline · chat_workspace · display_masking
> 관계: [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) 결정 12(Orchestrator 는 데이터 표면의 client)를 이어받아 그 client 가 쥘 **도구와 작업 공간**을 정한다. 이슈 #2219.

## 1. 맥락 / Context

QUVI 의 Orchestrator 가 설 자리는 밖의 orchestrator(Claude · ChatGPT · 고객사 자체)를 쓰지 못하는 사람들이다 — 폐쇄망이고, MCP 를
연결해 본 적이 없고, 코딩 agent 도 없다. 그들에게는 데이터 연결만으로 모자란다. 평소 하던 업무(엑셀을 올려 회사 데이터와 맞대 보고
양식을 채우는 일)를 그 위에서 하게 하려면, 파일을 두고 읽고 쓰는 자리와 긴 일을 이어 가는 힘이 있어야 한다.

## 2. 결정 / Decision

1. **Orchestrator 는 자기 PipelineType(`ORCHESTRATOR`)이다.** 루프 node(ORCHESTRATOR)와 CONTEXT_COMPACT 를 갖는다. 코딩 agent 형태가
   아니라 **작업 공간 위에서 산출물 파일을 만드는 업무 agent** 다.
2. **내장 도구는 작업 공간이나 agent 자신의 상태만 다룬다.** 바깥 시스템을 건드리는 것은 데이터 표면을 포함해 전부 MCP 로 온다 —
   Tool Policy 가 한 가지 방식으로 모든 도구를 재고, 밖의 orchestrator 가 겪는 길을 먼저 겪는다. 내장은 `ListFiles`·`ReadFile`·
   `WriteFile`·`SaveResultToFile`·`UpdatePlan`·`Skill` 이다.
3. **`WriteFile` 이 docx·pptx 와 양식 채우기를 한다.** 바이너리를 못 쓰는 것은 필요에서 나온 제약이 아니었다. 새 도구를 늘리지 않고
   `template` 유무로 새로 쓰기와 채우기를 가른다. 코드 실행 없이 Java 의 고정 모듈로 쓰므로 샌드박스가 없는 배포도 같은 능력을 갖는다.
4. **표는 파일로 옮길 때도 가린 값이다.** `SaveResultToFile` 은 데이터 표면의 `GetResultPage` 로 읽는다 — 원본을 읽는 다른 길을 두지
   않는다. 올린 파일의 식별자와 가린 값을 맞대는 문제는 이 결정이 풀지 않는다.
5. **긴 일은 접어서 잇는다.** QuviBot·보고서 agent 가 쓰는 `MidTurnCompaction` 을 그대로 쓰고, 회차 상한 기본을 8 에서 24 로 올린다.
   계획(`UpdatePlan`)은 작업 공간에 남아 다음 발화로 이어진다.
6. **만든 파일은 서명 링크로 답 아래에 건넨다.** 행 파일 링크와 같은 방식(링크가 곧 권한, 한 시간)이다.
7. **코드 실행은 이 결정에 없다.** 샌드박스가 없는 배포에서는 코드 실행 도구가 목록에 서지 않는다 — 호스트에서 대신 돌리는 길을 두지
   않는다.

### 버린 접근

- **`FillTemplate`·`WriteDocument` 를 따로 두기.** `WriteFile` 하나가 확장자로 형식을 정하는 편이 일관되고 도구 수가 는다.
- **계획을 text store 나 새 table 에 두기.** 작업 공간의 내부 파일이면 수명이 작업 공간과 같아 정리 경로가 하나다.
- **`Suggest*Context` 를 이 PR 에서 Orchestrator 에 열기.** 그 도구들은 NL2SQL turn 의 Suggestion 수집과 이어져 있어 별도 설계가 든다.

## 3. 근거 / Why

도구를 늘리는 대신 **한 능력(파일 쓰기)을 확장자로 펼치고**, 데이터는 이미 있는 문(MCP)으로 받는다. 샌드박스가 없는 곳에서도 업무
도구가 서야 하므로 고정 모듈이 기본이고, 코드 실행은 있을 때만 얹는 것이다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md` I18** — 작업 공간·내장 도구·만든 파일·긴 일.
- **기존 QuviBot** — `WriteFile` 의 인자가 늘었다(더하기만이라 기존 호출은 그대로). 파일 도구 핸들러는 `WorkspaceToolState` 를 본다.
- **seed** — ORCHESTRATOR node 의 기본 도구에 파일 도구·`SaveResultToFile`·`UpdatePlan` 이 더해진다(제품 소유 행이라 기동에 반영).

## 5. 의도된 비대칭 / 예외

- 만든 파일 칩은 **대화 저장에 싣지 않는다** — 링크가 한 시간 뒤 닫히므로 다시 연 대화에는 없다.
- `UpdatePlan` 의 계획은 **같은 작업 공간 안에서만** 이어진다 — 작업 공간이 보존 기간 뒤 지워지면 함께 사라진다.

## Appendix

### 미결

- 샌드박스(세션별 컨테이너)와 코드 실행 도구.
- 올린 파일의 식별자와 가린 값을 맞대는 길(`display_masking.md`).
- Orchestrator 가 등록 MCP 서버를 node 에 거는 길.
- 사용자가 직접 만드는 개인 skill·memory 의 도구.

### Changelog
- **2026-10-21** — 신규 작성.
