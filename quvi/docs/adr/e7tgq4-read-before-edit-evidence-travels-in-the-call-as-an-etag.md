# e7tgq4. read-before-edit 의 증거는 server 의 읽은 기록이 아니라 호출이 싣는 etag 다 — Decision Record

> Date: 2026-10-09
> 영향 도메인: quvibot, mcp_server_forward, analytic_layer, agent_custom_context, semantic_layer
> 관계: [0051](0051-mcp-session-to-explicit-state-handle.md) §2-6 "read-set 은 세션과 함께 죽게 둔다" 를
>   **대체한다** — read-set 자체를 없앤다. 0051 의 나머지(branch 는 채널 포인터, 사람용 `branch` prompt)는 그대로다.
>   web 큐비봇이 대화 history 에서 읽은 기록을 재구성하던 장치(2026-06 도입)도 함께 걷는다. 발단: daquv-core/quvi#1719.
>
> ⚠️ **Superseded by [r5wqbn](r5wqbn-edits-identify-by-name-without-an-etag.md) (2026-10-16).** 결정 전체가 더 이상 유효하지
> 않다 — 수정·삭제 도구는 etag 를 받지 않고 대상을 이름으로 짚는다. 걷은 read-set 도 되살리지 않는다. 이 문서는 그 판단이
> 왜 그때 정당했는지의 기록으로 남긴다.

## 0. 요약 / TL;DR

조회 도구(GetTableSchema·GetContext·GetAnalysisContext)가 항목마다 **현재 값의 지문(`etag`)** 을 싣고, 수정·삭제
도구는 그 값을 받아 지금 값과 견준다. 없으면 어느 조회가 값을 주는지 안내하며 거부하고, 다르면 "읽은 뒤 바뀌었다"
로 거부한다. server 는 누가 무엇을 읽었는지 기억하지 않는다. 성공한 수정·추가 응답은 방금 쓴 값의 etag 를 실어
이어지는 편집이 재조회 없이 통과한다. MCP dispatch 는 `etag` 가 빈 write 를 fork 보다 먼저 끊는다.

## 1. 맥락 / Context

- **read-before-edit** 는 agent 가 현재 값을 보지 않고 추측한 신원으로 고치는 것(blind-edit)을 막는 gate 다.
  증거를 어디에 두느냐가 두 갈래였다 — web 큐비봇은 turn 마다 새 state 라 대화 history 의 조회 출력에서 읽은
  기록을 **재구성**했고, MCP 는 session 메모리의 **read-set** 에 누적했다(0051 §2-6: 잃어도 재조회를 강요할
  뿐인 안전 실패라 session 에 둔다).
- **전제가 깨졌다.** q-play 의 Claude Code client 는 몇 분마다 MCP session 을 새로 연다(한 대화에서 15분에
  17회). 그때마다 read-set 이 비어 앞 turn 에 읽은 expression 의 편집이 `PRECONDITION_NOT_MET` 으로 거부됐고,
  테이블 41개를 다시 읽는 비용이 약 35만 자였다. "안전 실패" 는 맞지만 비용이 가정과 달랐다.
- **같은 그릇에 더 큰 구멍이 있었다.** read-set 은 "읽었나" 만 보고 "읽은 뒤 바뀌었나" 는 보지 않는다. admin
  계정 하나를 여럿이 쓰고 한 사람이 session 여럿을 여는 것이 보통의 작업 형상인데, session A 가 description 을
  고친 뒤 session B 가 옛 값 기준으로 보낸 편집은 — expr 이 그대로라 — gate 를 통과해 A 의 수정을 말없이
  덮어썼다. web 큐비봇 탭 둘에서도 같았다.
- **거부된 write 가 branch 를 만들었다.** MCP 는 main pin session 의 write 를 dispatch 전에 fork 하고 gate 는
  핸들러 안에서 돌아, 거부된 호출이 빈 `mcp-…` branch 를 남겼다.

## 2. 결정 / Decision

1. **증거는 호출 안에 있다.** 조회 응답의 expression·join·context 항목·Analysis Context 마다 `etag` 를 싣고,
   Edit·Delete 여덟 도구(expression·join·context·Analysis Context 의 수정·삭제)는 `etag` 를 **필수 인자**로 받는다.
   삭제에도 요구한다 — 읽은 뒤 바뀐 것을 모르고 지우는 것도 같은 유실이다.
2. **etag 는 내용만으로 정한다.** expression·join 은 kind·정규형 expr·description, context 는 축·이름·한정자
   (prompt 의 description, custom 의 소유자)·본문(·tool 의 description), Analysis Context 는 이름·설명·anchor·
   measures·axes 전부. version·시각은 넣지 않는다 — main 에서 읽고 fork 된 branch 에 쓰는 첫 편집이 통과해야
   하고, 같은 내용이면 어느 branch 에서 읽었든 blind-edit 이 아니다. 12자 hex(SHA-256 앞부분).
3. **server 의 읽은 기록을 없앤다.** QuviBot state 의 read-set, MCP branch 전환의 read-set clear, web 큐비봇의
   history 재구성 장치를 모두 걷는다.
4. **거부는 안내다.** `etag` 가 비면 "어느 조회가 값을 주는지, context 에 그 출력이 없으면 다시 읽으라" 를,
   다르면 "읽은 뒤 바뀌었거나 다른 항목의 값이다, 다시 읽고 그 etag 를 쓰라" 를 돌려준다. 성공한 수정·추가
   응답은 방금 쓴 값의 etag 를 싣는다.
5. **MCP dispatch 는 `etag` 가 빈 write 를 fork 보다 먼저 끊는다.** 값 비교(stale)는 대상을 찾는 핸들러의
   몫이라 dispatch 에서 하지 않는다 — 그 경우의 빈 fork 는 남지만 드물고 빈 branch 는 무해하다.

버린 것:
- **read-set 을 session 밖(채널 포인터처럼 text_store)에 두기.** 공유 계정이면 동료가 읽은 것이 내 gate 를
  통과시키고, client context 가 비워져도 증거가 남아 web 재구성 장치가 피한 구멍("조회 출력이 context 에
  없는데 편집이 통과")이 다시 열린다.
- **read-set 과 etag 를 함께 두는 과도기.** 두 길이 있으면 web 과 MCP 의 거동이 다시 갈리고, read-set 의
  lost-update 구멍이 그대로 남는다.

## 3. 근거 / Why

- 0051 §2-6 의 판별자("잃었을 때 어느 쪽으로 실패하는가")는 지금도 맞다. 틀린 것은 그 뒤의 "그래서 session
  에 둔다" 였다 — 증거가 **호출 안에** 있으면 잃을 것 자체가 없고, 실패 방향을 따질 필요가 없다.
- HTTP 의 `ETag`/`If-Match` 와 같은 모양이다(optimistic concurrency). agent 도구에 이 모양이 맞는 이유는 증거가
  agent 의 context 에 있을 때만 옮겨 적을 수 있다는 점이다 — web 재구성 장치가 "mark 존재 ⟺ 그 출력이 context
  에 있음" 으로 보장하던 것을 구조로 얻는다.
- 내용 기반이라야 main→fork 첫 편집과 "같은 내용의 다른 branch" 가 자연히 통과한다. version 을 넣으면 MCP 의
  main pin 흐름(main 을 읽고 첫 write 에 fork)이 매번 재조회를 요구한다.

## 4. 함의 / Consequences

- **`quvibot.md`** — §4(1) read-before-edit invariant 를 etag 로 다시 쓴다. I11(호출 시점 branch 읽기)의 이유
  문장을 etag 기준으로 고친다.
- **`mcp_server_forward.md`** — I4 에서 read-set 을 걷고 session 이 드는 것을 신원·branch pin 으로 좁힌다.
  `branch` prompt 전환의 read-set clear 를 없애고, tools/call 의 "etag 가 비면 fork 전에 거부" 를 적는다.
  REPORT 표면의 read-before-edit 증거(draftId 별 읽은 path)는 이 결정의 대상이 아니다 — 그대로 session 에 산다.
- **`analytic_layer.md`** — 수정·삭제는 상세 조회의 etag 를 받는다. etag 재료는 정의 전부다.
- **`agent_custom_context.md`** — "읽지 않은 custom context 는 고칠 수도 지울 수도 없다" 의 뜻이 etag 로 바뀐다.
  문장은 그대로 맞다.
- **seed** — Edit·Delete 여덟 도구의 schema 에 `etag` 필수 인자, 조회 셋의 설명에 etag 안내, quvi_bot system
  prompt 의 편집 절차.
- **기존 배포** — tool 의 description·parameters 는 제품 소유라 기동이 맞춘다. 배포된 custom memory/skill 이
  옛 절차("읽은 뒤 편집")를 적어 뒀다면 그대로 맞고, etag 를 모르는 지시는 도구의 거부 안내가 메운다.

## 5. 의도된 비대칭 / 예외

- **element(column/table) 편집은 그대로 gate 가 없다** — 신원이 이름이라 추측 편집 위험이 다르다(`quvibot.md`).
- **MCP dispatch 의 fork-전 검사는 "비었나" 만 본다.** 낡은 etag 는 핸들러까지 가서 거부되고 그때는 fork 가
  이미 일어났다 — 대상을 찾는 일을 dispatch 에 복제하지 않는 값이 빈 branch 하나보다 크다.
- **REPORT 표면(`/mcp/report`)의 read-before-edit 증거는 session 에 남는다** — 초안은 text_store 에 살고 증거만
  session 에 두는 그 표면의 가르기는 이 결정과 무관하다.

## Appendix

### Changelog
- **2026-10-16** — [r5wqbn](r5wqbn-edits-identify-by-name-without-an-etag.md) 로 대체됨. expression·join 의 신원이
  name 이 되고 SL version 이 편집 표면 대부분을 덮으면서 gate 가 막던 두 위험이 다른 자리에서 닫혔다.
- **2026-10-09** — 신규 작성. daquv-core/quvi#1719 (MCP 재접속마다 편집 거부) 를 계기로, read-set 보관을 etag
  로 대체. 구현·spec 개정·테스트 착지.
