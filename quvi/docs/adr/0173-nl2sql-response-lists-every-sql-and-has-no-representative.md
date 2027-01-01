# 0173. nl2sql 응답은 SQL 을 전부 순서대로 싣고 대표를 두지 않는다 — 한 JSON 을 REST·WS·MCP·A2A 가 같이 낸다 — Decision Record

⚠️ **Partially superseded by ADR [p5n2fz](p5n2fz-askdata-is-asynchronous-and-the-a2a-door-is-closed.md)** (2026-10-21) — §2 결정 9 의 A2A v1.0 진입(경로·Agent Card·task)과 버린 접근 (라) 의 "비동기 창구는 A2A task 하나" 는 걷혔다. 비동기 시작·상태 조회는 MCP 데이터 표면의 `AskData`·`GetAnswer`·`CancelAnswer` 가 한다. 한 JSON 을 모든 channel 의 정본으로 두는 결정과 `status` 의 A2A 표기는 그대로 유효하다.

⚠️ **Partially superseded by ADR [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md)** (2026-10-23) — §2 결정 4 의 `text`(WITH_RESPONSE 자연어 답변)와 `contextRelevance`, 결정 10 의 답변 template(I15) 항목: quvi 는 답 문장을 쓰지 않는다. `WITH_RESPONSE` 는 400 이고, `text` 는 오류 문구·되묻는 질문·Orchestrator 의 답·SQL agent 가 SQL 없이 끝낸 자기 글·고정 문구 "SQL 실행이 모두 실패했습니다." 에만 선다. `contextRelevance` 는 응답에서 빠졌다. 결정 4 의 나머지 최상위 field 와 SQL 목록·대표 없음은 그대로 유효하다.

⚠️ **Partially superseded by ADR [w4c7bn](w4c7bn-an-interrupted-workflow-of-an-unwatched-entry-is-carried-on.md)** (2026-11-17) — §2 결정 6 의 "고아 turn 은 `error` 로 정리만 한다": 이어 가는 진입(질문의 답 Workflow)의 중단된 turn 은 정리하지 않고 이어 돈다. 끝난 turn 은 잇지 않고, 대기 turn 은 명시했을 때만 잇는다는 나머지는 그대로 유효하다.

⚠️ **Partially superseded by ADR [m3q8xd](m3q8xd-a-person-continues-an-interrupted-nl2sql-turn-by-naming-it.md)** (2026-11-17) — §2 결정 6 의 "끝난 turn 은 잇지 않는다" 중 실행이 죽어 정리된 error turn: 호출자가 그 workflowId 를 대면 이어 간다. 실패로 끝난 error·cancel 은 그대로 잇지 않고, 대기 turn 은 명시했을 때만 잇는다는 것도 그대로 유효하다.


⚠️ **Partially superseded by ADR [fjeyzg](fjeyzg-the-system-stops-converting-literals-the-agent-writes-code-values.md)** (2026-12-04) — 결정 4 의 `notices.codeMapping`: 정방향 해석 고지는 응답에서 빠졌다(`notices{access, attachments}`). 결정 4 의 나머지 field 와 SQL 목록·대표 없음은 그대로 유효하다.

> Date: 2026-09-26
> 영향 도메인: nl2sql_runtime · mcp_server_forward · a2a_server(신규) · conversation · chat_workspace · ui_glossary · access_shaping · web_integration · test_infrastructure · sql_eval · gold_digger · chat_workspace · query_breakdown · pipeline · code_mapping · proxy · unstructured_eval · auth_and_roles · config_binding · web_transport
> 관계: [0020](0020-hitl-state-on-external-nl2sql.md) 의 additive `status`·하위호환 field 유지를 대체한다. [0046](0046-sql-result-carrier-source-type-and-custom-wire-cutover.md) 결정 E 가 예정한 sunset 을 집행한다. [0158](0158-data-plane-is-the-nl2sql-wire-over-mcp.md) 결정 1·6·8(REST 1:1 대응 도구, 암묵 재개, 응답 모양)을 대체한다. [0082](0082-durable-turn-resume-scope.md) 의 error turn·고아 turn 이어받기를 대체한다(대기 turn 복원은 유효). [0149](0149-chat-capabilities-are-a-role-floor-the-deployment-sets.md) 의 과정 탭 자리(`sqlSteps`)의 뜻과 두 부모를 바꾼다.

## 0. 요약 / TL;DR

응답의 단일 `sql`(대표 하나)을 없애고, 한 질문이 시도한 SQL 을 **실패까지 전부 순서대로** `sqls` 에 싣는다.
대표는 없다. 각 SQL 은 변환 전·권한 적용 전·실행 가능 본문, column, 결과(작으면 inline · 크면 행 경로),
실패 code 를 따로 든다. 이 JSON 하나를 REST·WebSocket·MCP(`structuredContent`)·A2A(Artifact 의 data part)가
그대로 낸다. `?lro`·`/nl2sql/resume`·`/workflow/{workflowId}/result` 는 없어진다. A2A v1.0 진입을 새로 연다.
turn 을 잇는 것은 모든 진입에서 명시한 대기 turn 뿐이고, 끝난 turn 은 잇지 않고 그 SQL 을 다음 turn 맥락에 재생한다.

## 1. 맥락 / Context

- **대표 선정이 틀린 SQL 을 내보냈다.** 대표는 "행이 나온 마지막 시도, 없으면 마지막 시도" 였다.
  NO_EXECUTION/DRY_RUN 에서는 성공한 시도가 실행 이력에 아무것도 남기지 않고 실패한 시도만 error 행을 남겨,
  compile 에 실패한 SQL 이 응답 `sql`·`unshapedSql`·`authoredSql` 로 나갈 수 있었다(code review
  `intent_nl2sql_runtime_001`). 같은 이력을 읽는 GoldDigger 판정·저장 시퀀스에도 실패한 시도가 섞였다.
- **대표라는 개념이 실체와 맞지 않는다.** deep_think(탐색 mode)에서 RESPONDENT 는 tool history 전체를 읽고
  답한다 — "답을 낸 SQL" 이 없다. web_quvi 화면도 중간 SQL 을 과정 SQL 탭으로 모두 보여 준다. 대표는 응답에
  field 가 하나뿐이라서 생긴 선택이었다.
- **I6 의 "단일 field 는 영구" 는 외부 호출자를 전제로 했다.** `/nl2sql` 을 직접 부르는 B2B partner·NO_EXECUTION
  hand-off gateway 가 그 전제였는데, 지금 배포된 외부 호출자는 없다. 같은 이유로 ADR 0046 결정 E 가 한시로
  남긴 행 객체 wire(`[{column: value}]`)와 ADR 0133 이 남긴 옛 이름 `rls`·`rlsNotices` 도 붙들 이유가 없어졌다.
- **quvi 는 orchestrator 의 nl2sql sub-agent 로도 불린다.** MCP data 평면은 REST JSON 을 text block 하나에
  문자열로 넣어 돌려주고 있었고(`structuredContent`·`outputSchema` 미사용), A2A 진입은 없었다.
- **`?lro` 는 LRO 가 아니었다.** 요청은 끝날 때까지 붙잡혀 있고, 큰 결과만 page 로 떼어 받는 것이었다.
  진짜 LRO(작업 handle 을 곧바로 받고 상태를 조회)는 A2A task 가 그 모양이다.

외부 참조: Databricks Genie(`attachments[]`+`statement_id`, 결과는 참조로 page 조회), Snowflake Cortex
Analyst(typed `content[]`, 결과 없음)·Cortex Agents(inline data+statement handle), Google Conversational
Analytics(message stream, inline data+job ref, A2A 노출), AWS Bedrock `GenerateQuery`(`queries[]`), MCP
(`structuredContent`+`outputSchema`, `isError`), A2A v1.0.1(Artifact parts `data`/`url`, `TASK_STATE_*`,
`SendMessage` 기본 blocking·`returnImmediately`).

## 2. 결정 / Decision

1. **`sqls` 목록.** 한 질문이 시도한 SQL 을 시도 순서대로 싣는다. **실패도 싣는다.** 대표를 두지 않는다.
   항목의 `index` 는 결과 저장소의 실행 번호(`exec:<i>`)와 같은 번호다. 역할로 구분되는 것은 federation 뿐이다 —
   extraction SQL 은 `loadName` 을 들고, assembly SQL 은 load name 을 읽는다. Note catalog 조회도 ExecuteSql 시도라
   항목이다 — 답이 실제로 읽은 결과이기 때문이다. 항목은 어디서 돌았는지(DB Source 자리, 또는 Note catalog)를 든다.
2. **항목 field.** `index` · `generatedSql`(agent 가 쓴 본문, 변환 전) · `unshapedSql`(이름 해석·Code Mapping 후,
   access shaping 전 — 저장·재실행 형태) · `executableSql`(변환을 다 마친 본문 — NO_EXECUTION 에서는 호출자가
   실행할 본문) · `universeSourceId`(돈 DB Source 자리) · `noteCatalog`(Note catalog 조회면 true) · `loadName` ·
   `columns[]{name,label,type,physicalType}`(`type` 은 표시 type, `physicalType` 은 소스가 말한 type) ·
   `result{rowCount, rows | ref}` · `execTimeMs` · `rewrites` · `queryBreakdown` · `error{code,message}`.
   `error.code` 는 ExecuteSql tool 응답이 agent 에게 이미 돌려주는 값을 그대로 쓴다 — `compile_failed`·
   `dry_run_failed`·`access_rejected`·`access_column_denied`·`cross_source_not_supported`·`predicted_timeout`·
   `extraction_too_large`·`assembly_failed`·`note_catalog_over_budget`·`SQL_EXECUTION_ERROR`·`PRECONDITION_NOT_MET`·
   `INTERNAL_ERROR`·`ARGS_PARSE_ERROR`(인자를 읽지 못한 호출도 시도다). `execTimeMs` 는 실패 항목도 든다.
3. **행.** column header 한 번 + 행 배열(`[[v1, v2], …]`) — 결과 carrier 와 같은 모양이다(ADR 0046 결정 E
   sunset). 한 SQL 의 행은 `rows` 로 전부 inline 이거나 `ref{href, pageSize}` 로 전부 lazy 다. inline 행 수의 임계는
   **turn 전체의 합** 에 건다 — 마지막 항목부터 앞으로 채워 합이 임계를 넘는 항목부터 lazy 다. 항목마다 임계를 걸면
   항목 수만큼 한 응답이 커져 WebSocket frame 상한을 넘는다. 임계는 항상 적용한다(`?lro` 폐지). 행 경로는 `GET /workflow/{workflowId}/sqls/{index}/rows?offset&limit`.
   `/workflow/{workflowId}/result` 는 과도기 없이 없앤다. 행이 나온 SQL 은 **전부** 행을 남긴다 — 마지막이 아닌
   실행의 행을 회수하던 것을 멈춘다.
4. **최상위.** `workflowId` · `sessionId`(session mode) · `status` · `question` · `text`(WITH_RESPONSE 자연어
   답변, 실패 문구) · `reQuestionMessage`(되물음일 때만) · `sqls` · `notices{access, codeMapping, attachments}` ·
   `sqlExecTimeMs`(항목 합, 실패 포함) · `toolCallCounts` · `totalToolCalls` · `totalTokens` · `noteCatalogRead` ·
   `toolCallSteps`(요청한 내부 호출자에게만) · `contextRelevance` — 측정값은 묶지 않고 최상위에 둔다. `question` 은
   turn 의 원 질문이다 — 되물음에 답한 발화가 아니다. `sqls` 는 turn 전체(되물음 재개 전 시도 포함)이고 도구 호출
   집계는 이번 호출분이다(agent-test 가 되물음 turn 과 답한 turn 을 따로 채점).
   `success`·`currentTool`·`sql`·`authoredSql`·`unshapedSql`·`columnMetadata`·`resultData`·
   `rowCount`·`resultRef`·`rls`·`rlsNotices` 는 없어진다. placeholder 목록은 싣지 않는다 — quvi 가 Request
   Attribute 로 채우고(ADR 0161) `deny` 가 거부하며(ADR 0162), 못 채운 token 은 `executableSql` 본문에 그대로 보인다.
5. **`status` 는 A2A v1.0 표기다** — `TASK_STATE_COMPLETED` · `TASK_STATE_INPUT_REQUIRED` · `TASK_STATE_FAILED`
   · `TASK_STATE_CANCELED`. 뜻은 종전 `completed`/`input-required`/`failed`/`canceled` 와 1:1 이다.
6. **재질문은 그대로 `ReQuestion`(되묻는 text 하나)이다.** human in the loop 의 공통분모는 "멈춤 상태 + 되묻는 text"
   다 — A2A 는 `INPUT_REQUIRED` + `status.message`, 선택지 구조는 규격에 없다. 선택지 구조(Claude Code
   `AskUserQuestion` 모양)는 검토했으나 들이지 않았다(버린 접근 (바)).
   **재개는 모든 진입에서 명시적이다.** 대기 turn 은 호출자가 가리킬 때만 잇는다 — REST·WebSocket·MCP 는
   `workflowId`, A2A 는 `taskId`, 채팅은 화면이 대기 메시지의 workflowId 를 붙인다. 명시 없이 새 질문이 오면 대기
   turn 을 `TASK_STATE_CANCELED` 로 끝내고 새 turn 을 시작한다(실행 중 turn 은 cancel-and-replace). 잇는 사람은 그
   turn 의 소유자여야 한다. **끝난 turn(error·중단)은 잇지 않는다** — classify 의 재시도 판정과 checkpoint 흡수를
   걷고, 그 turn 이 남긴 성공 SQL 을 다음 turn 맥락에 재생한다(I12) — "계속해" 는 새 turn 이 앞 조회를 보고 잇는다.
   고아 turn 은 `error` 로 정리만 한다.
7. **진입.** `POST /nl2sql` 은 남긴다 — WebSocket 이 막힌 배포에서 web_quvi 채팅이 쓰는 동기 진입이다. `?lro`
   인자와 `POST /nl2sql/resume` 은 없앤다(호출처 없음). 대기 turn 은 `workflowId` 를 실어 `/nl2sql` 을 다시 불러
   잇는다(결정 6). 중단은 turn(`POST /nl2sql/{workflowId}/stop`)과 session 둘 다 받는다 — 채팅 화면은 진행 중 turn 의
   번호를 모를 수 있어(첫 frame 전, HTTP 모드) session 에 건다. 둘 다 소유 검사를 한다.
8. **MCP data 평면.** 도구는 `Nl2sql(question, sessionId?, workflowId?)`(`workflowId` 는 되물음에 답할 때) ·
   `GetResultPage(workflowId, index, offset?, limit?)`.
   `Nl2sql` 결과는 이 JSON 을 `structuredContent` 로, 같은 JSON 을 직렬화한 text block 하나를 `content` 로
   낸다. `outputSchema` 를 선언한다. `isError` 는 도구 실행 자체의 실패뿐이다 — 답이 `TASK_STATE_FAILED` 인 것은 답이다. `resource_link` 는 쓰지 않는다 — `resources`
   capability 를 열어야 하고, 행 경로는 REST 라 MCP client 가 못 부른다.
9. **A2A v1.0 진입을 연다** — JSON-RPC binding, 경로 `/a2a/nl2sql`, Agent Card `/.well-known/agent-card.json`.
   인증은 MCP data 평면과 같다(API key + 매 호출 `X-Quvi-User-Id`). task id = workflowId, context id =
   sessionId. `SendMessage` 는 기본 blocking 이고 `returnImmediately` 면 task 를 곧바로 돌려주며 `GetTask` 로
   조회한다 — 이것이 quvi 의 LRO 다. REST 에 별도 비동기 진입을 두지 않는다. `ListTasks` 도 둔다(v1.0 필수 —
   blocking 응답을 놓친 호출자가 task 를 되찾는 길이다). 결과는 Artifact 하나의 `data` part 에 이 JSON 을 싣고,
   행이 lazy 인 항목마다 `url` part(외부에서 부를 수 있는 행 경로의 절대 URL)를 더한다 — A2A 규격이 큰 결과에 두는
   자리다. 되물음은 `TASK_STATE_INPUT_REQUIRED` 로 멈추고 같은 task id 의 message 가 잇는다. streaming·push
   notification 은 선언하지 않는다. 켜고 끄는 것은 MCP 와 같은 `quvi.mcp-server.enabled` 하나다. 실행 상한을 넘기고도
   진행 중으로 남은 task(instance 가 도중에 죽음)는 `TASK_STATE_FAILED` 로 보고하고 그때 회수한다. task 로 보이는 것은
   A2A 로 시작한 turn 뿐이다. Agent Card 의 외부 주소는 이미 있는 공개 URL 설정을 쓴다.
10. **SQL 을 하나로 전제하던 소비처도 대표 없이 동작한다.**
    - 다음 turn 재생(I12): 성공한 SQL 전부를 시도 순서대로 재생한다(Note catalog 조회 포함). char 예산을 넘으면 오래된
      turn 부터 통째로 뺀다.
    - 답변 template(I15): 성공한 SQL 의 결과 전부가 `TableN` 이다(Note catalog 조회 포함) — 이미 그렇게 동작했고,
      실패 시도의 error 행이 표로 섞이던 것만 뺀다.
    - **마지막 성공 항목** = 행이 나온 성공 항목 중 마지막, 없으면 성공 항목 중 마지막(Note catalog 포함 — 종전 대표에서
      실패만 뺀 것). 한 항목만 보여야 하는 자리가 이것을 쓴다.
    - Column Label: LLM 이 라벨하는 것은 지금처럼 **마지막 성공 항목 하나** 다(배포된 prompt·응답 schema 가 SQL 하나를
      전제한다). 다른 항목은 Semantic Layer·cache 로만 해소한다.
    - GoldDigger: 저장·보고서 신호는 지금처럼 turn 에 건다(`gold_digger.md` I23). 저장 요청의 index 는 자립 검사와
      제목 제안에만 쓴다. 판정 시퀀스는 성공한 **데이터** SQL 만 — Note catalog 조회는 gold 가 될 SQL 이 아니다.
    - web_quvi 채팅: `sqls[i]` 마다 탭 하나가 제 결과를 든다. 과정 SQL 이라는 구분은 없어진다 — 진행 중 frame 으로
      세운 탭은 최종 응답이 오면 걷고 항목 탭으로 바꾼다(사용자가 고친 탭은 남긴다). 채팅 자리 `sqlSteps` 는
      "항목 전부를 보이나, 마지막 성공 항목만 보이나" 가 된다 — 기본값 선은 그대로 ADMIN 이라 손대지 않은 배포의
      일반 사용자는 지금처럼 탭 하나를 본다. 항목은 최종 응답에 오므로 `streamMode` 부모를 뗀다(`sqlEditor` 는 남는다). 탭 구조는 이미 탭마다 SQL·결과를 들고 있어
      "마지막 과정 탭이 대표를 받아 답 탭이 된다" 와 "출처(turn 좌표)는 답 탭에만" 두 자리만 고친다. 출처는
      `workflowId + index` 이고 보고서·저장은 사용자가 고른 탭으로 한다. 이력에 목록 전체가 남아 다시 열어도 같은
      탭들이 선다. 탭 제목은 질문 + `(i/N)`, extraction 항목은 load name. 보고서 dataset 에 turn 질문(의도)을 붙이는
      것은 마지막 성공 항목뿐이다 — 중간 결과를 turn 질문의 답으로 오독하지 않게. lazy 행은 스크롤하면 다음 page 를
      받는다. 항목 tab 은 한 답의 묶음으로 tab 상한을 센다. DB 에서 다시 돌릴 수 없는 항목(DB Source 없음)은 재실행·SQL
      저장이 없고, 내보내기는 모든 항목에서 저장된 결과로 한다. 결과가 보관되지 않은 옛 답은 그렇다고 안내한다.
      `sqlSteps` 가 `streamMode` 에서 떨어지므로, HTTP 모드 배포의 운영자는 업그레이드만으로 한 답의 SQL 을 전부 보게
      된다 — 운영자 대상이라 받아들인다(ADR 0149 의 "업그레이드만으로 화면이 안 바뀐다" 의 예외).
    - agent-test: gold 는 SQL 하나 그대로다. pred 는 그 turn 의 **마지막 성공 데이터 SQL** 이다 — 종전 대표(행이 나온
      마지막 시도)에 가장 가깝고, 실패한 시도·Note catalog 조회가 pred 가 되는 일이 없다. Time 축은 turn 의 SQL 실행
      시간 합(`sqlExecTimeMs`, 실패 포함, 이번 호출분)이다.
11. **옛 turn 의 결과는 옮기지 않는다.** 이 변경 전 turn 은 결과를 대표 하나로 workflow 단위 자리에 적었다. 그 자리를
    읽는 경로가 없어지므로, 옛 turn 을 다시 열면 표·trace 의 결과·GoldDigger 검토 미리보기가 비고, 배포 직후 이어지는
    대화의 첫 꼬리질문은 직전 turn 을 재생하지 못한다. 저장된 질의·보고서는 SQL 본문을 제가 들고 있어 영향이 없다.

### 버린 접근

- **(가) 단일 field 를 두고 목록을 additive 로 더하기 (종전 I6).** 외부 호출자가 없어 지킬 대상이 없고, 대표 선정
  규칙이 남는 한 이번 결함이 그대로 남는다.
- **(나) type 으로 가르는 혼합 목록 (`content[]{type: text|sql|…}`, Cortex·Genie 형).** MCP `content` 의 type 은
  규격이 정한 종류뿐이라 `type: sql` 을 넣을 수 없고, 우리 JSON 은 어차피 `structuredContent` 로 나가 모양 제약이
  없다. quvi 응답에는 SQL 말고 섞을 종류가 사실상 없어 호출자가 걸러내는 일만 는다.
- **(다) web_quvi 비스트림 채팅을 quvi WebSocket 으로 옮기고 `POST /nl2sql` 폐지.** WAS routing 때문에 내부
  구간까지 Upgrade 가 막히는 배포가 있다(`web_transport.md` — QuviBot 이 WS·SSE 를 둘 다 두는 이유).
- **(라) REST 에 별도 비동기 진입(`202` + 상태 조회).** A2A task 가 같은 일을 표준 모양으로 한다. 비동기 창구를
  둘 두지 않는다.
- **(마) 공식 A2A Java SDK.** reference server 가 Quarkus 기반이고 Spring 연동이 없으며, community Spring 연동은
  v0.3 규격이다. 필요한 method 가 넷이라 JSON-RPC 를 직접 둔다.
- **(바) 재질문을 Claude Code `AskUserQuestion` 모양(질문 1–4개·선택지·multiSelect)으로.** human in the loop 의 업계
  표준 모양이 아니다 — A2A 는 멈춤 상태 + text, MCP elicitation 은 되묻는 channel 을 전제하고, agent framework 는
  payload 를 앱에 맡긴다. 들이면 tool 개명·배포 행 교체·선택지 화면·답을 발화로 합치는 규칙이 따라오는데, 지금
  `ReQuestion` 이 이미 공통분모 모양이다.
- **(사) 옛 turn 결과 이관.** changeset 은 schema 전용이고(`data_layer.md` I3), text_store 가 조각으로 나뉘어 SQL 로
  JSON 을 고칠 수 없다. 부팅 runner 나 옛 배치를 읽는 분기는 비용에 비해 얻는 것(옛 turn 다시 보기)이 작다.

## 3. 근거 / Why

- **대표를 없애는 것이 결함의 뿌리를 없앤다.** 실행 이력 하나가 시도(실패 포함)·답의 SQL 목록·대표 세 개념을 겸해
  왔다. 목록을 시도 전부로 정의하고 각 항목이 자기 실패를 들면, "어느 것을 보여줄까" 라는 선택 자체가 응답에서
  사라진다.
- **REST JSON 하나를 모든 채널의 정본으로 둔다.** MCP 는 `structuredContent`, A2A 는 `data` part 라는 "구조화
  JSON 한 덩어리" 자리를 규격으로 두고 있다. 그 자리에 같은 JSON 을 넣으면 채널마다 모양을 따로 설계하지 않아도
  되고, 종전 원칙(ADR 0158 "응답은 REST 와 같은 JSON")도 유지된다.
- **이름은 새로 짓지 않았다.** `unshapedSql`·`loadName`·`universeSourceId`·error code·`reQuestionMessage` 는 code·spec
  에 있던 이름이고, `status` 값은 A2A 의 것이다. `generatedSql`/`executableSql` 은 사용자가 정했다.
- **재개를 channel 마다 가른 이유.** 사람의 채팅에서 되물은 뒤의 다음 말은 거의 언제나 그 답이라 session 이 잇는
  것이 자연스럽다. program 호출자는 "이것이 저 되물음의 답" 을 밝힐 수 있고, A2A 는 그것을 규격으로 요구한다 —
  같은 session 의 다음 호출을 암묵으로 답으로 읽으면, 새 질문을 보낸 orchestrator 가 모르는 사이에 되물음의 답이 된다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md`** — I6 을 "SQL 목록, 대표 없음" 으로, I7 을 A2A v1.0 표기로 바꾼다.
  I14 는 번호가 실패한 시도까지 센다고 적고, 판정·저장 시퀀스는 성공한 SQL 만 읽는다. §4 응답 contract·결과 경로,
  §5 의 행 객체 wire·단일 `sql` mirror 비대칭을 걷는다. §6 의 비대표 행 회수를 걷는다.
- **`mcp_server_forward.md`** — §8.2 도구·응답을 결정 8 로, I-D6 을 명시 재개로.
- **`a2a_server.md`(신규)** — 결정 9.
- **`conversation.md`** — 재개 범위를 "명시한 대기 turn" 하나로(error·고아 이어받기 제거), I3(client 는 대기 turn 에 답할
  때 workflowId 를 보낸다), direct caller 재개, A2A.
- **`access_shaping.md`** — §5 옛 이름 목록에서 nl2sql 응답의 `rls`·`rlsNotices` 를 걷는다.
- **`web_integration.md`·`sql_eval.md`·`test_infrastructure.md`·`gold_digger.md`·`chat_workspace.md`·
  `query_breakdown.md`·`pipeline.md`·`code_mapping.md`·`proxy.md`·`unstructured_eval.md`·`auth_and_roles.md`** — 응답
  field 이름, 대표를 전제한 문구, Note catalog 항목, A2A 경로.
- **`config_binding.md`·`web_transport.md`** — `resultRef` → 항목의 `result.ref`, "LRO" 표현.

## Appendix

### 응답 예 (WITH_RESPONSE, federation)

```json
{
  "workflowId": "wf-3f2a9c1e",
  "sessionId": "s-7b1d",
  "status": "TASK_STATE_COMPLETED",
  "question": "지점별 올해 매출과 목표 대비 달성률",
  "text": "…",
  "sqls": [
    { "index": 0, "loadName": "sales",
      "generatedSql": "SELECT branch_id, SUM(amount) …", "unshapedSql": "…", "executableSql": "…",
      "columns": [{"name": "BRANCH_ID", "label": "지점", "type": "varchar", "physicalType": "VARCHAR"}, {"name": "AMT", "label": "매출", "type": "number", "physicalType": "DECIMAL"}],
      "result": {"rowCount": 42, "rows": [["B01", 1200.50], ["B02", 980.00]]},
      "execTimeMs": 310 },
    { "index": 1, "loadName": "targets",
      "generatedSql": "SELECT …", "unshapedSql": "…", "executableSql": "…",
      "error": {"code": "SQL_EXECUTION_ERROR", "message": "ORA-00904: …"} },
    { "index": 2, "loadName": "targets", "generatedSql": "…", "unshapedSql": "…", "executableSql": "…",
      "columns": […], "result": {"rowCount": 42, "rows": […]}, "execTimeMs": 120 },
    { "index": 3,
      "generatedSql": "SELECT s.branch_id, … FROM sales s JOIN targets t …", "unshapedSql": "…", "executableSql": "…",
      "columns": […],
      "result": {"rowCount": 5200, "ref": {"href": "/workflow/wf-3f2a9c1e/sqls/3/rows", "pageSize": 1000}},
      "execTimeMs": 45 }
  ],
  "notices": {"access": [], "codeMapping": ["'서울' → 'SEL'"], "attachments": []},
  "sqlExecTimeMs": 475, "totalToolCalls": 9, "toolCallCounts": {"ExecuteSql": 4, "GetTableSchema": 2}, "totalTokens": 24310, "noteCatalogRead": false
}
```

### 되물음 예

```json
{
  "workflowId": "wf-91c0",
  "status": "TASK_STATE_INPUT_REQUIRED",
  "question": "매출 보여줘",
  "reQuestionMessage": "어느 기간의 매출을 볼까요? (예: 올해, 지난달)",
  "sqls": []
}
```

### Changelog
- **2026-09-26** — 신규 작성.
- **2026-09-27** — 2차 검토 반영: 재개는 모든 진입에서 명시(error·고아 이어받기 제거, 끝난 turn 은 맥락 재생), 측정값 최상위, 마지막 성공 항목 정의, session 단위 중단, DB 재실행 불가 항목, tab 묶음 상한, A2A task 범위.
- **2026-09-27** — 검토 반영: 재질문은 `ReQuestion` 유지, program 진입의 명시 재개, Note catalog 항목, 옛 turn 결과 이관 없음, A2A `ListTasks`·`url` part·스위치·고아 task.
