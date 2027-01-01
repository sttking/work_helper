# 8ip7y9. chat turn 의 맨 위에 Orchestrator 를 둔다 — agent 를 차례로 부르고, 결과는 그 turn 하나에 쌓는다 — Decision Record

⚠️ **Partially superseded by ADR [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md)** (2026-10-20) — §2 결정 1·3·4·7·9: Orchestrator 는 NL2SQL 의 node 가 아니라 데이터 표면(MCP)의 client 다. 데이터 도구는 데이터 표면이 광고한 것이고, 맡긴 질문은 그 답 자신의 workflow 로 돈다. 버린 접근 "AskData 마다 별도 workflow" 는 표마다 자기 좌표를 드는 것으로 풀렸다.

⚠️ **Partially superseded by ADR [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md)** (2026-10-23) — §2 결정 5 의 "RESPONDENT·NODATA_RESPONDENT 는 건너뛴다(`ORCHESTRATED`)" 와 §5 의 RESPONDENT 표기 규칙·CLASSIFY_INTENT·KILLJOY 비대칭: 그 네 node 는 어떤 turn 에서도 돌지 않는다 — quvi 는 답 문장을 쓰지 않고, 범위 밖 질문은 orchestrator 가 quvi 를 부르지 않는 것으로 거른다. 답은 orchestrator 가 쓴다는 결정 5 의 본체는 그대로이고, Orchestrator 가 서지 않는 turn 에도 같다 — 그 turn 의 답은 결과를 받는 쪽이 쓴다.

> Date: 2026-10-19
> 영향 도메인: pipeline · nl2sql_runtime · chat_workspace · custom_report · ui_glossary
> 관계: [0040](0040-supervisor-nl2sql-absorption.md) 이 걷은 "NL2SQL 위의 layer" 를 다른 조건으로 다시 세운다. 0040 이 걷은 이유(이중 상태·이중 registry·응답 미러)는 이 결정에서도 그대로 피한다.

## 1. 맥락 / Context

사용자는 "DB 에서 데이터를 가져와 그걸로 보고서를 만들어 줘", "이 대상들 중 누가 다음 달 넘어갈지 봐 줘" 처럼 여러 agent 를 차례로 거쳐야 하는 일을 chat 에 한 번에 말한다. 이것은 한 turn 을 어느 agent 에 보낼지 고르는 분류 문제가 아니다 — 데이터를 먼저 얻고, 그 결과를 들고 다음 agent 를 부르는 순서의 문제다.

지금 구조에는 그 순서를 지는 자리가 없다.

- 실행 순서는 PipelineType 마다 code 에 고정돼 있다(`pipeline.md` I4). SQL agent 는 NL2SQL, 보고서 agent 는 ANALYTICS 에 있고 둘 위에는 아무것도 없다.
- chat 은 입력의 대상을 발화가 아니라 화면의 편집 상태로 정한다(`chat_workspace.md` I6).
- 분류 node(CLASSIFY_INTENT)는 turn 하나를 한 갈래로 보낼 뿐 갈래를 잇지 못하고, 끄고 쓰는 배포도 있다.

그래서 agent 를 잇는 일이 각 agent 에 붙는 도구로 따로따로 시도됐다 — SQL agent 가 보고서 agent 에게 넘기는 도구(실행은 브라우저가 한다), 보고서 agent 가 도구 안에서 NL2SQL 전체를 기다리는 도구, 분석 계산을 SQL agent 의 도구로 두는 것. 셋 다 한 agent 에게 다른 agent 의 일을 얹었고, SQL agent 에 붙는 도구는 존재만으로 데이터만 묻는 모든 질문에 비용을 물린다(`ui_ux.md` I5).

0040 은 NL2SQL 위의 supervisor 를 걷었다. 그 supervisor 가 한 일은 분류와 같은 workflowId 로의 자기 위임뿐이라 경계가 "실체 없는 배관" 이었다. 지금 필요한 층은 하는 일이 있다 — 여러 agent 를 순서대로 부르고 앞 결과를 뒤에 넘긴다.

## 2. 결정 / Decision

1. **Orchestrator 는 NL2SQL pipeline 의 optional node(`ORCHESTRATOR`)다.** 기본 off 이고, 운영자가 node 를 켜야 돈다.
2. **게이트는 넷이다 — config(node 존재) ∧ session ∧ chat 화면 ∧ 새 turn.** chat 화면 신호는 web_quvi chat 이 요청에 싣는다 — `/ws/nl2sql` 에는 요청의 `chatScreen` field 로, WebSocket 이 막힌 배포의 chat 이 쓰는 `POST /nl2sql` 에는 `X-Quvi-Chat-Screen` header 로. 전송 경로로 미루어 보지 않는다 — `/ws/nl2sql` 은 화면 밖 chat 진입도 쓴다. 신호가 없는 turn(MCP·A2A·외부 REST·외부 WS)과 되물음 재개 turn 은 지금 그대로 돈다.
3. **Orchestrator 는 자기 대화를 가진 tool-calling agent 다.** 도구는 `AskData`(데이터 조회)·`MakeReport`(새 보고서)·`PredictOutcome`(결과 예측) 셋이고 `Skill`·MCP 도구가 함께 붙을 수 있다. 셋 다 기본 배선이 이 node 에만 붙인다 — SQL agent 의 도구 목록은 그대로다.
4. **`AskData` 는 그 turn 자신의 조회 단계(table 선택 → SQL agent)를 맡긴 질문으로 한 번 돈다.** 조회한 표는 그 turn 의 SQL 항목으로 쌓인다 — 같은 workflowId 의 결과 저장소·행 page·내려받기·「보고서에 추가」가 그대로 선다. 응답을 따로 만들어 옮겨 담지 않는다.
   - 맡긴 질문은 자기 자리(`delegatedQuestion`)에 둔다. `conversationContext` 에 쓰지 않는다 — 그 값은 재개 판정의 증거다.
   - SQL agent 의 되물음·직접 답·오류는 `AskData` 의 결과로 orchestrator 에게 돌아가고 turn 에서 걷힌다. 조회가 실패해도 그 전에 만든 표는 결과에 실린다.
   - 사용자가 agent 밖에서 행동해야 하는 실패(MCP 계정 연결 동의 등)는 결과로 접지 않는다 — 그 안내가 답이 되어 turn 이 끝난다. orchestrator 없이 돈 turn 과 같다. 도구 결과로 돌려주면 모델이 안내를 버리고 답을 지어낸다.
   - 조회마다 표 선택은 새로 한다 — 앞 질문의 선택을 다음 질문이 물려받지 않는다.
5. **답은 orchestrator 가 쓴다.** RESPONDENT·NODATA_RESPONDENT 는 건너뛴다(`ORCHESTRATED`). LABEL 은 돈다.
6. **Orchestrator 가 이끈 turn 은 되물음 대기로 끝나지 않는다.** 되물을 일은 orchestrator 가 답 안에서 사용자에게 묻고, 다음 발화는 새 turn 이다.
7. **`MakeReport` 는 새 보고서만 만든다 — 한 turn 에 하나.** 화면의 「새 보고서」 버튼과 같은 생성 service 를 같은 요청으로 부르고, 화면은 같은 길로 보고서 자리에 연다(저장 안 한 보고서를 덮기 전에 확인한다). 열린 보고서를 고치는 일은 하지 않는다 — 고치기는 편집 상태의 몫으로 남는다.
8. **Orchestrator 의 도구는 자기 executor 에서 돈다.** `AskData`·`MakeReport` 는 다른 agent 의 일이 끝날 때까지 기다리고 그 일의 LLM 호출은 LLM 풀에 선다 — 기다리는 쪽이 LLM 풀 스레드를 물면 동시 turn 이 풀 크기에 닿을 때 서로를 기다려 멈춘다.
9. **`PredictOutcome` 은 quvi code 가 계산한다.** turn 의 표 하나(행 전부)를 자기 Query Scope 에 적재해 ridge 로지스틱으로 요인과, 결과가 아직 없는 대상의 확률을 낸다. 방법과 문턱을 고르는 인자는 없고, 표본이 모자라거나 분리가 풀리지 않으면 거절을 정상 출력으로 낸다. 결과는 turn 의 가림을 거쳐 모델과 node 기록에 간다.

버린 접근:

- **supervisor 를 되살리기(별도 state·registry·응답).** 0040 이 걷은 비용이 그대로 돌아온다. 여기서는 orchestrator 가 자기 대화만 들고, 결과는 turn state 하나에 쌓는다.
- **`AskData` 마다 별도 NL2SQL workflow 를 돌리기.** 표의 행 page·내려받기·보고서의 출처가 turn 의 workflowId 로 짚히므로, 자식 workflow 의 표를 한 답에 실으면 그 좌표가 전부 어긋난다.
- **SQL agent 에 넘김 도구를 다는 것.** SQL agent 의 도구는 모든 데이터 질문에 과금되고, 넘김이 도구 호출 순서(첫 `ExecuteSql` 보다 먼저)에 기대며, 실행은 브라우저가 한다.
- **보고서 agent 가 도구 안에서 NL2SQL 을 기다리는 것.** agent 쌍마다 다리가 하나씩 생긴다. 데이터를 가져오는 순서는 orchestrator 가 진다.
- **분류 node 로 갈래를 고르기.** turn 하나를 한 agent 에 보낼 뿐 두 단계를 잇지 못한다.
- **예측을 지금 Python sandbox 로 하기.** 에어갭·WAR 배포에 sandbox 를 싣는 방법이 정해지지 않았다. 이 결정에서는 Java 계산 하나를 도구로 두고, sandbox 는 그 배포 문제와 함께 따로 정한다.

## 3. 근거 / Why

0040 과 갈리는 것은 층이 하는 일이다. supervisor 는 분류해서 같은 workflow 를 그대로 넘겼다 — 넘긴 쪽과 받은 쪽이 같은 일을 두 번 관리했다. orchestrator 는 한 turn 안에서 여러 번 부르고, 앞 결과를 보고 다음을 정한다. 그 일은 어느 agent 에도 속하지 않는다.

0040 의 비용을 다시 지지 않는 장치는 "결과는 turn 하나" 다. `AskData` 가 새 workflow 를 만들지 않고 turn 자신의 조회 단계를 도므로 registry·체크포인트·응답 조립은 지금 하나 그대로다. orchestrator 가 더하는 state 는 자기 대화와 turn state 의 두 자리 — 조회하는 동안만 서는 맡긴 질문(`delegatedQuestion`), 응답의 `report` 로 나가는 보고서 초안(`reportDraft`) — 뿐이다. 둘 다 turn 하나 안에서 끝나고 별도 registry·체크포인트를 만들지 않는다.

게이트를 넷으로 좁힌 것은 이 node 가 만드는 산출물 때문이다. 보고서 초안은 화면의 보고서 자리에만 닿고, 화면이 없는 호출자에게는 보낼 곳이 없다. 재개 turn 을 빼는 것은 되물음을 낸 조회를 그 질문 그대로 이어야 하기 때문이다.

새 보고서만 만들게 한 것은 I6 의 근거(질의를 수정으로 잘못 읽으면 사용자의 문서가 바뀐다)가 수정에만 걸리기 때문이다. 새 초안은 지금 문서를 바꾸지 않고, 덮을 때는 확인을 받는다.

## 4. 함의 / Consequences

- **`pipeline.md`** — 대응표에 `ORCHESTRATOR (opt)` 가 NL2SQL 로 선다.
- **`nl2sql_runtime.md`** — session 진입 실행 순서에 orchestrator 갈래가 서고, 맡긴 질문의 자리·되물음 대기 없음·응답 node 의 `ORCHESTRATED` 건너뜀이 invariant 가 된다.
- **`chat_workspace.md`** — I6 이 "수정의 대상은 편집 상태가 정한다" 로 좁아지고, 편집 상태 밖의 발화가 새 보고서를 낳을 수 있다.
- **`custom_report.md`** — 생성의 호출자에 orchestrator 가 더해진다(같은 service, 같은 요청).
- **`ui_glossary.md`** — `Orchestrator`.

## 5. 의도된 비대칭 / 예외

- **sessionless·MCP·A2A·외부 REST 는 orchestrator 를 거치지 않는다** — 같은 질문이 chat 화면과 MCP 에서 다른 길로 돈다.
- **orchestrator 가 쓴 답에는 RESPONDENT 의 표기 규칙(f-string 수치 등)이 걸리지 않는다.** 모델은 표의 앞 20행과 행 수를 보고 답한다.
- **orchestrator 가 서는 turn 에는 CLASSIFY_INTENT·KILLJOY 가 돌지 않는다** — 범위 밖 질문도 orchestrator 가 도구 없이 답한다. 둘을 켠 배포에서도 그 둘은 orchestrator 가 서지 않는 turn 에만 걸린다. `pipelinePlan` 에 `orchestrated` 로 남는다.
- **orchestrator 가 조회를 맡기지 않고 답하면 TABLE_SELECTOR·SQL_AGENT 는 돌지 않는다** — required node 인 SQL_AGENT 도 그렇다. 실행 기록의 `pipelinePlan` 에 `not_asked` 로 남는다.
- **`MakeReport` 의 보고서는 dataset 하나로 시작한다** — 생성 요청이 dataset 하나를 받는다. 더 붙이는 것은 화면의 「보고서에 추가」다.

## Appendix

### 미결

- 분석·후처리를 Python sandbox 로 옮길지와 그 배포 형태.
- Orchestrator 를 기본으로 켤지 — 켜면 데이터만 묻는 turn 에도 LLM 호출이 하나 는다.
- 열린 보고서의 수정을 orchestrator 가 맡을지.

### Changelog
- **2026-10-19** — 신규 작성.
