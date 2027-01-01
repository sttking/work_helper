# k3qv7p. QuviBot console 은 터미널 은유를 버리고 chat 화면의 모양을 따른다 — Decision Record

> Date: 2026-10-09
> 영향 도메인: tui, quvibot
> 관계: `tui.md` §1 의 "Claude Code style agent 와의 대화" 는 그대로다 — 바뀌는 것은 대화의 *모양* 이지 대화가
>   기본이라는 결정(I6)이 아니다. 발단: daquv-core/quvi#1723.

## 0. 요약 / TL;DR

web-quvi 의 QuviBot console 은 터미널을 흉내 내지 않는다. 본문은 비례 글꼴이고 모노는 코드·tool 줄·workflowId 에만
쓴다. 사용자 말과 agent 답은 말풍선이고, tool 호출은 상태 점이 있는 한 줄로 접혀 펼치면 인자와 결과가 보인다.
작성기는 여러 줄을 받는다. 색은 토큰에서 온다. 화면의 말은 그대로 영어다([0140](0140-admin-console-is-english-and-terms-are-not-translated.md)).

## 1. 맥락 / Context

- console 은 처음부터 "terminal-inspired" 였다 — 13px 모노스페이스, prompt 기호로 구분한 사용자 줄, JSON 인자 전문을
  펼치는 tool 줄, `Done (1.2s)` 줄. native TUI 와 같은 wire 를 쓰는 화면이라 같은 모양이 자연스러웠다.
- 운영자 다수가 그 화면을 불편해했고, 그래서 quvibot MCP 를 q-play chat 에 붙여 쓴다. air-gap 배포에는 그 우회가
  없다 — web-quvi 화면이 유일한 문이다(#1723).
- q-play chat 과 web-quvi 의 UI convention 은 크게 다르지 않다. 토큰의 역할이 같고 이름만 다르다. 차이는 모양의
  선택이었다 — 글꼴, 풍선, tool 접기, 작성기, hex 로 박힌 색.

## 2. 결정 / Decision

- **D1. 본문은 비례 글꼴, 모노는 기록에만.** 사람이 읽는 말(답·사용자 말·안내)은 비례 글꼴이다. 모노는 코드 블록,
  tool 호출 줄(이름·요약), workflowId, context 게이지처럼 *복사하거나 대조하는 값* 에만 쓴다.
- **D2. 말풍선.** 사용자 말은 오른쪽, agent 답은 왼쪽 풍선이다. slash 결과와 안내는 풍선 없이 줄로 남는다 — 대화가
  아니라 콘솔 출력이다. 들어오는 항목은 같은 짧은 진입 동작을 쓴다.
- **D3. tool 은 접힌 한 줄.** 머리줄에 상태 점(돌고 있음·끝남·실패), tool 이름, 요약, chevron. 인자 JSON 과 결과는
  펼쳤을 때만이다. 공유 renderer 는 entry 에 상태만 적고(`data-state`), 모양은 console 의 stylesheet 가 scoped 로
  덮는다 — agent-test 화면은 그대로다.
- **D4. 작성기는 여러 줄.** Enter 는 보내기, Shift+Enter 는 줄바꿈, 내용만큼 자라고 상한에서 스크롤한다. slash
  자동완성의 ghost 는 공백으로 미는 대신 입력 폭을 잰다 — 비례 글꼴에서 공백은 폭이 다르다.
- **D5. 색은 토큰이다.** 초록·빨강·주황을 포함해 hex 를 stylesheet 에 박지 않는다. ANSI escape 색(native TUI 출력이
  실려 올 때)만 이름이 곧 뜻이라 그대로 둔다.
- **D6. 화면의 말은 영어다.** 0140 의 결정을 건드리지 않는다. 사이드바·복사 버튼·안내문 모두 영어다.

**버린 접근.**
- *q-play 의 React 컴포넌트를 가져온다* — web_quvi 는 Thymeleaf 와 순수 JS 다. 가져오는 것은 CSS·DOM 구조·동작
  규칙이고 코드가 아니다. 두 리포가 같은 컴포넌트를 공유할 길도 없다(air-gap 반출 단위가 다르다).
- *공유 tool renderer 를 통째로 다시 그린다* — agent-test 가 같은 모듈을 쓴다. 상태 하나를 적고 console 에서만 모양을
  덮는 쪽이 두 화면을 갈라놓지 않는다.
- *터미널 모양을 두고 디테일만 다듬는다* — 불편의 원인이 모노스페이스 본문과 줄 쌓기 자체라, 디테일로는 체감이 바뀌지
  않는다.

## 3. 결과 / Consequences

- `web_quvi` 의 `pages/quvibot.css` 가 chat 모양의 정본이다. Note 화면의 Alchemist 패널은 같은 fragment 를 쓰므로 같이
  바뀐다.
- session 사이드바(#1724)와 파일 올리기·내려받기(#1722)는 이 모양 위에 얹힌다.
- 남은 것: 긴 붙여넣기 접기, 결과 파일 칩, mermaid. 각각 따로 간다.
