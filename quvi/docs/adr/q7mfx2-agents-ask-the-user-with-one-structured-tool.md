# q7mfx2. agent 는 사람에게 `AskUserQuestion` 하나로 묻는다 — 선택지는 구조로 싣고 글은 늘 함께 간다 — Decision Record

> ⚠️ **Partially superseded by ADR [`k3vbn8`](k3vbn8-the-requestion-tool-is-retired-and-its-wiring-moves-to-askuserquestion.md)** (2026-10-22) — D6(`ReQuestion` 은 기본 배선에서만 빠지고 배포된 node 와 도구는 그대로다)는 `ReQuestion` 도구를 걷고 배포의 배선을 `AskUserQuestion` 으로 옮기는 것으로 대체됐다. 나머지는 그대로다.

> Date: 2026-10-22
> 영향 도메인: nl2sql_runtime, quvibot, mcp_server_forward, web_quvi(chat·QuviBot 콘솔·Agent Test 화면)
> 관계: `ReQuestion`(문장 하나)의 후속이다. `ReQuestion` 의 대기·재개(`INPUT_REQUIRED`, `workflowId`)는 그대로 쓴다.
>   `quvibot.md` 의 "되물음 신호의 종류를 이름 붙여 더한다" 미결을 한 갈래로 닫는다(확인·선택·자유 입력 가운데 선택·자유 입력).

## 0. 요약 / TL;DR

질의 agent(SQL_AGENT)·orchestrator·운영자 agent(QuviBot)가 같은 도구 `AskUserQuestion` 으로 사람에게 묻는다. 인자는 질문 1~4개와
질문마다 선택지 2~4개(생략하면 열린 질문)·`multiSelect` 다. 응답은 질문을 푼 **글**(`text`)을 늘 싣고
구조(`questions`)를 더한다 — 구조를 그리는 화면(chat·QuviBot 콘솔·Agent Test)은 선택지를 세우고, 못 그리는 쪽은 글로 묻는다.
사람의 답은 어느 화면에서든 **글 하나**로 돌아온다. 카드는 세 화면이 같은 파일 하나를 쓴다.

## 1. 맥락 / Context

- `ReQuestion` 은 문장 하나(`reQuestionMessage`)였다. 선택지가 없어 사람은 자유 문장으로 답하고, 모델은 그 답을 해석해야 한다.
- 되물음이 질의 agent 에만 있었다. orchestrator 는 대기로 끝나지 않고 되물을 일을 답 안에서 묻는데 구조 없이 글로만 물었고,
  QuviBot 에는 사람에게 묻는 도구가 없었다(콘솔의 picker 는 slash command 만 쓴다).
- 화면은 셋이 각자 되물음을 다룬다: chat 은 글 말풍선(서버가 보내는 `interrupt` 를 읽지 않는다), QuviBot 콘솔은 slash 용 picker,
  Agent Test 는 자유 입력 칸 하나.
- 약한 모델은 조사를 이어 가는 대신 `ReQuestion` 으로 도망친다는 관찰이 있다. 이 ADR 은 그 측정을 하지 않았다 — 아래 미결.

## 2. 결정 / Decision

- **D1. 도구는 하나다.** `AskUserQuestion` 이 SQL_AGENT·ORCHESTRATOR·QUVI_BOT 세 node 의 기본 배선에 선다. 질문 1~4, 선택지 2~4,
  `multiSelect`, `header`(12자 이내). 선택지에 "기타" 를 두지 않는다 — 사람은 늘 직접 쓸 수 있다. 선택지가 없으면 열린 질문이다.
  SQL_AGENT 에서만 Resident 이고 나머지는 Deferred 다.
- **D2. 글은 늘 함께 간다.** 서버는 구조를 푼 글을 `text`(대기 응답·orchestrator·QuviBot의 답 본문)에 싣고,
  구조는 additive 필드 `questions` 로 더한다. 구조를 모르는 소비자(MCP·외부 client·옛 화면)는 지금처럼 글로 묻는다.
- **D3. 사람의 답은 글 하나다.** 고른 선택지의 label(여럿이면 쉼표로 이은 것) 또는 직접 쓴 말. 질문이 여럿이면 줄마다 `머리글: 답`.
  서버는 이것을 사람이 친 말과 구별하지 않는다.
- **D4. 대기는 질의 agent 만 한다.** 질의 agent 는 기존 `INPUT_REQUIRED`·`workflowId` 재개에 올라탄다(대기 응답의 JSON 이 같아야
  재개가 대기 슬롯을 찾는다). orchestrator 와 QuviBot 은 대기 상태를 만들지 않는다 — 질문이 그 turn 의 답이고(`COMPLETED`), 같은
  회차에 다른 도구를 불렀어도 루프는 거기서 끝난다. 사람의 선택은 다음 발화로 와서 새 turn 이 된다.
- **D5. 구조도 글과 같이 가려진다.** 민감 컬럼의 값이 선택지에 오르면 글만 가리고 구조가 원값을 실어 나르는 출구가 된다. 사람에게 나가는
  사본의 `questions` 는 본문과 같은 가림을 지난다.
- **D6. 기본 배선이 바뀐다.** `ReQuestion` 은 기본 배선에서 빠지고 `AskUserQuestion` 이 그 자리를 잇는다. 이미 배포된 node 의 배선과
  `ReQuestion` 도구 자체는 그대로다(운영자가 Pipeline 화면에서 되돌릴 수 있다). MCP 데이터 표면의 도구 목록에는 나가지 않는다 —
  `AskData` 의 답에 `questions` 가 실릴 뿐이다.
- **D7. 카드는 한 벌이다.** `shared-js/ask-question.js`·`shared-css/ask-question.css` 를 chat part 와 admin part 가 함께 쓴다.
  하나만 고르는 질문 하나는 고르는 순간 보내고, 그 밖에는 [답변 보내기] 를 둔다. 카드를 거치지 않고 친 말은 열린 카드를 잠근다.
- **D8. 구조는 저장하지 않는다.** 다시 연 대화에는 글만 남는다.

## 3. 결과 / Consequences

- 사람은 자유 문장 대신 선택지를 누를 수 있고, 모델은 `label` 로 돌아온 답을 읽는다.
- 질의 agent 가 같은 turn 에서 기록하는 Q/A 이력(`ReQuestionHistory`)은 두 도구를 한 줄로 합친다.
- 한 번에 최대 4개 질문이라 모델이 질문을 모아 묻도록 유도하지만, 모델이 어기면 서버는 거절 사유와 함께 되돌려 보낸다.

## 4. 대안 / Alternatives

- **전용 답 도구(`ReplyDataAgent`)**: 답에 `workflowId` 를 필수로 만들 수 있으나 `AskData` 와 같은 일의 길이 둘이 된다.
- **QuviBot 의 picker 를 에이전트 도구에서 재사용**: 턴 안에서 서버가 사람의 답을 기다리는 길이다. 콘솔 연결이 있는 channel 에서만 되고,
  chat·MCP 에서는 성립하지 않아 같은 도구가 channel 마다 다르게 동작한다.
- **orchestrator 도 대기로 끝내기**: 다음 발화가 orchestrator 를 거치지 않는 재개 경로로 가 버린다(`Orchestrator` 가 이미 피하는 모양).

## 5. 미결 / Open

- 로컬 모델에서 `ReQuestion` 이 조사 포기의 탈출구가 된다는 관찰이 이 서버의 eval 에서도 나는지, `AskUserQuestion` 으로 바꾼 뒤
  달라지는지 — `RunTest` 로 전후를 견주지 않았다.
- 구조의 영속(다시 연 대화에서 아직 답하지 않은 카드를 되살리기).
- 콘솔(TUI) 클라이언트가 `questions` 로 picker 를 세우는 것 — 지금은 글만 보인다.
- 무인 실행(예약된 일)에서는 이 도구를 빼야 한다. 그 실행 형태가 생길 때 정한다.
