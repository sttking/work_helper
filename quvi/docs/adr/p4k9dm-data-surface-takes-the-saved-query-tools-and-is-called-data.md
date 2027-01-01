# p4k9dm. 데이터 표면이 저장 질의 도구를 함께 내고 경로는 `/mcp/data` 다 — 보고서 표면을 걷는다 — Decision Record

⚠ **Partially superseded by ADR [m6t2yx](m6t2yx-saved-query-tools-become-data-endpoint-and-the-surface-is-named-quvi-data.md)** (2026-10-22) — 결정 5(`serverInfo.name` 은 `quvi-nl2sql` 그대로)·§5 의 첫 비대칭: 서버 이름·정책 접두사는 `quvi-data` 로 바뀌었고 저장된 정책은 기동 때 옮긴다. 저장 질의 도구의 이름도 Data Endpoint 도구로 바뀌었다.

> Date: 2026-10-22
> 영향 도메인: mcp_server_forward (§8·§8a·§8c) · nl2sql_runtime (I18) · custom_report · auth_and_roles · pipeline
> 관계: [d5wk9v](d5wk9v-orchestrator-is-a-client-of-the-data-and-report-surfaces.md) 를 **대체한다** — Orchestrator 는 데이터·보고서 두 표면이 아니라 데이터 표면 하나의 client 다. [r8t3wn](r8t3wn-report-surface-saves-queries-for-apps-outside-quvi.md) 의 도구는 그대로고 서는 자리만 옮긴다. 이슈 #2294.

## 0. 요약 / TL;DR

`/mcp/report` 표면을 없애고 `SaveQuery`·`RunQuery`·`ListQueries`·`DeleteQuery` 를 데이터 표면에 둔다. 데이터 표면의 경로는 `/mcp/nl2sql`
에서 `/mcp/data` 로 바꾼다(별칭은 남기지 않는다). `MakeReport`(quvi 의 report agent 가 쓴 초안을 돌려주는 도구)는 데이터 표면에서 걷는다.

## 1. 맥락 / Context

보고서 표면을 따로 둔 이유(d5wk9v)는 그 표면이 열두 개짜리 저작 도구(`AddDataset`·`WriteFiles`·`SaveReport` 등)였고 그 가운데 `ListFiles`·
`ReadFile` 이 Orchestrator 자신의 파일 도구와 이름이 겹쳤기 때문이다. 그래서 표면마다 client 를 하나씩 두고 `quvi_report__` 접두사를 붙였다.

그 전제가 사라졌다. 화면 코드는 밖의 agent 와 Orchestrator 가 직접 쓰게 되었고(ADR r8t3wn, ah9nf5 의 대체), 보고서 표면에는 저장 질의 도구 넷만
남았다. 이름이 겹치지 않고, 도구 목록이 길어질 일도 없다. 게다가 이 넷은 **혼자서 쓸 수 없다** — 저장할 SQL 은 데이터 표면의 `AskData` 답 항목이나
`ExecuteSql` 이 준다. client 가 두 표면을 함께 연결해야만 쓰이는 표면이다. 표면을 가르는 기준(`mcp_server_forward.md` I10 — 표면마다 계약이 다른가)으로
봐도 두 표면은 같다: 대상이 branch 로 갈리지 않고(아니오), 사용자 표면이며(예), 인증·신원 계약이 같다.

반면 QuviBot·Alchemist 는 단독으로도 쓸모가 있고 계약(branch, 운영자 floor)이 다르다 — 이 결정은 그 표면들을 건드리지 않는다.

## 2. 결정 / Decision

1. **표면은 셋이다** — BOT(`/mcp/quvibot`)·ALCHEMIST(`/mcp/alchemist`)·DATA(`/mcp/data`). 보고서 표면(`/mcp/report`)은 없다.
2. **저장 질의 도구는 DATA 의 `tools/list` 에 선다.** 이름·schema·동작은 r8t3wn 그대로다. Tool Policy 는 데이터 표면의 것
   (`quvi-nl2sql:<tool>`)이 먼저 걸린다. 읽기만 열려는 배포는 `SaveQuery`·`DeleteQuery` 를 정책으로 끈다.
3. **데이터 표면의 경로는 `/mcp/data` 다.** `nl2sql` 은 내부 pipeline 의 이름이고, 이 표면은 질문을 맡기는 도구뿐 아니라 직접 쓰기와 저장 질의까지
   데이터 길 전체를 낸다. `ENDPOINT_NL2SQL`·`McpSurface.NL2SQL` 은 `ENDPOINT_DATA`·`McpSurface.DATA` 가 된다.
4. **옛 경로 `/mcp/nl2sql`·`/mcp/report` 는 별칭도 redirect 도 두지 않는다.** 지금까지 사내에서만 썼고, 연결한 client 는 주소를 다시 넣으면 된다.
5. **`serverInfo.name` 은 `quvi-nl2sql` 그대로다.** 이 이름은 Tool Policy 의 표면 접두사(`quvi-nl2sql:<tool>`)이자 OAuth scope 이름이다 — 바꾸면 운영자가
   저장한 정책이 말없이 풀리고 고객 IdP realm 의 scope 가 어긋난다. 경로와 이름이 다른 것은 의도된 비대칭이다(§5). 바꾸려면 정책 이전을 함께 하는 별도 결정이다.
6. **Orchestrator 는 데이터 표면 하나의 client 다.** 두 번째 client·`quvi_report__` 접두사·`quvi.orchestrator.report-mcp-url` 이 없어진다. 저장 질의 도구는
   광고한 이름 그대로 모델에게 간다.
7. **`MakeReport` 를 데이터 표면에서 걷는다.** quvi 의 report agent 가 화면 코드를 써서 저장 전 초안으로 돌려주는 도구인데, 화면은 밖의 모델이 쓰고 quvi 는
   데이터와 실행만 맡는다는 역할 분배에 어긋난다. chat 의 「새 보고서」 버튼은 같은 생성 service 를 내부에서 부르므로 영향이 없다.

### 버린 접근

- **`/mcp/nl2sql` 을 별칭으로 남기기.** 외부 사용처가 없다는 전제이고, 별칭은 token audience(경로)를 둘로 만든다.
- **`serverInfo.name` 도 `quvi-data` 로 바꾸기.** 위 결정 5. 정책·scope 이전이 따라붙는다.
- **보고서 표면을 두고 `MakeReport` 만 걷기.** 혼자 쓸 수 없는 표면이 그대로 남는다.

## 3. 근거 / Why

표면은 "계약이 다른 것"을 가르는 단위다. 같은 계약 위의 도구 넷을 다른 문에 두면 사용자가 커넥터를 둘 붙이고, client 는 두 번 인증하며, Orchestrator 는 client 와
접두사 규칙을 하나 더 가진다. 분리의 이득(도구 목록 분리)은 이미 사라졌다.

## 4. 함의 / Consequences

- **연결한 client** — `/mcp/nl2sql`·`/mcp/report` 로 붙은 client 는 `/mcp/data` 로 다시 붙는다. 토큰의 audience 가 경로라 기존 token 은 새 경로에서 거절된다.
- **q-play** — 사내 quvi 중계(`InternalQuviProperties`·`QuviLinkService.DEFAULT_NL2SQL_PATH`·gateway nginx 의 `location = /v3/mcp/nl2sql`)가 옛 경로를 쓴다.
  이 quvi 를 배포하는 시점에 맞춰 q-play 가 `/mcp/data` 를 가리켜야 한다.
- **Tool Policy** — `quvi-report:<tool>` 로 저장된 정책은 더 이상 적용되지 않는다(표면이 없다). 저장 질의 도구는 `quvi-nl2sql:<tool>` 로 건다.
- **`Nl2sqlAgentState.reportDraft` 와 화면의 초안 열기** 는 `MakeReport` 가 채우던 자리라 이제 채우는 곳이 없다. 이 결정에서는 지우지 않았다.
- 이전 ADR(0158·ah9nf5·sy6j5m·h8c4rz·e7tgq4·p5n2fz)의 `/mcp/nl2sql`·`/mcp/report` 표기는 당시의 결정을 적은 기록이라 고치지 않는다.

## 5. 의도된 비대칭 / 예외

- **경로는 `/mcp/data`, 서버 이름과 정책 접두사는 `quvi-nl2sql`.** 위 결정 5.
- **데이터 표면이 쓰기 도구를 갖는다.** 데이터 표면은 읽기뿐이었는데 `SaveQuery`·`DeleteQuery` 가 text_store 에 쓴다(새 table 없음, 사용자당 50개). 읽기만 허용하려는
  배포는 Tool Policy 로 끈다.
