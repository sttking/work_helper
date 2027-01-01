# ivxzbl. quvi 는 답을 쓰지 않는다 — RESPONDENT·NODATA_RESPONDENT·CLASSIFY_INTENT·KILLJOY 와 WITH_RESPONSE 를 걷는다 — Decision Record

⚠️ **Partially superseded by ADR [r70v55](r70v55-there-is-no-dry-run-option.md)** (2026-11-14) — 결정 3 의 세 값: `DRY_RUN` 이 걷혀 `NO_EXECUTION`·`EXECUTE` 둘이다. 기본값 `EXECUTE` 와 session·재개 규칙은 그대로다.

⚠️ **Partially superseded by ADR [01qlmk](01qlmk-the-data-surface-fills-the-numbers-of-the-callers-answer.md)** (2026-10-30) — 결정 8 의 answer template(f-string) 평가기 걷기: 평가기는 데이터 표면 `MakeDataResponse` 의 엔진으로만 돌아온다(부른 쪽이 쓴 문장의 구멍을 채운다). 답 문장을 쓰는 node 는 여전히 없다.

⚠️ **Partially superseded by ADR [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)** (2026-10-23) — §2 결정 2(네 값은 enum 에 남기고 은퇴로 표시한다 — 편집기의 은퇴 행과 새로 켜기 거절)와 §4·§5 의 "enum 값은 남는다": 네 값은 enum 에서 지워졌고, 배포의 node 행·custom context·옛 실행 기록에 남은 그 이름은 읽을 때 건너뛴다. 결정 12 의 결과(답 작성 node 를 고른 항목은 ORCHESTRATOR 에 실린다)는 그대로다 — 저장된 그 두 이름을 ORCHESTRATOR 로 읽는다.

⚠️ **Partially superseded by ADR [fjeyzg](fjeyzg-the-system-stops-converting-literals-the-agent-writes-code-values.md)** (2026-12-04) — 결정 7 의 `notices.codeMapping`: 정방향 해석이 없어 그 고지는 만들어지지 않는다. 나머지 결정은 그대로 유효하다.

> Date: 2026-10-23
> 영향 도메인: nl2sql_runtime · pipeline · conversation · mcp_server_forward · test_infrastructure · agent_custom_context · code_mapping · access_shaping · trace · quvibot · web_integration · config_binding
> 관계: [8ip7y9](8ip7y9-orchestrator-calls-agents-in-turn-and-keeps-results-in-one-turn.md) 결정 5(답은 orchestrator 가 쓴다)를 chat 화면 turn 에서 모든 turn 으로 넓힌다. [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) 결정 12(Orchestrator 는 데이터 표면의 client)와 nwb8mh·wnvaek 의 축(quvi 가 약속하는 것은 데이터다) 위에 선다. [0114](0114-answer-template-evaluated-in-quvi.md) 전부, [0173](0173-nl2sql-response-lists-every-sql-and-has-no-representative.md) 결정 4 의 `text`(답변)·`contextRelevance` 와 결정 10 의 답변 template, [0175](0175-nl2sql-result-store-keeps-first-page-and-rereads-the-rest.md) 결정 1 의 `WITH_RESPONSE` 답변 비대칭(답은 heap 의 full 결과로 센다), [0040](0040-supervisor-nl2sql-absorption.md) 의 classify/killjoy node 와 재개 판정의 `conversationContext` 프록시, [nwb8mh](nwb8mh-agent-test-does-not-grade-the-answer-sentence-it-locks-the-data-recipe.md) 결정 5 의 멀티턴 `WITH_RESPONSE`, [wnvaek](wnvaek-agent-test-drops-natural-language-outcome-kinds-zero-rows-and-sqlless-answers-are-the-orchestrators.md)·[0054](0054-agent-test-nonsql-outcome-kinds-and-deterministic-rubric.md) 의 반려(`REFUSES`)를 **대체한다**. [e7etyh](e7etyh-orchestrator-stays-an-nl2sql-node-and-takes-the-answer-writers-custom-context.md) 결정 2 의 대신 받기 규칙은 이어받는다.

## 1. 맥락 / Context

quvi 의 제품은 데이터 표면이다. 밖의 orchestrator(Claude · ChatGPT · 고객사 자체)와 chat 의 Orchestrator 가 MCP 로 quvi 를 불러 SQL 과 행을 받는다(m8qx2c). 그 행을 말로 옮기는 것은 받는 쪽의 일이다(8ip7y9 결정 5). 질문이 데이터에 물을 일인지 정하는 것도 받는 쪽의 일이다 — orchestrator 가 quvi 를 부르지 않으면 quvi 는 그 질문을 보지 않는다.

그런데 NL2SQL pipeline 에는 이 두 일을 quvi 안에서 하던 node 넷이 남아 있었다.

- **CLASSIFY_INTENT** — 질문이 범위 안인지 갈랐다. 재개 판정이 증거로 쓰던 `conversationContext` 도 채웠다.
- **KILLJOY** — 범위 밖 질문에 거절 문장을 썼다.
- **RESPONDENT** — 결과를 f-string answer template 으로 쓰고, quvi 가 그 값을 셌다(0114).
- **NODATA_RESPONDENT** — 0행·실패 결과를 말로 옮겼다.

이 node 들을 부르는 실행 option `WITH_RESPONSE` 가 REST·WS 의 기본값이었다.

Orchestrator 가 이끄는 chat turn 에서는 이 node 들이 이미 돌지 않았다(8ip7y9 결정 5·§5). 남은 자리는 Orchestrator 가 서지 않는 turn — sessionless 호출, MCP `AskData`, Agent Test — 인데, 거기서도 결과를 받는 쪽은 orchestrator 다. quvi 가 쓴 문장은 받는 쪽이 다시 자기 말로 쓰는 중간 산출물이었다. 그 문장을 위해 quvi 가 지던 비용은 컸다.

- answer template 의 값을 세려고 chat turn 이 결과 셀을 25만 개까지 heap 에 들었다(counting-answer heap 경로). column 별 합계도 따로 셌다 — streaming 누적, BigQuery 는 결과 table 에 aggregate query.
- 범위 판정 하나 때문에 session turn 마다 LLM 호출이 하나 더 섰다. 그 판정은 session 맥락을 이미 가진 orchestrator 의 판정과 겹친다.
- Agent Test 의 멀티턴은 다음 turn 맥락이 답 문장이라 turn 마다 답 작성 LLM 을 불렀다(nwb8mh 결정 5).
- nwb8mh·wnvaek 가 답 문장 채점과 자연어 종류를 걷은 뒤에도, 반려(`REFUSES`)는 KILLJOY 의 거절에 이름을 붙인 종류로 남아 있었다.

## 2. 결정 / Decision

제품 책임자가 내린 결정이다.

### pipeline

1. **quvi 는 답 문장을 쓰지 않는다.** CLASSIFY_INTENT·KILLJOY·RESPONDENT·NODATA_RESPONDENT 는 어떤 turn 에서도 돌지 않는다. 그 class·prompt builder·`PromptType` 항목과 seed prompt(`respondent`·`nodata_respondent`·`classify_intent` system/user·`killjoy`)를 걷는다. seed prompt 는 `prompts.yaml` 에서 빠졌으므로 기동이 그 `seed` 행을 비활성으로 내린다([rrrewd](rrrewd-product-owned-context-is-reset-every-boot.md)).
   - pipeline 은 ORCHESTRATOR(chat 화면 session 의 새 turn 만) 또는 TABLE_SELECTOR(optional) → SQL_AGENT(required)이고, 그 뒤에 LABEL(optional)이 돈다. 답 문장을 쓰는 node 는 없다.
2. **`PipelineNodeType` 의 네 값은 남기고 은퇴로 표시한다.** 배포된 `quvi_node_config` 행은 `@Enumerated(STRING)` 이고, custom context 의 node 집합과 옛 trace 의 node 이름도 이 값을 든다 — 값이 없어지면 그 행을 읽지 못한다.
   - 네 값은 optional 이 되어 seed·back-fill 이 심지 않는다. `isRetired()` 가 참이다 — `RUBRIC_DRAFT`·`NOTE_GENERATE` 도 같다.
   - node 편집기는 은퇴한 node 를 저장된 행이 있을 때만 보이고 "retired — nothing runs it" 을 단다. 새로 켜는 것은 거부한다.

### 실행 option 과 응답

3. **`sqlExecutionOption` 은 `NO_EXECUTION`·`DRY_RUN`·`EXECUTE` 셋이고, 기본값은 어디서나 `EXECUTE` 다.**
   - REST `/nl2sql`·WS `/ws/nl2sql` 에서 생략하면 `EXECUTE` 다.
   - session 경로는 `EXECUTE` 로 고정이다.
   - 되물음 재개는 대기 turn 의 option 을 쓰고, 없으면 `EXECUTE` 다.
   - MCP `AskData` 에는 option 인자가 없다.
4. **`WITH_RESPONSE` 를 실은 요청은 400 이다.** 문장은 "sqlExecutionOption WITH_RESPONSE 는 더 이상 지원하지 않습니다 — EXECUTE 를 쓰세요(SQL 과 행은 같고, 답 문장은 만들지 않습니다)." 다. REST 는 HTTP 400 의 `ErrorResponse.message`, WS 는 status 400 인 error frame 의 `body.error` 에 싣는다.
   - 저장된 state(재개 checkpoint)의 `WITH_RESPONSE` 는 `EXECUTE` 로 읽는다.
   - 걷은 key(`contextRelevance`·`answerCountsAllRows`, 항목의 `tablePipe`·`columnTotals`)를 든 옛 checkpoint 도 그대로 읽힌다.
5. **응답의 `text` 는 quvi 가 할 말이 있을 때만 선다.**

   | turn | `text` |
   |---|---|
   | 오류(`TASK_STATE_FAILED`) | 오류 문구 |
   | 되물음(`TASK_STATE_INPUT_REQUIRED`) | 되묻는 질문 |
   | Orchestrator 가 이끈 chat turn | Orchestrator 의 답 |
   | SQL agent 가 tool 호출 없이 끝냈다(DirectAnswer — deep_think 로 끝내거나 SQL 없이 끝낸 경우) | 그 agent 자신의 글 |
   | SQL 시도가 모두 실패했고 위의 글이 없다 | 고정 문구 "SQL 실행이 모두 실패했습니다." — `status` 는 `TASK_STATE_COMPLETED` 그대로 |
   | 그 밖 | 없음 |

6. **`contextRelevance` 를 응답에서 걷는다.** 그 값을 정하던 것은 CLASSIFY_INTENT 하나였다.
7. **`notices.codeMapping` 은 응답 조립이 만든다** — 실행한 SQL 의 정방향 Code Mapping 해석에서. 어느 node 가 돌았는지, 결과가 있는지와 무관하다. wire 모양은 그대로다.
8. **답을 세려고 결과를 heap 에 들지 않는다.**
   - 모든 turn 이 inline 임계(`app.nl2sql.result-inline-threshold-rows`)에서 큰 결과를 흘린다.
   - `app.nl2sql.counting-answer-heap-cells`(`NL2SQL_COUNTING_ANSWER_HEAP_CELLS`)를 걷는다. `@Value` 로만 읽던 값이라 아직 설정한 배포에서도 무시될 뿐이다.
   - column 별 합계(streaming 누적, BigQuery 결과 table 의 aggregate query)와 answer template(f-string) 평가기를 걷는다.
9. **설정 knob 을 걷는다** — node_override 의 `fstringEnabled`·`carryAgentAnswer`. 그 key 가 든 저장된 JSON 은 그대로 읽히고 key 는 무시된다. 옛 column `universe_config.respondent_fstring_enabled` 는 남고, 기동 이행이 값을 옮기지 않고 비운다. Liquibase changeset 은 없다.

### 대화와 재개

10. **session 이력은 답 없는 turn 도 싣는다** — 질문만으로.
    - Orchestrator 의 대화 seed 도 그 turn 을 싣는다. 지어낸 assistant 줄은 넣지 않는다.
    - SQL agent 의 다음 turn seed 는 종전대로 질문 + SQL 재생이다.
    - Orchestrator 가 이끈 chat turn 은 지금처럼 Orchestrator 의 답을 저장한다.
11. **`conversationContext` 는 sessionless 호출자의 field 로 남는다.**
    - `sql_agent` prompt 의 `{user_intent}` 는 호출자의 `conversationContext` + 확정된 되물음 문답이다. LABEL 도 같은 글을 읽는다.
    - 재개 판정은 재개 진입이 세운 `resumed` 사실 하나로 한다. CLASSIFY_INTENT 가 채우던 `conversationContext` 를 증거로 삼던 프록시는 걷는다.
    - Orchestrator 는 조립됨 ∧ session ∧ 재개 아님일 때만 선다.

### custom context

12. **RESPONDENT·NODATA_RESPONDENT 를 고른 항목은 계속 ORCHESTRATOR 에 실린다**(e7etyh 결정 2 의 대신 받기 규칙). 그 두 node 는 새 항목에 선택지로 서지 않는다. CLASSIFY_INTENT·KILLJOY 만 고른 항목은 어디에도 실리지 않고, 고치려면 node 를 다시 골라야 한다. 은퇴한 node 가 살아 있는 node 와 함께 든 항목은 받아 준다.

### Agent Test

13. **기대 종류에서 반려(`REFUSES`)를 걷는다** — wnvaek 가 무데이터 등을 걷은 방식 그대로다.
    - 저장된 `REFUSES` 는 미선언으로 읽혀 SQL 산출로 채점되고, 시끄럽게 실패한다.
    - sheet·드롭다운·QuviBot card·`tools.yaml` 의 `enum` 에서 빠진다.
14. **멀티턴 session turn 은 `EXECUTE` 로 돈다.** 다음 turn 이 읽는 것은 답이 아니라 질문 + SQL 이다.
15. **turn-0 에 선언할 수 있는 종류는 되물음(`ASKS_CLARIFICATION`) 하나다.** 선언한 turn-0 은 여전히 session(turn 축) 경로로 돈다 — turn 별 종류 분류가 그 경로에만 있기 때문이다. classify/killjoy 가 session 에 걸려 있었기 때문이 아니다.

### 표면과 Trace

16. **MCP `AskData` 의 설명** — agent 는 SQL 과 행을 돌려주고 답 문장을 쓰지 않는다. `text` 는 agent 가 SQL 없이 끝낸 자기 글, 되묻는 질문, 오류에만 선다.
17. **Trace** — 네 node 이름과 은퇴한 건너뜀 사유의 i18n label 은 남긴다. 옛 trace 가 제 이름으로 읽혀야 한다. `NodeSkipReason` 의 `ON_TOPIC`·`OFF_TOPIC`·`CANCELLED`·`HAS_DATA`·`ALL_FAILED`·`NOT_WITH_RESPONSE` 는 code 에서 걷는다.

### 버린 접근

- **CLASSIFY_INTENT 를 거절용으로만 남기기.** 거절은 orchestrator 가 내리는 결정이다 — quvi 를 부를지 말지를 정하는 쪽이 그쪽이다. quvi 안에 두 번째 판정자를 두면 이미 내린 결정을 다시 따지는 것이고, 그 판정에는 orchestrator 가 이미 가진 session 맥락이 필요하다.
- **`WITH_RESPONSE` 를 `EXECUTE` 의 alias 로 남기기.** 이름이 거짓말을 한다 — 호출자는 오지 않는 `text` 를 기다린다. 400 은 한 번에 알린다.
- **SQL agent 가 요약을 쓰게 하기.** 그것은 loop 안으로 들어온 RESPONDENT 다.

## 3. 근거 / Why

nwb8mh·wnvaek 와 같은 축이다 — quvi 가 orchestrator 에게 약속하는 것은 데이터다. 맞는 SQL 을 짜고 맞는 행을 내면 quvi 의 일은 끝난다. 행을 말로 옮기는 것도, 이 질문이 데이터에 물을 일인지 정하는 것도 결과를 받는 쪽이 한다. 두 일을 quvi 안에 두면 같은 결정을 두 곳이 내린다. orchestrator 가 맡긴 질문을 quvi 가 범위 밖이라 거절할 수 있고, orchestrator 가 다시 쓸 문장을 quvi 가 먼저 쓴다.

잃는 것은 둘이다.

- **orchestrator 없이 quvi 를 직접 부르던 호출자는 답 문장을 잃는다.** 남는 것은 SQL·행·되물음·오류다. 답 문장이 필요하면 그 호출자가 orchestrator 를 둔다 — quvi 가 겨냥하는 배치가 그것이다(m8qx2c).
- **범위 밖 질문을 막던 gate 를 잃는다.** sessionless 호출에는 원래 없었다(0040 §5). session 에서는 orchestrator 가 부르지 않는 것이 gate 다. Orchestrator 가 서지 않는 session turn(chat 화면 밖의 session, 익명 배포·MCP 서버가 꺼진 배포의 chat — m8qx2c 결정 14)에서는 범위 밖 질문도 SQL agent 에 닿는다. SQL agent 가 SQL 없이 끝내면 그 글이 `text` 로 나간다.

얻는 것은 셋이다. chat turn 이 결과를 heap 에 들지 않는다. session turn 마다 서던 분류 LLM 호출과 결과가 있는 turn 마다 서던 답 작성 LLM 호출이 사라진다. Agent Test 의 멀티턴이 production chat 과 같은 `EXECUTE` 로 돈다.

## 4. 함의 / Consequences

- **외부 wire 동작이 바뀐다(B2B 호출자).**
  - 정상 완료한 turn 에 `text` 가 없다. `text` 를 답으로 쓰던 호출자는 `sqls` 의 행을 읽어야 한다.
  - `sqlExecutionOption` 을 생략하면 `EXECUTE` 다(종전 `WITH_RESPONSE`). SQL·행은 같고 답 문장만 없다.
  - `WITH_RESPONSE` 를 명시하면 400 이다.
  - 응답에 `contextRelevance` 가 없다.
  - MCP `AskData` 의 설명이 바뀐다.
- **heap** — chat turn 이 셀 25만 개까지 heap 에 들던 경로가 없어진다. 어느 turn 이든 결과를 inline 임계까지만 heap 에 든다.
- **session 이력의 모양** — 답 없는 turn 이 질문만으로 실린다.
- **enum 값은 남는다** — 은퇴한 값을 든 저장 행·custom context·옛 trace 는 그대로 읽힌다.
- **changeset 없음** — 옛 column 은 남고 기동 이행이 비운다. node_override 의 옛 key 는 읽을 때 무시된다.
- **spec**
  - **`nl2sql_runtime.md`** — 실행 순서, `text` 표, option 셋과 기본값·400, heap 천장(I5 의 답변 비대칭과 I15 답변 template 을 걷는다), `contextRelevance`, 재개 판정, `{user_intent}`.
  - **`pipeline.md`** — node 표와 은퇴 표시, 편집기의 은퇴 node.
  - **`conversation.md`·`web_integration.md`** — 이력의 답 없는 turn, 한 turn 의 node 열.
  - **`mcp_server_forward.md`** — `AskData` 의 설명.
  - **`test_infrastructure.md`** — 반려를 걷고, I30(모든 turn 은 `EXECUTE`)·I43(turn-0 은 되물음 하나, session 경로의 이유).
  - **`agent_custom_context.md`** — 대신 받기는 남고 새 선택지에서 빠진다. 은퇴 node 만 고른 항목.
  - **`code_mapping.md`** — RESPONDENT·NODATA_RESPONDENT 에 걸린 절을 걷고, `notices.codeMapping` 은 응답 조립이 만든다.
  - **`access_shaping.md`** — 실행 option 목록.
  - **`trace.md`** — plan 이 대조하는 node 열, 은퇴 사유의 label.
  - **`quvibot.md`** — `fstringEnabled`.
  - **`config_binding.md`** — counting-answer knob.
- **knowledge-storage** — merge 뒤 `/product-spec-sync` 로 PRODUCT_ARCHITECTURE 를 갱신한다.

## 5. 의도된 비대칭 / 예외

- **은퇴한 node 는 enum 에 남고 실행에는 없다.** 저장된 행·custom context·옛 trace 를 읽기 위해서다. 새로 켜는 것은 편집기가 막는다.
- **`WITH_RESPONSE` 는 요청에서는 400 이고 저장된 state 에서는 `EXECUTE` 다.** 요청은 지금 넣는 입력이라 거부해 알린다. checkpoint 는 이미 시작된 turn 이라, 읽지 못하면 대기 turn 을 잃는다.
- **SQL 시도가 모두 실패한 turn 은 `TASK_STATE_COMPLETED` 에 고정 문구다.** 시도마다의 실패는 `sqls` 항목의 `error` 가 말한다. 문구는 `text` 가 빈 완료를 "행 없이 성공" 으로 읽지 않게 둔다.
- **은퇴한 답 작성 node 를 고른 기존 항목은 ORCHESTRATOR 에 실리고, 새 항목은 그 node 를 고를 수 없다.** 기존 항목의 지시가 업그레이드만으로 조용히 빠지지 않게 하면서, 아무것도 돌지 않는 자리를 새로 고르게 두지 않는다.

## Appendix

### Changelog
- **2026-10-23** — 신규 작성.
