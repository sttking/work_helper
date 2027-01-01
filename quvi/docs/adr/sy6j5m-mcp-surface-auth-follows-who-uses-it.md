# sy6j5m. MCP 표면의 인증은 누가 쓰는 표면인가를 따른다 — 보고서 저작도 위임 인증, 결과 파일은 응답의 경로 — Decision Record

⚠️ **Partially superseded by ADR [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md)** (2026-10-20) — §2 결정 1·3: 사용자 표면도 사람이 동의한 access token 으로 신원을 세우고 session 에 pin 한다. 위임 인증(api key + `X-Quvi-User-Id`)은 MCP 에서 받지 않는다.

⚠️ **Partially superseded by ADR [28g2id](28g2id-result-files-reach-a-person-as-a-sign-in-link.md)** (2026-10-18) — §2 결정 4 의 "파일은 호출 시스템이 받아 건넨다": `result.downloads` 는 사람이 자기 로그인으로 여는 링크(`links`)와 REST 경로(`paths`)를 함께 싣는다. 파일 도구를 두지 않는다는 결정은 유효하다.

> Date: 2026-10-18
> 영향 도메인: mcp_server_forward (표면 축 둘 · I5b · I8 · I10 · §8 · §8a), auth_and_roles (§2 MCP channel · §4 표 · role floor), nl2sql_runtime (§4 응답 contract)
> 관계: [ah9nf5](ah9nf5-mcp-report-surface-lets-the-outside-agent-author.md) 의 인증 결정(§2 결정 1 의 "상류 인증자 없음(2-layer)", 결정 2 의 `operatorOnly` 축, 버린 접근 (나))을 **대체한다**. 위임 인증 자체는 [0158](0158-data-plane-is-the-nl2sql-wire-over-mcp.md) 의 것을 그대로 쓴다.

## 0. 요약 / TL;DR

MCP 표면의 인증 갈래는 그 표면을 누가 쓰는가를 따른다. 운영자 표면(BOT·ALCHEMIST)은 2-layer·신원 pin·admin floor,
사용자 표면(NL2SQL·REPORT)은 api key + 매 호출 `X-Quvi-User-Id` 의 위임 인증과 customer floor 다. REPORT 를 사용자
표면으로 옮기고, 그 축과 늘 같은 값이 되는 `operatorOnly` 축은 없앤다. nl2sql 응답 항목에는 행 전부를 받는 내려받기
경로 `result.downloads{csv, xlsx}` 를 싣고, 파일 도구는 두지 않는다.

## 1. 맥락 / Context

- ah9nf5 는 보고서 저작 표면의 호출자를 "사람이 직접 모는 client(claude code 등)" 로 보고 관리 평면과 같은 2-layer 를
  골랐다. 같은 ADR 이 이 표면에 admin floor 를 걸지 않았다 — 보고서는 customer 의 일이기 때문이다.
- 그러면 REPORT 를 쓰는 사람은 NL2SQL 을 쓰는 사람과 같다 — floor 가 없는 사용자 전원이다. 화면에서도 보고서
  고치기·저장·목록은 chat part 의 customer 기능이고, 운영자 표면의 일(Semantic Layer·Note·context 관리)은 admin part 다.
  `AskData` 는 `Nl2sql` 과 같은 pipeline 을 부르므로 닿는 데이터도 같다. 같은 사람·같은 데이터인데 인증만 갈렸다.
- spec 은 REPORT 를 "admin 미만이 설 수 있는" 표면으로 분류하면서 인증은 운영자 표면의 것을 줬다 — 축 셋 중 둘이
  서로 다른 그림을 그리고 있었다.
- 결과 파일: 응답 항목의 행 전부를 CSV·xlsx 로 내려주는 REST 경로(`rows.csv`·`rows.xlsx`)는 있었지만 응답에 실리지
  않아 호출자가 spec 을 보고 경로를 조립해야 했다. web_quvi 는 그중 CSV 만 밖으로 넘겼다.

## 2. 결정 / Decision

1. **상류 인증자 축은 누가 쓰는 표면인가를 따른다.** 운영자 표면(BOT·ALCHEMIST)은 소수의 운영자가 작업자 머신의 agent 로
   직접 붙는다 — key 가 사람 손에 있으므로 2-layer 로 본인임을 확인하고 신원을 pin 하며 admin floor 를 건다. 사용자 표면
   (NL2SQL·REPORT)은 사용자 전원이 저마다 key 를 쥐고 직접 붙지 않으므로 key 는 사람을 인증한 시스템이 쥔다 — REST
   `/nl2sql` 과 같은 위임 인증이고 floor 는 customer 다. **REPORT 를 사용자 표면으로 옮긴다.**
2. **`operatorOnly` 축을 없앤다.** 운영자 표면이면 admin floor 가 걸리고 사용자 표면이면 걸리지 않는다 — 상류 인증자
   축과 늘 같은 값이다. 축을 둘로 두면 "2-layer 인데 floor 없음" 이 다시 만들어질 수 있고, 그것이 ah9nf5 의 조합이었다.
3. **REPORT session 은 신원을 담지 않는다.** `initialize` 는 key 만 보고, 매 `tools/call` 의 `X-Quvi-User-Id` 가 신원이다
   (NL2SQL 의 I-D1·I-D3 그대로). 한 session 을 여러 사람이 쓰므로 호출의 직렬화는 session 이 아니라 초안 단위다 —
   초안을 짚지 않는 호출(`AskData`·목록·새 초안)은 줄을 서지 않는다. read-before-edit 증거는 지금처럼 session 에
   draftId 별로 남는다 — 초안은 소유자만 열므로 사람 사이에 섞이지 않는다.
4. **응답 항목에 내려받기 경로를 싣는다** — `result.downloads{csv, xlsx}`. 행이 결과 저장소에 남은 항목에만, inline 이든
   lazy 든 싣는다. 저장되지 않은 항목은 경로가 답하지 못하므로 싣지 않는다. 경로는 REST 와 같은 위임 인증으로 답하고,
   web_quvi proxy 가 xlsx 도 넘긴다. 같은 JSON 을 쓰는 channel(REST·WS·MCP·A2A) 전부에 함께 실린다.
5. **보고서 파일(HTML·PPTX)에는 경로를 더하지 않는다.** 그 파일은 화면이 보고서를 그려 만든다 — server 가 내줄 파일이
   없다. 사람이 받을 자리는 `SaveReport`·`ListReports` 가 이미 주는 보고서 화면 `url` 이다.

### 버린 접근

**(가) 사용자 표면에 파일 도구를 둔다.** 파일을 받는 쪽은 사람인데 도구 결과는 부르는 model 의 context 로 들어간다 —
행이 많으면 전송 상한을 넘고, 도구는 있기만 해도 매 대화에 상주 비용을 문다(`ui_ux.md` I5). 같은 인증으로 답하는 REST
경로가 이미 있다. 빈 것은 그 경로를 알리는 자리 하나였다.

**(나) REPORT 의 인증을 배포가 고르게 한다.** 표면마다 인증을 고르는 스위치가 있으면 그 기본값이 조용히 어느 한쪽 인증을
준다 — 표면 축에 기본값을 두지 않는 것(I8)과 같은 이유다.

**(다) `operatorOnly` 를 두고 두 축이 같은 값인지 테스트로 잠근다.** 늘 같은 값인 축은 축이 아니다. 둘로 두면 새 표면을
더할 때마다 둘을 맞춰야 할 이유를 다시 설명해야 한다.

## 3. 근거 / Why

인증이 막는 것은 "key 를 가진 쪽이 다른 사람 행세를 하는 것" 이다. 그 위험의 크기는 key 를 누가 쥐는가로 정해지고, key
를 누가 쥐는가는 누가 쓰는 표면인가로 정해진다. 운영자 몇 사람이 각자 key 를 받아 쓰는 표면이면 key 를 쥔 사람이 곧 신원을
주장하는 사람이라 password 가 필요하다. 사용자 전원이 쓰는 표면이면 그들을 이미 인증한 시스템이 key 를 쥐고, 거기서
password 를 받으면 그 시스템이 전 사용자의 password 를 쥐게 된다(0158 (가)와 같은 이유).

ah9nf5 는 호출자의 형상을 client 프로그램(claude code)으로 정했다. 그러나 같은 프로그램이 운영자의 작업 머신에서도, 사람을
인증한 시스템 안에서도 돈다 — 어느 쪽인지는 프로그램이 아니라 key 를 누가 쥐는가가 정하고, 그것은 누가 쓰는 표면인가를
따른다.

## 4. 함의 / Consequences

- **`mcp_server_forward.md`** — 운영자 표면 / 사용자 표면을 정의하고 표면 축을 셋에서 둘로 줄인다. I5b 는 2-layer 표면
  전부(= 운영자 표면)에 걸리고 floor 없는 2-layer 표면을 두지 않는다. I8·I10·§5·§8 의 "NL2SQL" 을 사용자 표면으로 넓힌다.
  §8.2 에 결과 파일은 도구가 아니라 응답의 경로라는 것을, §8a 에 인증·초안 단위 직렬화(I-R9)·보고서 파일(I-R10)을 적는다.
- **`auth_and_roles.md`** — MCP channel 정의·두 layer 표·role floor 목록의 "data 평면" 을 사용자 표면(`/mcp/nl2sql`·
  `/mcp/report`)으로 바꾼다.
- **`nl2sql_runtime.md`** — 응답 contract 에 `result.downloads` 를 더한다.
- **배포** — REPORT 의 key 를 사람에게 직접 준 배포에서는 그 사람이 `X-Quvi-User-Id` 만 바꿔 누구로든 설 수 있다. NL2SQL·
  REST 와 같은 전제다 — 사용자 표면의 key 는 사람을 인증한 시스템에만 준다. 헤더를 매 요청에 싣는 client 설정
  (`X-Quvi-User-Id` 고정 헤더)은 그대로 동작하고, 더 이상 보지 않는 `X-Quvi-Passcode` 는 무시된다.

## 5. 의도된 비대칭 / 예외

- REPORT session 은 신원을 담지 않지만 read-before-edit 증거(draftId 별 읽은 VFS path)는 계속 든다. 잃으면 재조회를
  강요할 뿐인 안전 실패이고(ah9nf5 결정 4), draftId 가 소유자에게만 열리므로 여러 사람이 한 session 을 써도 섞이지 않는다.
- `result.ref.href`(행 page)는 MCP 에서 `GetResultPage` 도구로 대신하지만 `result.downloads` 는 도구로 대신하지 않는다.
  page 는 model 이 읽을 행이고 파일은 사람이 받을 것이다.
