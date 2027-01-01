# t6pc3m. Test Case 의 비교 설정은 agent 가 제안하고 사람이 적용한다 — Decision Record

> ⚠️ **Partially superseded by ADR [2japkh](2japkh-test-case-variants-are-test-cases-quvibot-drafts-from-the-data.md)** (2026-10-31) — D5 의 "바뀌면 질문 변형에 검토 표시를 붙인다": 질문 변형이 걷혀 붙일 표시가 없다. 나머지는 그대로다.

> ⚠️ **Partially superseded by ADR [`y4hd9k`](y4hd9k-answering-agent-suggests-console-agent-applies.md)** (2026-10-12) — D4(범위는 결과 비교 설정 다섯 칸)와 도구 이름이 대체됐다. 이제 만들기·고치기(질문·Gold SQL 포함)·지우기를 `SuggestAddTestCase`·`SuggestEditTestCase`·`SuggestDeleteTestCase` 로 제안한다. 제안하고 사람이 [Apply] 로 적용한다는 D1·D2·D3 는 그대로다.

> Date: 2026-10-11
> 영향 도메인: quvibot, mcp_server_forward, test_infrastructure
> 관계: `quvibot.md` §5 "interactive confirm 을 두지 않는다" 옆에 version 밖 쓰기의 예외를 둔다. 발단: daquv-core/quvi#1768.

## 0. 요약 / TL;DR

QuviBot 은 Test Case 의 결과 비교 설정(conditionCols·ignoreRowOrder·ignoreColumnOrder·allowExtraColumn·tolerance)을
바꾸지 못한다. `ProposeTestCaseChange` 가 제안하면 콘솔에서는 카드로 서고 사람이 [Apply] 를 눌러야 반영되며, MCP 에서는
사람이 Agent Test 화면에서 따라 할 가이드가 돌아온다.

## 1. 맥락 / Context

- #1768: 판정 확인 → 비교 설정 변경 → 재실행이 한 흐름인데, 가운데의 설정 변경만 대화 밖(콘솔 화면)으로 나가야 했다.
- 그런 도구를 두지 않았던 이유(김하정 님): agent 가 Semantic Layer 를 고치는 대신 판정 조건을 느슨하게 하는 편법을 쓸
  수 있다. Test Case 는 version 밖이라 branch 격리도 없이 바로 반영된다.
- QuviBot 에는 tool 호출을 사람이 승인하게 하는 장치가 없다(§5 가 의도적으로 두지 않았다 — 그 근거는 "main 에
  영향을 주는 도구가 없다" 였고, 이 도구는 그 근거가 덮지 못한다).
- q-play 의 요청 카드(`quartermaster_console.md`): agent 는 카드를 올릴 뿐 아무것도 기록하지 않고, 사람이 카드를 열면
  그때의 실제 값을 다시 읽어 보이고, 사람의 제출만 기록한다. 김하정 님 결정: 이 방식으로, MCP 에도 노출하되 MCP 호출은
  사람에게 줄 설정 가이드로 답한다.

## 2. 결정 / Decision

- **D1. 도구는 제안만 한다.** `ProposeTestCaseChange` 는 바뀌는 칸만 담은 제안(지금 값 → 바꿀 값)과 사유를 돌려준다.
  사유는 필수다 — 사람이 적용을 정하는 근거다. 이미 그 값이면 제안하지 않는다.
- **D2. 콘솔에서는 카드, 쓰기는 [Apply].** 결과가 제안 카드로 펼쳐져 서고, [Apply] 는 누른 순간의 지금 값을 다시 읽어
  (카드의 "Now" 는 제안 당시 값이다) 바뀌는 칸만 확인받은 뒤 그 사람으로 부분 변경을 부른다. 다시 연 기록의 카드도
  같은 길이라 이미 적용된 제안은 "바꿀 것 없음" 이 된다. agent 는 적용 여부를 모른다 — 사람이 말한 뒤 다시 돌린다.
- **D3. MCP 에서는 가이드.** 같은 도구가 MCP 표면에서 불리면(호출이 그 표면에서 왔다는 표시를 state 에 싣는다) 아무것도
  쓰지 않고 Agent Test 화면 링크(그 케이스만 걸러 보이는 주소, `QUVI_PUBLIC_BASE_URL` 기준)와 화면의 칸 이름 그대로의
  순서를 돌려준다. 결과와 tool 설명이 "바뀌지 않았다 — 바뀌었다고 말하지 말라" 를 적는다.
- **D4. 범위는 결과 비교 설정 다섯 칸.** 질문·Gold SQL·대체 Gold·성능 임계값·도구 상한은 넣지 않는다 — #1768 에서
  막힌 것은 비교 설정이고, 질문·Gold 는 정답 자체라 같은 편법의 폭이 더 크다.
- **D5. 쓰기는 부분 변경 API 하나.** 기존 Test Case 편집은 전체 덮어쓰기라 카드가 쓰면 다른 칸을 잃을 위험이 있다.
  `POST /api/test/sql/test-cases/{id}/comparison` 은 넘긴 칸만 바꾸고, 바뀌면 질문 변형에 검토 표시를 붙인다(전체 편집과
  같은 판정). 읽기 `GET …/comparison` 이 [Apply] 의 다시 읽기다.

**버린 접근.**
- *도구가 바로 쓰고 tool 호출 앞에 승인 대화를 둔다* — 차단 대화는 turn 을 붙잡고, MCP 에는 그 대화를 띄울 화면이 없다.
  쓰기의 주인을 사람으로 두면 두 channel 이 같은 규칙이 된다.
- *GetTestStatus 의 include 에 비교 설정을 싣고 쓰기 도구를 따로* — 쓰기 도구가 생기는 순간 편법이 열린다.
- *MCP 표면에는 두지 않는다* — #1768 이 바로 MCP 에서 막힌 건이다. 가이드만 주면 쓰기 없이 흐름이 링크 한 번으로 이어진다.

## 3. 결과 / Consequences

- QuviBot tool 이 하나 늘었다(`ProposeTestCaseChange`, Resident 아님). 이미 있는 배포의 QUVI_BOT node 에는 Pipeline
  화면에서 붙여야 쓴다.
- 콘솔이 customer 바닥으로 열린 배포(사용자 화면이 없는 배포)에서도 [Apply] 는 admin 이상만 된다 — Test Case API 의 바닥이다.
