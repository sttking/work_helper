# 28g2id. 결과 파일은 사람에게 로그인 링크로 닿는다 — key 를 쓸 수 없는 MCP 호출자도 건넬 수 있게 — Decision Record

⚠️ **Partially superseded by ADR [7b2n7b](7b2n7b-result-files-are-signed-links-and-report-html-is-assembled-once.md)** (2026-10-18) — §2 결정 1·4 와 버린 접근 (가)·(나): 사람이 여는 링크는 로그인 링크가 아니라 quvi 가 서명한 단명 링크이고, 보고서 HTML 도 같은 링크로 받으며 조립은 server 한 벌이다. `paths`(REST 경로)와 `AskData` 가 링크를 싣는 것(결정 2·3)은 유효하다.

> Date: 2026-10-18
> 영향 도메인: nl2sql_runtime (§4 응답 contract), mcp_server_forward (§8.2 · I-R5b · I-R10 · Open questions)
> 관계: [sy6j5m](sy6j5m-mcp-surface-auth-follows-who-uses-it.md) 결정 4 를 **부분 대체한다** — 결과 파일을 받는 쪽을
>   "key 를 쥔 호출 시스템" 으로만 둔 부분. 파일 도구를 두지 않는다는 결정과 REST 경로는 그대로다.

## 0. 요약 / TL;DR

nl2sql 응답 항목의 `result.downloads` 가 두 자리를 싣는다 — 사람이 브라우저에서 자기 로그인으로 여는 절대 URL
(`links`, web_quvi `/chat/results/{workflowId}/{index}/{csv|xlsx}`)과 호출 시스템이 key 로 부르는 REST 경로(`paths`).
`AskData` 답도 `links` 를 싣는다. 보고서 HTML·PPT 는 보고서 화면 url 에서 받고, server 가 브라우저 없이 만드는 길과
web 계정 없는 사람의 링크는 spec 의 미결로 둔다.

## 1. 맥락 / Context

sy6j5m 은 결과 파일을 REST 경로로만 실었다. 그 경로는 key 로 열린다. MCP 호출자가 model 만 있는 client 이면 model 은
key 를 쓸 수 없으므로 경로를 봐도 파일을 받지 못하고, 사람에게 건넬 것도 없다. 그런 MCP 사용자에게는 결과 파일을 받을
길이 없었다. `AskData` 답에는 그 경로조차 실리지 않았다.

파일은 URL 로 건넨다 — MCP 응답에 파일 자체를 싣는 것은 base64 로 model context 를 채우는 것이라 선택지가 아니다.
남는 질문은 key 없이 사람이 여는 URL 을 무엇으로 여느냐였다.

## 2. 결정 / Decision

1. **사람이 여는 링크는 그 사람의 web 로그인으로 연다.** web_quvi 채팅 화면이 쓰는 내려받기와 같은 처리를 화면
   경로 `/chat/results/{workflowId}/{index}/{csv|xlsx}` 로도 낸다. `/api/` 가 아니므로 로그인 전이면 401 JSON 이 아니라
   로그인을 거쳐 그 링크로 돌아온다. 소유 검사·열람자 가림은 quvi 가 그대로 한다. 보고서 화면 url(`/report/{id}`)이
   이미 같은 방식이다.
2. **`result.downloads` 는 `links{csv, xlsx}`(절대 URL, `quvi.public-base-url` 기준)와 `paths{csv, xlsx}`(REST 경로)를
   함께 싣는다.** 둘 다 사람에게 가는 길이고, 누가 건네는지가 다르다 — key 를 쓸 수 없는 model 은 `links` 를, key 를 쥔
   호출 시스템은 `paths` 로 받은 파일을 건넨다.
3. **`AskData` 답은 `links` 만 싣는다.** 그 답의 독자는 model 이고, `paths` 는 model 에게 쓸모가 없다.
4. **보고서 HTML·PPT 는 보고서 화면 url 에서 받는다.** 그 파일은 화면이 보고서를 실행해 그린 결과에서 나온다. 링크를
   연 사람의 브라우저가 곧 그 렌더러다.

### 버린 접근

**(가) 로그인 없이 열리는 단명 서명 링크.** web 계정이 없는 사람(기본 Universe 의 가상 customer)까지 연다. 그러나
링크가 새면 만료 전까지 누구나 받는다 — 결과 행이 신원 없이 열리는 문이라 정책 결정이 먼저다. spec 의 미결로 둔다.

**(나) server 가 보고서 HTML 을 만든다.** 화면의 HTML 내보내기(차트 library inline·dataset 응답 박기)를 server 로 옮기면
같은 조립이 두 벌이 된다. 그런데 링크를 연 사람에게는 이미 화면이 있어 얻는 것이 없다. PPT 는 server 에 렌더링 엔진이
있어야 하므로 HTML 과 함께 미결로 둔다.

**(다) REST 경로를 브라우저 링크로 바꾼다.** key 를 쥔 호출 시스템이 사람 대신 받는 길이 사라진다.

## 3. 근거 / Why

파일을 받는 쪽은 언제나 사람이다. 사람에게 닿는 길은 호출자가 무엇을 쥐었느냐로 갈린다 — key 를 쥔 시스템은 받아서
건네고, key 를 쓸 수 없는 model 은 링크를 건넨다. 후자에서 링크를 여는 열쇠는 사람 자신의 로그인이어야 한다. key 를
URL 에 싣거나 신원 없는 링크를 만들면 key 를 사람에게 주지 않는다는 사용자 표면의 전제(sy6j5m)가 다른 모양으로 깨진다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md`** — 응답 contract 의 `result.downloads` 가 `links`·`paths` 둘이다.
- **`mcp_server_forward.md`** — §8.2 결과 파일 단락, I-R5b(`AskData` 의 `downloads`), I-R10(보고서 파일은 화면 url),
  Open questions 둘(server 가 보고서 파일을 만드는가, web 계정 없는 사람).
- **배포** — `links` 는 `quvi.public-base-url` 이 web_quvi 의 바깥 주소일 때만 맞다. 사람의 브라우저가 그 주소에 닿아야
  열린다 — 망 구성의 조건이다.
