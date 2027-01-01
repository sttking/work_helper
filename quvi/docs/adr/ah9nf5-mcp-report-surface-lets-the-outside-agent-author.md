# ah9nf5. 보고서 저작을 MCP 표면으로 연다 — 밖의 agent 가 저작 agent 자리에 앉는다 — Decision Record

⚠️ **도구·초안·저장(결정 3~7)은 ADR [r8t3wn](r8t3wn-report-surface-saves-queries-for-apps-outside-quvi.md) (2026-10-22)가 걷었다** — 보고서 표면은 질의 도구 넷만 남았다.

⚠️ **Partially superseded by ADR [sy6j5m](sy6j5m-mcp-surface-auth-follows-who-uses-it.md)** (2026-10-18) — §2 결정 1 의 "상류 인증자 없음(2-layer)"·결정 2(`operatorOnly` 축)·버린 접근 (나): 보고서 저작은 사용자 표면이라 인증은 NL2SQL 과 같은 위임 인증(api key + 매 호출 `X-Quvi-User-Id`)이고, `operatorOnly` 축은 없어졌다. 도구·초안·저장(결정 3~7)은 유효하다.

⚠️ **Partially superseded by ADR [jwy88z](jwy88z-query-breakdown-rides-every-channel-that-returns-a-result.md)** (2026-11-20) — Changelog 2026-09-29 의 "AskData 항목에 queryBreakdown 을 싣지 않는다": 성공한 항목은 분해를 싣는다(`deep` 제외). AskData 로의 통합 자체는 유효하다.

> Date: 2026-09-29
> 영향 도메인: mcp_server_forward (§8a 신설 · I5b 적용 범위 · 표면 축 셋), custom_report (저작 VFS 가 밖에 열린다)
> 관계: [0077](0077-mcp-forward-surfaces-per-path-and-alchemist-exposure.md) 의 표면 축 위에 네 번째 표면이 선다. 데이터는 [0158](0158-data-plane-is-the-nl2sql-wire-over-mcp.md) 의 `Nl2sql` pipeline 을 부르되 답은 줄여 낸다(`AskData`). 저작 도구는 [0015](0015-report-viewspec-authoring-agent-on-vfs.md) 의 VFS 도구다.

## 0. 요약 / TL;DR

`/mcp/report`(`quvi-report`) 표면을 둔다. claude code 같은 밖의 agent 가 `AskData` 로 데이터를 묻고, 답 항목을
`AddDataset` 으로 초안에 붙이고, 저작 agent 와 같은 VFS 도구로 파일을 쓰고, `SaveReport` 로 사용자의 보고서
목록에 저장한다. 인증은 2-layer 이고 admin floor 는 걸지 않는다. 초안은 text_store 에 산다.

## 1. 맥락 / Context

보고서는 quvi 안의 저작 agent(LLM + VFS 도구)가 만든다. 밖의 frontier agent 가 그 일을 맡으면 저작 품질이
배포의 LLM 에 묶이지 않는다 — 관리 평면을 연 이유("판단은 밖, 조작은 안")와 같다. 막힌 것은 셋이었다.

- MCP 표면은 전부 admin 전용이었다(I5b). 보고서는 customer 의 일이다.
- 저작 agent 의 초안은 화면 modal 이 draftId 를 들고 다니는 구조라 밖에서 이어 갈 자리가 없었다.
- 내부 agent 의 완전성·구문 게이트는 STOP 에 걸려 있는데 밖의 agent 에겐 STOP 이 없다.

## 2. 결정 / Decision

1. **표면**: `/mcp/report`, `serverInfo.name = quvi-report`. branch 없음, 상류 인증자 없음(2-layer).
2. **표면 축을 하나 더 둔다 — admin 미만이 설 수 없는가(`operatorOnly`).** BOT·ALCHEMIST 는 예, REPORT 는 아니오.
   기본값을 두지 않는다 — 기본값이 있으면 새 표면이 조용히 막히거나 조용히 열린다.
3. **도구**: `AskData`(NL2SQL 과 같은 pipeline, 답은 저작용으로 줄인 것), `GetAuthoringGuide`(배포의 저작 system prompt),
   `AddDataset`, `GetDraft`, `ListFiles`·`ReadFile`·`WriteFiles`·`EditFile`·`DeleteFile`(저작 agent 핸들러 그대로),
   `SaveReport`, `ListReports`, `OpenReport`.
4. **초안은 `REPORT_MCP_DRAFT` text_store 칸에 산다.** 행은 화면 초안과 같은 `CUSTOM_REPORT_DATA_DRAFT` 칸이라
   저장 경로가 그대로 옮긴다. read-set 만 session 에 둔다.
5. **dataset 은 호출자 자신의 Nl2sql 답 항목(workflowId, index)에서만.** SQL 인자는 없다.
6. **`SaveReport` 가 완전성·구문·lint 게이트를 건다.** `reportId` 가 있으면 `OpenReport` 로 연 그 보고서를
   덮어쓴다 — 화면의 수정 저장과 같은 게이트·경로(`updateWithBookmark`)이고, 연 뒤로 바뀐 보고서는 거절한다.
   없으면 새 보고서다.
7. **SecurityConfig 의 permitAll 은 경로 목록 대신 `McpServer.ENDPOINT_MATCHER` 를 쓴다** — 경로가 두 벌이라
   새 표면이 이 줄에서만 빠져 401 로 막혔다.

### 버린 접근

**(가) 생성 capability 도구 하나(`CreateReport(지시)`).** quvi 안의 저작 agent 가 그대로 돌고 밖은 지시만
한다. 설계는 가볍지만 밖의 agent 가 판단하게 하는 이 표면의 목적이 사라진다.

**(나) NL2SQL 표면처럼 1-layer 위임 인증.** 호출자가 사람이 직접 모는 client 라 상류 인증자가 없다. key 를 쥔
사람이 헤더만 바꿔 남으로 행세할 수 있다.

**(다) 초안을 MCP session 에 두기.** session 이 죽으면 저작물이 조용히 사라진다(ADR 0051 과 같은 실패 방향).

## 3. 근거 / Why

보고서의 대상은 호출자 자신의 초안·보고서이고, HTTP 에서도 customer 가 하는 일이다. admin floor 가 막던 것은
"HTTP 의 floor 를 우회하는 길" 인데 이 표면엔 우회할 floor 가 없다. 그래서 floor 는 표면의 성질이지 채널의
성질이 아니다.

## 4. 함의 / Consequences

- **`mcp_server_forward.md`** — §8a 신설, I5b 적용 범위를 운영 표면으로 좁힘, 표면 축 셋.
- **`custom_report.md`** — 변경 없음. 저작 VFS 와 저장 경로를 그대로 쓴다.

## 5. 의도된 비대칭 / 예외

- 저장하지 않은 MCP 초안은 만든 지 7일이면 정리된다 — 화면 초안에는 아직 그런 정리가 없다. 밖의 agent 는 실험하다 버린 초안을 치울 이유가 없어 쌓이는 속도가 다르다.
- 덮어쓰기에는 되돌리는 도구가 없다. 되돌릴 자리는 `OpenReport` 턴이 trace 에 남긴 연 시점의 문서뿐이다 —
  보고서 판(version)을 두는 것은 화면 수정에도 없는 일이라 이 표면만 먼저 갖지 않는다.

## Appendix

### Changelog
- **2026-09-29** — 신규 작성.
- **2026-09-29** — `Nl2sql`·`GetResultPage` 재노출을 `AskData` 하나로 바꿨다. 실패한 시도의 queryBreakdown 까지
  실은 답 하나가 수천 token 이라 저작 흐름을 막았고, 전체 행은 저작에 필요 없다.
- **2026-09-29** — `OpenReport` 와 `SaveReport(reportId)` 덮어쓰기를 열었다(결정 6·§5). 정책은 화면의 수정과
  같은 게이트에 "연 보고서에만, 연 뒤로 안 바뀌었을 때만" 을 더한 것이다. MCP 턴의 node state 에 호출 in/out 을 싣는다.
- **2026-10-01** — 읽기 전용 열람(`ListFiles`·`ReadFile` 의 `reportId`), 초안 목록(`GetDraft` 무인자)·`DiscardDraft`·
  7일 정리를 더했다. 보려고 `OpenReport` 할 때마다 초안이 생기고, 버린 초안이 고아로 쌓였다.
