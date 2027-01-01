# k3vbn8. `ReQuestion` 도구를 걷고, 배포의 배선은 `AskUserQuestion` 으로 옮긴다 — Decision Record

> Date: 2026-10-22
> 영향 도메인: nl2sql_runtime, mcp_server_forward, suggestion
> 관계: ADR [`q7mfx2`](q7mfx2-agents-ask-the-user-with-one-structured-tool.md) 의 D6 을 **대체한다** — 거기서는 이미 배포된 node 를 위해
>   `ReQuestion` 을 남겼다. 나머지(도구 하나, 글은 늘 함께, 대기는 질의 agent 만)는 그대로다.

## 0. 요약 / TL;DR

`ReQuestion` 도구는 없다. 도구 정의·핸들러·인자·node 별 핸들러 등록이 사라지고, `AskUserQuestion` 의 seed 항목이
`formerNames: [ReQuestion]` 을 달아 기동이 배포의 `ReQuestion` 행을 새 이름으로 바꾸고 모든 node 배선을 옮긴다.

## 1. 맥락 / Context

- q7mfx2 는 `AskUserQuestion` 을 더하면서 `ReQuestion` 을 "이미 배포된 node 가 쓰고 있다" 는 이유로 남겼다. 그 결과 같은 일을 하는 도구가 둘이
  배포에 함께 서고, 모델이 어느 쪽으로 물을지 고르게 된다 — 구조가 있는 쪽을 쓰게 하려고 도구를 늘린 것이 오히려 갈림길을 만들었다.
- 남긴 것의 비용: `Resident` 표시·핸들러·인자·테스트·문서를 두 도구분으로 들고 가고, 질의 agent 의 대기 판정이 두 이름을 본다.
- 이 도구의 옛 사용자는 질의 agent 한 곳이고, seed 가 이름 개명을 옮기는 길(`formerNames`)이 이미 있다.

## 2. 결정 / Decision

- **D1. `ReQuestion` 을 걷는다.** seed manifest·`ToolName`·node 별 핸들러 표·핸들러(`HumanInTheLoopHandler`)·인자(`ReQuestionArgs`)를 지운다.
  대기 판정은 `AskUserQuestion` 하나만 본다.
- **D2. 배포의 배선은 `formerNames` 가 옮긴다.** `AskUserQuestion` 항목의 `formerNames: [ReQuestion]` 으로 기동이 (a) `ReQuestion` 행만 있는
  Universe 는 그 행을 새 이름으로 바꾸고 (b) 두 행이 다 있으면 옛 행을 내리고, 어느 쪽이든 모든 node 의 `toolNameList` 에서
  `ReQuestion` 을 `AskUserQuestion` 으로 바꾼다(둘 다 있으면 하나로 합친다). 운영자가 손으로 할 일은 없다.
- **D3. 감사 규칙도 따라간다.** `tool.ReQuestion`(READ) 규칙은 `tool.AskUserQuestion`(READ) 이다 — 이전 PR 은 이 규칙을 옮기지 않아
  새 도구의 호출이 `OTHER` 로 남았다.
- **D4. 되묻는 글을 따로 들고 다니지 않는다.** 응답의 `reQuestionMessage` 는 `text` 와 `questions` 로 모두 말해지는 값이라 필요 없다 — 대기 응답의
  `text` 가 되묻는 글이고 `questions` 가 그 구조다. state·응답·가림 대상·결과 저장·Agent Test 결과·MCP 의 `AskData` 답에서 이 필드와
  `addReQuestion` 을 걷고, 서 있는 질문(`pendingQuestions`)은 체크포인트에 구조째 남긴다. 도구 응답의 답 필드 `reQuestionAnswer` 는
  `answer` 가 되고, `ReQuestionHistory`·`ReQuestionResponse` 는 `QuestionHistory`·`AskUserQuestionResponse` 다. 쓰는 곳이 없던
  `Interrupt` 합집합과 Agent Test 화면의 `re-question` 이름들도 걷거나 바꾼다.
- **D5. retrieval 질의에는 질문 문장만 합류한다.** 되묻는 글에는 머리글·번호·선택지가 붙는데, 임베딩 질의에는 잡음이다.

## 3. 결과 / Consequences

- 모델 앞의 선택지가 하나로 준다. 배포된 node 의 도구 목록에서 `ReQuestion` 이 `AskUserQuestion` 으로 바뀌어 보인다.
- 기동 전에 `ReQuestion` 으로 멈춰 있던 workflow(대기 수명 10분)를 기동 뒤에 재개하면, 대기 슬롯의 도구 이름이 옛 것이라 사람의 답이 도구 응답
  자리로 들어가지 못하고 `questionAnswer` 보조 경로로 이어진다. 답은 잃지 않지만 같은 질문을 한 번 더 물을 수 있다.
- 옛 이름으로 저장된 trace·기록은 읽는 쪽이 이름을 따지지 않는 한 그대로 읽힌다(`Q/A 이력` 복원은 새 이름만 읽는다).
- **바꾸지 않은 이름**: 이미 끝난 기록이 읽는 값이라 이름을 바꾸면 그 기록을 잃거나 못 읽는 둘 — `NodeSkipReason.RE_QUESTION` 의 wire 값
  `re_question`(끝난 turn 의 실행 기록과 trace 화면의 문구 키), turn 기록의 text store 필드 `reQuestionLog`. 기능에는 이름이 필요 없으니 기록이
  낡을 때 함께 바꾼다.

## 4. 대안 / Alternatives

- **둘 다 남기고 `ReQuestion` 을 비권장으로 표시**: q7mfx2 가 한 선택이다. 갈림길이 남는다.
- **`ReQuestion` 을 `AskUserQuestion` 의 별칭으로 받기**: `ToolName` 에 별칭을 두지 않는 규칙에 어긋나고, 옛 인자(`reQuestionMessage`)를 새 인자로 번역하는 층이 생긴다.

## 5. 미결 / Open

- 모델이 `AskUserQuestion` 으로 도망가는 빈도를 측정하지 않았다(q7mfx2 의 미결과 같다).
