# r8t3wn. 보고서 표면이 재실행할 수 있는 질의를 등록해 준다 — 보고서 밖의 앱이 최신 행을 받는 길 — Decision Record

⚠️ **Partially superseded by ADR [k7pq2w](k7pq2w-a-data-endpoint-holds-stored-sql-and-takes-parameters.md)** (2026-10-31) — §2 결정 1 의 SQL 거처: SQL 은 저장 SQL 로 옮겨 가고 endpoint 가 파라미터를 받는다. text_store 칸은 남아 그 저장 SQL 을 가리킨다.

⚠️ **Partially superseded by ADR [m6t2yx](m6t2yx-saved-query-tools-become-data-endpoint-and-the-surface-is-named-quvi-data.md)** (2026-10-22) — 도구 이름(`SaveQuery`·`RunQuery`·`ListQueries`·`DeleteQuery`): Data Endpoint 도구(`CreateDataEndpoint` 등)로 바뀌었다. 도구는 이름만 바뀐다.

⚠️ **Partially superseded by ADR [p4k9dm](p4k9dm-data-surface-takes-the-saved-query-tools-and-is-called-data.md)** (2026-10-22) — 도구가 서는 자리: `/mcp/report` 에서 데이터 표면(`/mcp/data`)으로 옮겨졌다. 도구의 schema·동작은 이 ADR 그대로다.

> Date: 2026-10-22
> 영향 도메인: mcp_server_forward (§8a I-R11 신설 · Open questions)
> 관계: [ah9nf5](ah9nf5-mcp-report-surface-lets-the-outside-agent-author.md) 의 보고서 표면에 도구를 더한다. 이슈 #2294.

## 0. 요약 / TL;DR

`/mcp/report` 에 `SaveQuery`·`RunQuery`·`ListQueries`·`DeleteQuery` 를 더한다. 밖의 앱(아티팩트·캔버스)이 SELECT 를 한 번
등록하고, 열 때마다 `RunQuery` 로 그 순간의 행을 받는다. 화면 코드는 앱을 만드는 쪽이 쓰고 quvi 는 렌더링도 보관도 하지 않는다.

## 1. 맥락 / Context

고객이 외부 모델의 아티팩트·캔버스에서 quvi 로 조회한 데이터로 리포트를 만들면, 그 리포트는 SQL 을 다시 돌리지 않아 데이터가
갱신되지 않는다. 지금 보고서 표면은 밖의 agent 가 HTML/CSS/JS 를 서버 초안에 올려 `SaveReport` 로 quvi(web_quvi)가 호스팅하는
보고서를 얻는 구조다. 그 보고서의 데이터 API 는 화면 iframe 이 `postMessage` 로 부모에게 위임하는 길이라 보고서 밖의 앱은 쓸 수 없다.

## 2. 결정 / Decision

1. **질의는 초안·보고서와 별개의 저장물이다.** `queryId` 하나에 소유자·질문·SQL·실행 소스. text_store `REPORT_MCP_QUERY` 칸에 둔다 —
   새 table 이 없고, 걷을 때 그 entity type 의 칸만 지우면 된다.
2. **`RunQuery` 는 부를 때마다 SQL 을 호출자로 다시 돌린다.** 캐시도 스냅샷도 없다. 보고서 화면의 스냅샷 재사용(비용 때문)과 다른
   점이고, "얼마나 자주 갱신하나" 는 부르는 앱이 정한다.
3. **저장할 때 한 번 돌려 보고, 돌지 않으면 저장하지 않는다.** 실행 소스(binding)를 그때 못 박는다.
4. **실행 실패는 오류다.** 보고서 생성의 "실패를 0행으로" 와 다르다 — 빈 차트로 보이는 침묵을 피한다.
5. **행은 가장 센 쪽으로 가려 나가고, 한 번에 기본 200·최대 1000개다.** 사람마다 50개까지.
6. **SQL 을 받는 두 길(직접 쓴 SELECT · 자기 AskData 답 항목)의 해석을 한 자리로 모은다**(`McpReportSqlSource`) — `AddDataset` 과 같은 판정.

### 버린 접근

**(가) 서명 URL 로 앱이 직접 `fetch`.** 위임 인증 밖에 데이터를 여는 bearer 가 생긴다. 앱이 MCP 도구를 못 부르는 것이 확인되면 그때 다시 본다.

**(나) 질의를 보고서의 dataset 에 매단다.** 보고서·초안·bookmark 분석 경로를 끌어들이는데, 이 사용처엔 화면도 보관도 필요 없다.

## 3. 근거 / Why

화면 코드 작성과 렌더링은 벤더의 아티팩트·캔버스가 더 잘한다. quvi 가 소유해야 하는 것은 SQL 을 다시 돌 수 있게 두는 일과
열람자 신원 기준의 권한·가림이다. 이 결정은 그 둘만 맡는다.

## 4. 함의 / Consequences

- 아티팩트·캔버스가 원격 MCP 도구를 앱 코드에서 실제로 부를 수 있는지는 검증 전이다(spec Open questions). 이 결정은 그것이 된다는 가정 위에 있다.
- 원격 MCP 라 벤더 클라우드에서 닿아야 한다 — 폐쇄망·온프렘에서는 막힌다.
- 질의를 지우면 그 `queryId` 를 부르던 앱은 오류를 받는다.

## 5. 의도된 비대칭 / 예외

- 보고서 화면은 스냅샷을 재사용하고 이 도구는 매번 다시 돈다. 쓰는 쪽이 다르다(사람이 여는 화면 vs 앱이 정하는 갱신).

## Appendix

### Changelog
- **2026-10-22** — 신규 작성.

- **2026-10-22 (후속)** — 보고서 표면에서 초안·파일·저장 도구 11개(`AddDataset`·`GetDraft`·`DiscardDraft`·`OpenReport`·`ListFiles`·`ReadFile`·
  `WriteFiles`·`EditFile`·`DeleteFile`·`SaveReport`·`ListReports`)와 `GetAuthoringGuide` 를 걷고 질의 넷만 남겼다. 화면 코드는 밖의
  agent(그리고 quvi 의 Orchestrator)가 자기 쪽에서 쓰고 quvi 는 보관·렌더링하지 않는다. Orchestrator 는 `WriteFile` 로 HTML 을 쓰고 서버가
  등록한 질의의 가린 행을 끼운다. [ah9nf5](ah9nf5-mcp-report-surface-lets-the-outside-agent-author.md) 의 도구·초안·저장(결정 3~7)이 여기서 물러난다.
  quvi 안 Orchestrator 의 화면은 이제 열린 보고서가 아니라 내려받는 HTML 파일이다 — 채팅 화면 안에서 여는 캔버스는 아직 없다.
