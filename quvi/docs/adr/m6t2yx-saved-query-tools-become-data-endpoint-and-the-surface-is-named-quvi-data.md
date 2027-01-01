# m6t2yx. 저장 질의 도구는 Data Endpoint 가 되고 데이터 표면의 이름은 `quvi-data` 다 — Decision Record

> Date: 2026-10-22
> 영향 도메인: mcp_server_forward (§8a·§8c) · nl2sql_runtime (I18) · auth_and_roles (I13) · pipeline · toolpolicy
> 관계: [p4k9dm](p4k9dm-data-surface-takes-the-saved-query-tools-and-is-called-data.md) 의 결정 5("`serverInfo.name` 은 `quvi-nl2sql` 그대로")를 **뒤집는다** — 그 ADR 이 "별도 결정"이라 한 정책 이전을 함께 한다. [r8t3wn](r8t3wn-report-surface-saves-queries-for-apps-outside-quvi.md) 의 도구는 이름만 바뀐다.

## 1. 맥락 / Context

`SaveQuery`·`RunQuery`·`ListQueries`·`DeleteQuery` 는 SELECT 를 저장해 두고 앱이 열 때마다 최신 행을 받게 하는 도구다. 이름이 이 기능을 말하지 못했다.

- `Query` 는 SQL 문장을 가리키는 이름인데 이 기능이 파는 것은 "부르면 최신 행이 나오는 핸들"이다. `RunQuery` 는 SQL 을 직접 실행하는 도구로 읽힌다.
- 사용자가 DB 화면에서 이름 붙여 저장하는 SQL(저장 SQL·bookmark)과 같은 것으로 읽힌다.
- 같은 표면의 `AskData`·`GetResultPage` 와 "데이터를 가져온다"는 뜻이 겹쳐, `GetData` 같은 이름은 `AskData` 와 모델도 사람도 헷갈린다.

데이터 표면의 `serverInfo.name` 은 경로가 `/mcp/data` 로 바뀐 뒤에도 `quvi-nl2sql` 이었다. 경로와 이름이 다르면 Tool Policy 접두사·OAuth scope 를 읽는 사람이 옛 이름을 계속 만난다.

## 2. 결정 / Decision

1. **저장 질의 도구는 Data Endpoint 도구다.** `CreateDataEndpoint`·`CallDataEndpoint`·`ListDataEndpoints`·`DeleteDataEndpoint`. 인자·응답의 `queryId` 는 `endpointId`, 목록 응답의 `queries` 는 `endpoints` 다. 명사를 네 이름에 모두 넣어 `AskData` 와 갈리게 했다.
2. **Data Endpoint 는 HTTP URL 이 아니다.** MCP 도구 호출로 부른다. URL 로 여는 길은 위임 인증 밖에 bearer 를 만들어 r8t3wn 이 버렸다 — 도구 설명이 이를 첫머리에 적는다.
3. **데이터 표면의 `serverInfo.name` 은 `quvi-data` 다.** Tool Policy 의 표면 접두사(`quvi-data:<tool>`)와 OAuth scope 이름이 함께 바뀐다.
4. **저장된 Tool Policy 는 기동 때 옮긴다.** `quvi-nl2sql:<tool>` 접두사는 `quvi-data:` 로, `SaveQuery` 등 옛 도구 이름(접두사 유무 모두)은 새 이름으로. 옮긴 뒤에는 옮길 키가 없어 매 기동 돌아도 된다.
5. **Orchestrator 의 `WriteFile` 도 같은 말을 쓴다.** 인자 `queries` 는 `endpoints`, 문서에 끼우는 값은 `window.quvi.endpoints[endpointId]`·`window.quvi.endpoint(endpointId)` 다. 이미 쓰인 파일은 자기 스크립트를 품고 있어 그대로 돈다. 다시 쓸 때는 옛 인자 `queries` 와 `window.quvi.queries`·`query()` 가 별칭으로 읽힌다(진행 중인 대화의 이력이 옛 인자를 따라 하고, 안 받으면 오류 없이 데이터가 빠진 파일이 써진다). 끼우기는 멱등이라 불러 온 파일을 다시 써도 스크립트는 하나다.
6. **클래스도 따라간다.** `McpReport*` → `McpDataEndpoint*`. 보고서 표면이 없어진 뒤 이 이름만 report 였다.

## 3. 근거 / Why

도구 이름은 외부 앱 개발자가 이 기능을 이해하는 첫 문장이다. "SQL 을 가상의 데이터 API 로 바꿔 준다"는 것이 핵심인데 `SaveQuery` 는 저장만, `RunQuery` 는 실행만 말한다. 저장소 경계의 이름은 이 기능이 오늘 처음 들어와 쓰는 곳이 거의 없을 때 바꾸는 것이 가장 싸다.

정책 접두사까지 바꾸는 이유는 p4k9dm 이 이름을 남긴 단 하나의 근거(운영자가 저장한 정책이 말없이 풀린다)를 이전으로 막을 수 있어서다. 경로와 이름이 갈린 채로 두는 비용은 영구하고, 이전은 한 번이다.

## 4. 함의 / Consequences

- **고객 IdP realm** — scope 를 `quvi-nl2sql` 로 만든 realm 은 `quvi-data` client scope 를 새로 만들어야 한다(audience 는 주소 그대로). 이 repo 가 못 하는 일이고, Users → IdP 탭의 IdP 연동 가이드가 새 이름을 적는다. ⚠ 실제 realm 으로 확인하지 않았다.
- **q-play** — 사내 quvi 중계가 서버 이름·도구 이름을 문자열로 쓰는 곳이 있으면 맞춰야 한다. 이 repo 밖이라 확인하지 못했다.
- **저장된 id 는 그대로다.** 옛 `query-…` endpointId 는 읽힌다(새 것은 `endpoint-…`). text_store 의 entity type(`REPORT_MCP_QUERY`)과 소유자 색인 칸 이름(`queries`)은 옛 이름 그대로다 — 바꾸면 이미 저장된 칸을 못 찾는다.
- **Audit Log 의 대상 문자열**이 `query <id>` 에서 `endpoint <id>` 로 바뀐다. 이미 쌓인 행은 그대로다.
- **옛 이름으로 부르는 client 는 도구를 못 찾는다.** 별칭을 두지 않는다 — 사내에서만 써 왔다는 p4k9dm 의 전제를 따른다.

## 5. 의도된 비대칭 / 예외

- **workflow 종류 이름은 `REPORT` 그대로다.** Endpoint 호출이 운영자 trace 에 남는 자리가 보고서 workflow 종류라서다. 바꾸려면 trace 화면·필터와 함께 별도로 본다.
- **`Nl2sqlResponse.report`·`Nl2sqlAgentState.reportDraft` 와 화면의 초안 열기**는 `MakeReport` 가 걷힌 뒤 채우는 곳이 없지만 이번에 지우지 않았다. `report` 는 nl2sql wire 의 응답 필드라 지우는 것이 외부 계약 변경이다 — 따로 정한다.
