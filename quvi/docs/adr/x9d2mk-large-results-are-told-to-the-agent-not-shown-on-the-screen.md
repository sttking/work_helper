# x9d2mk. 큰 결과는 화면이 아니라 데이터 표면의 답이 agent 에게 말한다 — Decision Record

> Date: 2026-10-22
> 영향 도메인: mcp_server_forward · custom_report
> 관계: [h6m2zx](h6m2zx-report-creation-buttons-are-removed-the-orchestrator-opens-drafts.md) 가 걷은 버튼에 걸려 있던 알림의 자리를 다시 정한다. Data Endpoint 는 [m6t2yx](m6t2yx-saved-query-tools-become-data-endpoint-and-the-surface-is-named-quvi-data.md) 의 것이다.

## 0. 요약 / TL;DR

결과가 "오래 걸리는 크기" 라는 사실은 chat 화면의 토스트가 아니라 데이터 표면(`quvi-data`)의 답에 `largeResult: true` 로 싣는다 — 독자는 사람이 아니라 밖의 orchestrator 다. 같은 자리에서 Data Endpoint 의 실행을 보고서 실행 경로와 같은 streaming 으로 바꾼다 — 결과를 힙에 모으지 않고 앞 `limit` 행만 들며 행 수는 끝까지 센다.

## 1. 맥락 / Context

#2206 은 chat 결과로 보고서를 만드는 버튼(「새 보고서」·「보고서에 추가」)을 누른 사람에게, 결과의 전체 행 수가 배포 기준(기본 25만 행) 이상이면 "오래 걸릴 수 있다" 는 토스트를 띄우려 했다. 기준은 미리보기 실측(실행과 행 저장이 5컬럼 표 약 24초, 101컬럼 표 약 2분)으로 정했다. 그 사이 h6m2zx 가 그 버튼과 `db-report.js` 를 걷었다 — 보고서를 만드는 입구는 Orchestrator 의 `OpenInCanvas` 하나다. 토스트가 걸릴 자리가 없어졌다.

같은 때 데이터 표면을 보면, `CreateDataEndpoint`·`CallDataEndpoint` 는 SELECT 결과 전부를 힙에 올린 뒤 `limit`(최대 1000행)만 잘라 내보내고 있었다 — 2026-10-16 보고서 dataset 이 1,656만 행으로 두 배포를 멈춘 것과 같은 경로가, 밖의 앱이 아무 때나 부르는 도구에 그대로 남아 있었다.

## 2. 결정 / Decision

1. **큰 결과의 표시는 데이터 표면의 답에 싣는다.** `AskData` 의 항목, `CreateDataEndpoint`·`CallDataEndpoint` 의 결과는 전체 행 수(`rowCount`)가 기준 이상이면 `largeResult: true` 를 싣고, 세 도구의 설명이 그 뜻(저장소로 흘려 표본만 inline · 전 행을 읽거나 Data Endpoint 로 매번 다시 돌리면 몇 분 · 전 행이 필요한 게 아니면 SQL 을 좁혀라)을 말한다. 기준은 quvi 의 `quvi.mcp-server.large-result-rows`(기본 25만 행, 0 이면 표시하지 않음)로 옮긴다. 기준 아래에는 칸이 없다.
2. **화면의 알림은 두지 않는다.** web_quvi 의 `app.chat-report.confirm-rows`·i18n 문구·`chat.html` 속성·controller 자리를 걷는다. 묻지도 막지도 않는 원칙은 그대로다.
3. **Data Endpoint 의 실행을 streaming 으로 바꾼다.** 앞 `limit` 행(등록은 표본 몇 행)만 들고 행 수는 끝까지 센다. 전체 행 수를 미리 아는 원천(BigQuery)은 `limit` 행이 차면 남은 page 를 받지 않는다. `rowCount` 는 전체 행 수 그대로다. `limit` 를 SQL 에 끼우지 않는다.
4. chat 의 Orchestrator 는 데이터 표면의 결과를 그대로 받으므로(§8c I-O6) 따로 손대지 않는다.

### 버린 접근

- **새 초안 경로(`OpenInCanvas` → `createNew`)에서 같은 토스트를 띄운다.** 거기서 사람이 보는 것은 Orchestrator 가 이미 만든 화면이고, 보고서 저장 때 SQL 을 다시 돌리는 비용을 사람이 결정할 자리가 아니다. 결정하는 쪽은 SQL 을 쓰고 endpoint 를 만드는 agent 다.
- **`CallDataEndpoint` 가 `limit` 행에서 읽기를 멈추고 `rowCount` 를 돌려준 행 수로 바꾼다.** 전체 행 수를 모르면 `truncated` 와 `largeResult` 가 참일 수 없고, 다른 모든 실행 경로가 지키는 "행 수는 끝까지 센다"(`nl2sql_runtime.md` I5·`custom_report.md` I24)에서 이 도구만 어긋난다.

## 3. 근거 / Why

데이터 표면의 UI 는 화면이 아니라 agent 가 읽는 도구 설명과 답이다. 행 수만 받은 agent 는 그 수가 이 배포에서 오래 걸리는 크기인지 모른다 — 그 선은 서버가 실측으로 정한 값이라 서버가 내야 한다. 신호가 있어야 agent 가 전 행을 page 로 다 넘기거나, 큰 SELECT 를 endpoint 로 만들어 앱이 매번 부르게 하는 선택을 알고 한다.

힙은 상한·거절이 아니라 streaming 이 지킨다 — 보고서 실행 경로가 이미 그렇게 정했고, 밖의 앱이 부르는 SELECT 도 사람이 쓰고 데이터는 고객이 바꾸므로 다를 이유가 없다.

## 4. 함의 / Consequences

- **`mcp_server_forward.md`** — §8.1 I-D11 신설(largeResult), §8.2 `AskData` 항목 모양, §8a I-R1 에 streaming 실행과 `warning`.
- **`custom_report.md`** — I24 의 화면 알림 문단을 걷고 I-D11·I-R1 을 가리킨다.
- web_quvi 에는 남는 것이 없다.

## 5. 의도된 비대칭 / 예외

- `largeResult` 는 기준 이상에서만 선다 — 기준 아래의 항목에 `false` 를 적지 않는다. 모든 항목이 한 칸씩 길어지는 것을 피한다.
- `CallDataEndpoint` 는 `limit` 가 작아도 SQL 은 전부 돈다(원천이 전체 행 수를 미리 알면 page 만 건너뛴다). 호출이 싸지는 것이 아니라 힙이 안전해지는 것이다 — 그래서 도구 설명이 "자주 부르지 말고 SQL 을 좁혀라" 를 말한다.

## Appendix

### Changelog
- **2026-10-22** — 신규 작성.
