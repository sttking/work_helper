# nwb8mh. Agent Test 는 답 문장을 채점하지 않는다 — 답은 orchestrator 의 것이고 Agent Test 는 데이터 레시피를 잠근다 — Decision Record

⚠️ **Partially superseded by ADR [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)** (2026-10-23) — 결정 2·§4 의 "`RUBRIC_DRAFT` 의 enum 값은 남긴다": 그 값은 enum 에서 지워졌고, 배포에 남은 그 이름의 행은 읽을 때 건너뛴다.

⚠️ **Partially superseded by ADR [wnvaek](wnvaek-agent-test-drops-natural-language-outcome-kinds-zero-rows-and-sqlless-answers-are-the-orchestrators.md)** (2026-10-23) — §2 결정 1 중 무데이터·직접답변 2종에 기댄 부분(종류 목록의 무데이터·직접답변 2종, 무데이터의 gold 0행 anchor, 직접답변의 근거 조회, 종류 분류가 답 문장의 유무를 본다)과 결정 5 의 turn-0 `WITH_RESPONSE` 근거, 그리고 §4 의 `unstructured_eval.md` 항목: 기대 종류는 데이터 레시피만 보며 자연어로 끝나는 종류는 없다. turn-0 을 선언한 case 는 session 으로 돌아 `WITH_RESPONSE` 가 그 경로에서 온다. 답 문장 규칙(I86)은 `test_infrastructure.md` 로 옮겼다. 결정 1 의 본체(답 문장의 내용은 어떤 판정에도 들지 않는다)와 결정 2~4, 결정 5 의 단일 turn `EXECUTE` 는 그대로 유효하다.

⚠️ **Partially superseded by ADR [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md)** (2026-10-23) — §2 결정 5 의 "멀티턴과 turn-0 에 종류를 선언한 case 는 `WITH_RESPONSE` 로 돈다" 와 그 근거(답 문장이 다음 turn 의 맥락이다), 결정 1 의 기대 종류 중 반려: `WITH_RESPONSE` 는 없어졌고 모든 turn 이 `EXECUTE` 로 돈다 — 다음 turn 은 답이 아니라 질문 + SQL 을 읽는다. 반려는 기대 종류에서 빠졌다. 결정 1~4 의 나머지와 결정 5 의 단일 turn `EXECUTE` 는 그대로 유효하다.

> Date: 2026-10-23
> 영향 도메인: unstructured_eval · test_infrastructure · sql_eval · pipeline · semantic_layer · ui_glossary
> 관계: [0054](0054-agent-test-nonsql-outcome-kinds-and-deterministic-rubric.md) 결정 (1)(답 문장의 결정적 Rubric)과 열린 항목 "좋아요/신고 피드백 큐" 를 **대체한다**. 같은 ADR 의 결정 (2)~(4)(무데이터의 gold anchor·직접답변 2종·turn-0 opt-in)는 그대로다. [8ip7y9](8ip7y9-orchestrator-calls-agents-in-turn-and-keeps-results-in-one-turn.md) 결정 5(답은 orchestrator 가 쓴다)와 [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) 결정 12(Orchestrator 는 데이터 표면의 client)를 Agent Test 에 적용한다. 신호 기준은 [0126](0126-feedback-ledger-and-policy-owns-promotion.md) 을 따른다.

## 1. 맥락 / Context

0054 는 자연어로 끝나는 turn(무데이터·직접답변)에 답 문장의 결정적 keyword gate(Rubric)를 달았다. 이어서 turn 답마다 사람이 👍/👎 를 남기면 사람 판정과 Rubric 판정의 불일치로 Rubric 정정 제안을 만드는 고리가 붙었다. Rubric 초안은 저작 시점 LLM(`rubric_draft`)이 썼다.

그 사이 답을 쓰는 자리가 옮겨 갔다. 8ip7y9 결정 5 로 chat turn 의 답은 Orchestrator 가 쓰고, 그 turn 에서 RESPONDENT·NODATA_RESPONDENT 는 돌지 않는다. m8qx2c 로 Orchestrator 는 quvi 데이터 표면의 client 가 됐다 — 밖의 orchestrator 와 같은 자리다. quvi 가 orchestrator 에게 내는 것은 데이터 표면의 결과(SQL·결과·tool 호출)이고 답 문장은 그쪽이 쓴다.

Agent Test 의 실행은 orchestrator 를 지나지 않는다(chat 화면 밖의 turn 은 Orchestrator 없이 돈다). 그래서 Rubric 이 채점하던 답은 RESPONDENT 가 쓴 것이었고, Orchestrator 가 켜진 배포의 사용자는 그 답을 보지 않는다. 잠그던 것은 production 에서 사용자에게 나가지 않는 writer 의 문장이었다.

👍/👎 는 결과 화면이 사람에게 *물어서* 얻는 신호다. 0126 은 물어서 얻는 신호를 신호로 치지 않기로 했다 — 누르는 비용이 0 이라 노이즈가 씻기려면 대량이 필요한데, 우리 표본은 그 양에 닿지 않는다.

## 2. 결정 / Decision

1. **Agent Test 는 답 문장의 내용을 채점하지 않는다.** turn 판정은 데이터 레시피만 본다 — 기대 종류(되물음·반려·직접답변 2종·무데이터·SQL 산출), SQL turn 의 결과집합 동치, 무데이터의 gold 0행 anchor(`unstructured_eval.md` I41), Time, Trajectory. 직접답변 2종은 SQL 없이 끝났는지와 근거 조회(Note catalog 조회 항목)의 유무로 가른다. 답 문장의 *유무* 는 종류 분류에 쓰이지만 *내용* 은 어떤 판정에도 들지 않는다.
2. **Rubric 을 걷는다** — 선언·검증·채점·초안 LLM·화면 전부. `PipelineNodeType.RUBRIC_DRAFT` 의 enum 값만 남는다(§4).
3. **turn 답의 👍/👎 와 Rubric 정정 제안을 걷는다.**
4. **답 문장은 결과 화면에 채점하지 않는 참고로 남긴다.** 되묻는 글·직접답변을 읽어 보는 데 쓴다. 판정 표시는 달지 않는다.
5. **단일 turn 은 답 문장을 만들지 않는다 — "최종 답변까지 생성" 선택지를 걷는다.** 단일 turn 은 늘 `EXECUTE` 로 돈다. 화면의 toggle, console `/test` 의 session run-modifier, QuviBot `RunTest` 의 ambient 값, run 요청·응답·snapshot 의 `includeFinalAnswer` 가 함께 사라진다. 멀티턴과 turn-0 에 종류를 선언한 case 는 지금처럼 `WITH_RESPONSE` 로 돈다 — 그 답 문장은 다음 turn 의 맥락이고(`test_infrastructure.md` I30) 종류 분류가 답의 *유무* 를 보기 때문이며, 내용은 채점하지 않는다.

### 버린 접근

- **"최종 답변까지 생성" toggle 은 남기기**(답을 읽어 보고 싶은 사람용). 채점하지 않는 문장을 만들려고 run 마다 답 작성 LLM 을 부르고, 켠 run 과 끈 run 의 Time 축이 서로 다른 것을 재게 된다. 답 문장을 보는 자리는 orchestrator 다.
- **Rubric 은 두고 👍/👎 만 걷기.** 신호 문제는 풀리지만 Agent Test 가 여전히 orchestrator 의 영역을 채점한다. 게다가 채점 대상은 orchestrated turn 이 건너뛰는 writer 의 문장이라, 통과해도 사용자가 받는 답에 대해 아무것도 말하지 않는다.
- **👍/👎 를 정정이 아니라 비교용으로 남기기**(사람 판정과 자동 판정의 일치율 측정). 0126 의 근거가 그대로 걸린다 — 물어서 얻는 신호이고, 비교에 쓸 만한 양이 쌓이지 않는다. 비교할 자동 판정(Rubric)도 결정 2 로 사라진다.

## 3. 근거 / Why

quvi 가 orchestrator 에게 약속하는 것은 데이터다. 레시피가 맞으면 — 맞는 SQL 을 짜고, 맞는 결과가 나오고, 불러야 할 tool 을 부르고, 맞는 종류로 끝나면 — 답을 쓰는 쪽이 누구든 같은 재료를 받는다. 그 재료를 문장으로 옮기는 품질은 orchestrator 의 평가 대상이고, Agent Test 가 RESPONDENT 의 문장으로 대신 잴 수 없다.

0054 가 Rubric 을 세운 이유("종류는 맞는데 말이 틀린" 틈)는 답을 quvi 가 쓰던 시점에 성립했다. 답의 주인이 바뀌면서 그 틈은 quvi 의 회귀 suite 가 막을 자리가 아니게 됐다. 무데이터·직접답변의 판정은 원래부터 레시피(gold 0행, 근거 조회 유무)에 서 있었으므로 이 결정으로 잃는 판정은 Rubric 하나다.

## 4. 함의 / Consequences

- **`unstructured_eval.md`** — I42 를 걷고(번호는 재사용하지 않는다) I86(답 문장은 판정에 들지 않는다)을 세운다. 제목·목적이 "자연어 답변 판정" 에서 "자연어로 끝나는 종류의 판정" 으로 바뀐다.
- **`test_infrastructure.md`·`sql_eval.md`** — Rubric 인용·turn-0 저장 field·sheet 의 Rubric 미표현 절을 정리한다.
- **`pipeline.md`·`semantic_layer.md`·`ui_glossary.md`** — node 표의 `RUBRIC_DRAFT`, 반입 설명의 "Rubric 제안", 용어 Rubric.
- **저장된 data 는 지우지 않는다.** case 의 후속 turn JSON 에 남은 `rubric` key, text store 의 `turn0Rubric` field, run 결과의 `turnFeedback` field 와 turn 요약 JSON 의 `rubricPassed` 등은 읽지 않는다 — 역직렬화가 모르는 key 를 무시한다. `turn0Rubric` 은 version 사본·반출에 더 실리지 않고, case·결과를 지울 때 entity 단위로 함께 지워진다. 옛 run 의 판정은 그때 내린 그대로 남는다.
- **`RUBRIC_DRAFT` enum 값은 남긴다.** 배포된 node 설정 행과 custom context 의 node 집합이 이 값을 들고 있고 이름 해석은 모르는 값에 실패한다. 부르는 곳은 없다.
- **seed prompt `rubric_draft` 는 기동이 내린다** — manifest 에서 빠진 `seed` 이름의 prompt 는 매 기동 비활성이 된다([rrrewd](rrrewd-product-owned-context-is-reset-every-boot.md) 결정 8). `seed/prompt_history.yaml` 의 지문은 얼려 둔 것이라 그대로다.
- **실행 방식에서 답변 생성 여부가 빠진다.** 단일 turn 의 Time 축은 늘 답 작성 시간을 빼고 잰다. 답변을 생성했던 옛 run 은 snapshot 의 `includeFinalAnswer` 로 이력 상세에 "최종 답변 켬" 이 표시되어, 그 run 의 Time 이 답 작성 시간을 포함한다는 것이 읽힌다. run 요청에 그 key 를 실어 보내는 옛 호출자는 무시된다(요청 역직렬화가 모르는 key 를 무시한다).
- **sheet 반입은 바뀌지 않는다.** Rubric 은 sheet 열이었던 적이 없다(sheet 는 모르는 열을 거부한다). SL 반출 파일의 옛 `turn0Rubric` key 는 반입이 읽지 않는다.

## Appendix

### Changelog
- **2026-10-23** — 신규 작성.
