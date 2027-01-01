# k3m7pz. Orchestrator 가 서는 배포는 chat 입력이 하나다 — 수정 상태를 사람이 켜지 않고, 고치는 일은 화면이 한다 — Decision Record

⚠️ **Partially superseded by ADR [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)** (2026-10-23) — 결정 6(Orchestrator 를 쓰지 않는 배포는 수정 버튼·수정 상태·I6 이 그대로 선다): 어느 배포에도 수정 상태가 없다. Orchestrator 가 없는 배포는 보고서를 만들거나 고치지 못한다.

⚠️ **결정 2(화면이 열어 둔 보고서를 prompt 에 싣는다)·결정 3(`RefineOpenReport`)은 ADR [v3c8nq](v3c8nq-orchestrator-opens-and-loads-the-canvas-by-tool-not-by-prompt.md) (2026-10-22)가 대체한다** — 열린 것은 prompt 가 아니라 `LoadFromCanvas` 로 가져오고, 화면에는 `OpenInCanvas` 로 연다. 결정 1(입력이 하나다)은 유효하다.

> Date: 2026-10-22
> 영향 도메인: chat_workspace · nl2sql_runtime · mcp_server_forward · pipeline
> 관계: [chat_workspace I6](../spec/chat_workspace.md)("보고서 수정은 편집 상태에서만 일어난다 — 발화에서 수정을 추론하지 않는다")를 **Orchestrator 가 서는 배포에 한해 뒤집는다.** [d5wk9v](d5wk9v-orchestrator-is-a-client-of-the-data-and-report-surfaces.md) 의 §5 "저장한 보고서는 화면에 자동으로 열리지 않는다" 를 **닫는다.**

## 1. 맥락 / Context

chat 화면에는 입력이 향하는 곳을 가르는 스위치가 있었다 — 보고서 화면의 「보고서 수정」. 켜면 입력이 열린 보고서의 수정으로 가고, 끄면 데이터 질의로 간다. 사용자는 데이터를 묻다가 보고서를 고치려면 켜고, 다시 물으려면 꺼야 했다. 이 전환이 불편하다는 요구가 이 결정의 출발이다.

스위치가 있었던 이유는 I6 이 적었다 — 질의를 수정으로 잘못 읽으면 문서가 바뀌고, 수정을 질의로 잘못 읽으면 쓰지 않을 결과가 하나 생길 뿐이다. 그래서 사람이 말하게 했다. Orchestrator 가 서는 배포에서는 질의·새 보고서·열린 보고서 수정을 한 agent 가 가를 수 있다(d5wk9v 가 보고서 표면을 붙였다). 가를 근거인 "지금 화면에 무엇이 열려 있는가" 를 agent 가 모르던 것이 남은 틈이다.

## 2. 결정 / Decision

1. **Orchestrator 가 서는 배포에서는 입력이 하나다.** 화면은 「보고서 수정」 버튼과 수정 상태(배너·입력창 문구 교체·「고치기」 버튼)를 사람에게 내지 않는다. 입력은 늘 질문으로 가고, 질의인지 새 보고서인지 열린 보고서 수정인지는 Orchestrator 가 가른다. 서는 조건은 Orchestrator 의 게이트와 같다(node 를 켠 배포 ∧ MCP 서버 ∧ 등록된 사용자) — `GET /chat/ui-policy` 가 자리가 아닌 키 `orchestrator` 로 알린다.
2. **화면이 열어 둔 보고서를 질문에 얹는다.** `screenReport` = 제목·`reportId`(저장된 것이면)·수정 가능 여부. WS 는 요청 필드로, REST 는 `X-Quvi-Screen-Report` header(URL 인코딩한 JSON)로 간다. 화면이 말하는 값이라 서버는 권한을 정하는 데 쓰지 않고 prompt 에 글로만 싣는다(제목은 줄바꿈을 걷고 120자로 자른다, 지시가 아니라 이름으로만 싣는다).
3. **열린 보고서를 고치는 일은 화면이 한다.** Orchestrator 의 `RefineOpenReport` 는 보고서를 바꾸지 않고 수정 지시를 답의 `screenAction`(`{type: REFINE, instruction}`)에 실을 뿐이다. 화면이 그 지시를 자기 수정 길(`Refine.submit`)에 넣는다 — 저장 전 내용·되돌리기·진행 표시가 모두 거기 있다. 도구는 열린 보고서가 있고 고칠 수 있을 때만 모델에게 보인다.
4. **저장한 보고서는 화면이 연다.** `SaveReport` 가 성공하면 답의 `screenAction`(`{type: OPEN_REPORT, reportId}`)이 되고, 화면이 고정 자리에 연다(저장 안 한 보고서를 덮을 때의 확인은 그대로).
5. **한 답에 화면에 시킬 일은 하나다.** 먼저 정한 것이 이긴다. 화면은 한 번만 한다(같은 답을 다시 보이는 길이 또 지나므로).
6. **Orchestrator 를 쓰지 않는 배포는 종전 그대로다.** 수정 버튼도 수정 상태도 I6 도 그대로 선다.

### 버린 접근

- **서버가 열린 보고서를 직접 고치기.** 열린 보고서의 저장 전 내용과 되돌리기는 브라우저가 쥐고 있다. 서버가 같은 일을 하려면 그 상태를 서버로 올려야 하고, 보고서 표면의 `EditFile` 은 `AddDataset`→`SaveReport` 로 이어지는 별도 초안 위에서 도는 도구다.
- **화면이 발화를 분류해 두 길로 보내기.** 질의·수정을 가르는 일은 이미 대화를 이해하는 Orchestrator 의 몫이고, 화면에 두 번째 분류기를 두면 판정이 두 벌이 된다.
- **버튼은 걷고 수정 상태 코드는 그대로 두기.** 요소 선택·우클릭 메뉴·단축키가 수정 상태를 켜므로, 버튼만 걷으면 사람이 모르는 새 입력이 수정으로 가 버린다. 이 배포에서는 수정 상태가 켜지지 않게 막았다.

## 3. 근거 / Why

사람이 스위치를 눌러 알려 주던 정보("지금 하려는 것이 수정인가")를, 스위치가 아니라 화면 상태(열린 보고서)와 발화를 함께 본 agent 가 가른다. 고치는 일을 화면에 남긴 것은 그 일의 상태(저장 전 내용·되돌리기)가 화면에 있기 때문이다.

## 4. 함의 / Consequences

- **`chat_workspace.md` I6** — Orchestrator 가 서는 배포에는 편집 상태가 없다.
- **`nl2sql_runtime.md` I18** — 열린 보고서·`RefineOpenReport`·`screenAction`.
- **`mcp_server_forward.md` §8c** — 저장한 보고서를 화면이 연다.
- **요소 선택(「수정 요소 선택」·우클릭 「이 요소 수정」)은 이 배포에서 빠진다.** 고른 요소가 수정 지시의 대상이 되는 길은 수정 상태 위에 있었다. 질문에 얹는 대상 칩으로 되살리는 일은 후속이다 → ADR [p4t8rw](p4t8rw-a-picked-report-element-rides-the-question-as-a-data-qid-chip.md) 가 우클릭 「이 부분 고치기」로 되살렸다.
- **서버는 적용 결과를 모른다.** `RefineOpenReport` 의 답은 "화면에 넘겼다" 까지만 말한다. 화면이 적용하지 못하는 경우(바닥이 바쁨·다른 대화에서 끝난 답·열린 보고서가 사라짐)는 화면이 알린다.

## 5. 의도된 비대칭 / 예외

- **오분류의 비용이 비대칭이라는 I6 의 근거는 이 배포에서도 남는다.** 질의를 수정으로 잘못 읽으면 문서가 바뀐다. 완화는 화면의 되돌리기(수정 한 번이 되돌리기 한 단위)이고, 없애지는 못한다. 이 결정은 그 위험을 사용자가 스위치를 누르는 불편과 맞바꾼 것이다.
- **되물음에 답하는 입력에는 열린 보고서를 싣지 않는다** — 그 turn 은 Orchestrator 가 서지 않는다.
