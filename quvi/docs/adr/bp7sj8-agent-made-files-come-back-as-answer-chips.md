# bp7sj8. agent 가 만든 파일은 답 아래 칩으로 내려간다 — Decision Record

> Date: 2026-10-11
> 영향 도메인: quvibot, tui
> 관계: ADR [k7f2ws](k7f2ws-attachments-live-in-the-session-workspace.md) 의 "남은 것" 중 내려주는 방향. 발단:
>   daquv-core/quvi#1722.

## 0. 요약 / TL;DR

QuviBot agent 는 `WriteFile` 로 session 작업 공간의 `outputs/` 에 글 파일과 xlsx 를 쓴다. 답한 turn 이 끝나면 그
turn 에 만들거나 바꾼 파일이 답 아래 내려받기 칩으로 붙고, 칩은 화면 기록에 남는다. 칩은 자기가 가리키던 그 파일만
내준다.

## 1. 맥락 / Context

- QuviBot 은 코드매핑·gold SQL 처럼 결과를 파일로 돌려줘야 하는 일을 한다. 답은 글 한 덩어리뿐이었고, 우회는 답
  본문의 코드 블록이나 admin 화면의 반출 링크였다 — 둘 다 "이번 대화에서 만든 결과물" 이 아니다.
- q-play 의 대화 agent 는 sandbox 에서 코드를 돌려 아무 형식이나 `outputs/` 에 쓰고, 앱이 turn 전후를 비교해 칩을
  붙인다(q-play `console_chat.md` I41). QuviBot agent 는 quvi JVM 안에서 돌고 코드를 실행하지 않는다 — #1722 의
  결정도 "agent 가 변환 코드를 즉석에서 짜지 않는다" 다. 그래서 쓰는 도구가 따로 있어야 하고, 형식은 고정 모듈이 만들 수
  있는 것으로 닫힌다.
- 파일 본문은 agent 가 tool 인자로 직접 쓰는 글자다 — 크기는 서버 상한보다 모델 출력 한계에서 먼저 걸리고, 수천 행을
  옮겨 적으면 값이 바뀌어도 알 수 없다.

## 2. 결정 / Decision

- **D1. 형식은 글 파일과 xlsx.** 글(csv·tsv·json·md·txt·sql·yaml·xml 등 — 작업 공간의 글 종류 표와 한 벌)은 받은
  글자를 그대로, xlsx 는 표(시트·머리 행·행)를 받아 고정 모듈(POI)이 쓴다. 그림·pdf·docx 는 만들지 않는다
  (김하정 님 결정: 이미지는 필요 없다, xlsx 는 넣는다).
- **D2. xlsx 셀은 글자가 기본, 고른 열만 숫자.** 값을 보고 숫자를 짐작하면 코드의 앞 0 과 긴 계좌번호의 자릿수가
  사라진다(Excel 은 15자리에서 자른다). agent 가 `numberColumns` 로 합계·정렬할 열을 고르고, 그 열에서 숫자로 읽히지
  않는 값은 그 셀만 글자로 둔다. 셀 타입을 JSON 타입으로 받는 안은 버렸다 — 타입 배열(`["string","number"]`)을 받지
  않는 provider 가 있다. csv·tsv 는 BOM 을 앞에 둔다(Windows Excel 이 한글을 깨뜨린다).
- **D3. `outputs/` 에만 쓴다.** 올린 파일과 폴더를 갈라 agent 가 사람의 원본을 덮지 못한다. 같은 이름은 덮어쓴다 —
  agent 는 자기 산출물을 고쳐 쓴다.
- **D4. 칩은 turn 의 전후 비교가 정한다.** 실행 직전의 작업 공간과 답한 뒤의 작업 공간을 비교해 `outputs/` 아래에서
  이름·크기·수정 시각이 달라진 파일이 칩이다(q-play 와 같은 방식 — 작업 공간에는 앞 turn 의 파일도 있다). 답한
  turn 에만 붙는다. 취소·실패 turn 의 파일은 작업 공간에 남아 `ListFiles` 로 보인다.
- **D5. 칩은 그 파일만 내준다.** 칩은 session·이름·크기·수정 시각(ms)을 싣고, 내려받기는 그 넷이 지금 파일과 같을
  때만 바이트를 준다. 같은 이름으로 다시 쓰면 옛 칩은 404 다 — 앞 turn 의 칩이 뒤 turn 이 쓴 내용을 내주지 않게.
  작업 공간은 요청한 사람 아래에서만 찾으므로 남의 session id 도 404 다. 응답은 언제나 내려받기(attachment·nosniff)
  다 — agent 가 쓴 html 이 앱 origin 에서 열리면 로그인 session 에 닿는다.
- **D6. 크기 상한은 올리기와 같은 키.** `quvi.note.max-upload-bytes`(기본 10MB) 하나를 쓴다(김하정 님 결정). 실제로는
  모델 출력 한계가 먼저 걸리므로 안전장치다. 칩 개수 상한은 두지 않는다.
- **D7. 칩은 화면 기록에 남는다.** 답 turn 에 파일 목록이 붙어 session 을 다시 열면 같은 칩이 온다. 파일 자체의 수명은
  작업 공간의 것(마지막 활동 뒤 보존 기간)이라, 지워진 뒤의 칩은 404 다.
- **D8. 도구 카드의 인자도 화면 기록 상한에서 자른다.** `WriteFile` 은 파일 본문이 인자로 온다. 인자 값 하나가 결과와
  같은 상한(8,000자)을 넘으면 그 값만 앞부분과 길이 표식으로 남긴다 — 본문은 작업 공간에 있다. 실행 중 카드는 WS
  프레임 한도에서 같은 방식으로 자른다. 모든 도구에 걸린다.

**버린 접근.**
- *`WriteFile` 이 파일마다 artifact 메시지를 따로 보낸다* — 쓰기가 칩을 정하면 같은 turn 에 두 번 쓴 파일이 칩 둘이
  되고, 칩이 답보다 먼저 와 답 아래 자리를 따로 잡아야 한다. 칩은 답 메시지에 실린다.
- *큰 표는 서버가 조회 결과를 바로 파일로 쓴다* — 모델이 옮겨 적지 않는 길이지만 이번 요구(코드매핑·gold SQL 같은
  작은 결과물)에는 필요 없다. 필요해지면 따로 간다. 그때까지 description 이 "옮겨 적을 수 없을 만큼 많은 행이면
  줄이지 말고 운영자에게 말하라" 고 한다.

## 3. 결과 / Consequences

- QuviBot tool 이 하나 늘었다(`WriteFile`, Resident 아님). `agent_response`·`history_replay` 의 turn 에 `files` 가
  붙었다. web_quvi 에 `GET /quvi-bot/files`(콘솔과 같은 바닥), quvi 에 `GET /internal/quvibot/files` 가 섰다.
- `defaultIn` 은 node 가 처음 만들어질 때의 기본값이라, 이미 있는 배포의 QUVI_BOT node 에는 Pipeline 화면에서
  `WriteFile` 을 붙여야 쓴다 — `ListFiles`·`ReadFile` 과 같다.
- 내려받기는 작업 공간이 있는 인스턴스에서만 된다 — 첨부 스테이징과 같은 sticky 제약이다.
