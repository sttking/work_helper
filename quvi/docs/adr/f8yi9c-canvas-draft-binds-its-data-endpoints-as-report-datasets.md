# f8yi9c. Canvas 초안은 끼운 Data Endpoint 를 보고서 dataset 으로 잇는다 — Decision Record

> Date: 2026-10-23
> 영향 도메인: nl2sql_runtime · custom_report · mcp_server_forward
> 관계: [v3c8nq](v3c8nq-orchestrator-opens-and-loads-the-canvas-by-tool-not-by-prompt.md)·[h6m2zx](h6m2zx-report-creation-buttons-are-removed-the-orchestrator-opens-drafts.md) 가 연 초안 길을 잇는다.

## 0. 요약 / TL;DR

`OpenInCanvas` 는 문서에 끼운 Data Endpoint 마다 그 SQL 을 초안의 dataset 으로 싣고, 끼운 스크립트의 `endpoint(id)` 를 그 dataset 을 읽게 바꾼다. 저장한 보고서의 갱신·자동 갱신이 바꾼 행이 화면에 닿는다.

## 1. 맥락 / Context

Orchestrator 가 만든 화면은 `WriteFile` 이 끼운 행(`window.quvi.endpoints`)을 읽는다. 초안을 열 때 화면은 그 답의 마지막 성공 표 하나를 dataset 으로 붙였는데, 문서는 그 dataset 을 읽지 않았다. 그래서 저장한 보고서를 갱신해도(자동 갱신 포함) 숫자는 쓴 시점에 머물렀고, endpoint 를 여럿 쓴 화면은 dataset 이 하나뿐이었으며, 앞 turn 에서 조회한 화면은 dataset 이 아예 없었다.

## 2. 결정 / Decision

1. `OpenInCanvas` 는 끼운 스크립트에서 endpointId 를 끼운 순서대로 읽어, 이 사람이 찾을 수 있는 endpoint 의 SQL·질문을 초안의 `datasets` 로 싣는다. 끼운 순서가 dataset 번호다. 찾지 못한 endpoint 는 잇지 않고 스냅샷으로 남는다.
2. 끼운 스크립트는 endpointId → dataset 주소(`dataset_N`)를 글자 그대로 갖고, `endpoint(id)` 는 보고서 안(데이터 다리가 있을 때)이면 그 dataset 을 보고서 데이터 길로 읽는다. 주소를 글자로 싣는 것은 chip 이 쓰이는지를 문서에서 그 글자를 찾아 판정하기 때문이다 — 번호로 조립하면 chip 을 지울 때 쓰임을 못 찾아 경고 없이 지워진다.
3. 묶인 endpoint 는 초안 문서에서 행을 걷고 열 정보만 남긴다. 다리가 없거나 답하지 않으면(저장 전 초안, 공유 보고서의 읽기 실패) 빈 행을 준다. 저장한 문서는 공유되면 여는 사람에게 그대로 가는데, 끼운 행은 쓴 사람으로 가린 값이기 때문이다. 작업 공간의 파일은 바꾸지 않으므로 거기서는 끼운 값 그대로다. 묶이지 않은 endpoint 는 끼운 값으로 남는다.
4. 화면은 초안의 `datasets` 가 있으면 그것을 chip 들로 싣고, 없을 때만 지금처럼 마지막 성공 표를 쓴다. 저장은 기존 다중 dataset 저장 길이다 — 초안에 행이 없어 저장 때 SQL 이 한 번 돈다.
5. 제품 skill 「보고서·차트 만들기」는 값을 `await window.quvi.endpoint(id)` 로 읽게 한다.

### 버린 접근

- **보고서를 그릴 때 서버가 최신 행을 문서에 다시 끼우기.** 동기 읽기(`endpoints[id]`)를 그대로 살리지만, 보고서 데이터 길이 지는 열람자별 가림·공유 보고서의 여는 사람 칸·기간 정책을 그리기 쪽에 한 벌 더 만들게 된다.
- **읽기에 실패하면 끼운 스냅샷으로 떨어지기.** 저장 전 초안이 숫자를 보여 주지만, 그 스냅샷이 저장된 문서에 남아 공유 보고서의 여는 사람에게 쓴 사람의 행이 간다.
- **마지막 성공 표를 계속 dataset 으로 쓰기.** 문서가 그 dataset 을 읽지 않으므로 갱신이 화면에 닿지 않는다.

## 3. 근거 / Why

보고서의 갱신은 dataset 의 SQL 을 다시 돌리는 것이 전부다. 문서가 dataset 을 읽게 하는 것이 갱신을 화면까지 잇는 가장 짧은 길이고, 가림·공유·기간 정책은 이미 그 길에 있다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md`** — Canvas 초안의 데이터가 끼운 endpoint 다.
- **`mcp_server_forward.md`** I-O8 — 파일은 스스로 갱신되지 않고, 갱신되는 것은 보고서로 저장한 화면뿐이다.
- 동기 읽기(`endpoints[id]`)로 쓴 이전 화면은 묶이면 빈 값을 읽는다 — 다시 쓰면 고쳐진다.
- Canvas 에 연 저장 전 초안은 묶인 endpoint 의 숫자가 비어 보인다. 저장하면 dataset 이 돌아 채워진다.

## 5. 의도된 비대칭 / 예외

- endpoint 의 실행 소스는 dataset 으로 옮기지 않는다 — 보고서 dataset 의 실행 좌표는 다른 보고서처럼 보고서 저장 길이 정한다. endpoint 는 만들 때 그 사람의 기본 소스로 정해지므로 저장 시점에 둘은 같은 소스다. 그 사이에 기본 소스가 바뀌면 갈릴 수 있다.

## Appendix

### Changelog
- **2026-10-23** — 신규 작성.
- **2026-10-25** — 묶인 endpoint 의 행을 걷고 읽기 실패는 빈 값으로(결정 3), dataset 주소를 글자로 싣는다(결정 2).
