# wnvaek. Agent Test 의 기대 종류에서 자연어 응답 종류(NO_DATA·GROUNDED_IN_NOTE·UNGROUNDED)를 걷는다 — 0행과 SQL 없는 답은 orchestrator 의 말이다 — Decision Record

⚠️ **Partially superseded by ADR [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)** (2026-10-23) — §4 `pipeline.md` 항의 "`RUBRIC_DRAFT` 를 optional node 로 둔다": 그 값은 enum 에서 지워졌다.

⚠️ **Partially superseded by ADR [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md)** (2026-10-23) — §2 결정 1·2 의 반려(`REFUSES`)와, §4 `test_infrastructure.md` 항목의 I43 근거(남은 선언 종류가 classify/killjoy 의 session gate 안이다)·turn-0 의 `WITH_RESPONSE`: 반려는 기대 종류에서 빠져 선언할 수 있는 종류는 SQL 산출·되물음 둘이고, 저장된 `REFUSES` 는 미선언으로 읽힌다. turn-0 을 선언한 case 는 여전히 session 으로 돌지만 그 이유는 turn 별 종류 분류가 그 경로에만 있기 때문이고, 그 turn 도 `EXECUTE` 로 돈다. 자연어 종류(무데이터·직접답변 2종)를 걷은 결정과 옛 이름·sheet 의 처리는 그대로 유효하다.

> Date: 2026-10-23
> 영향 도메인: test_infrastructure · sql_eval · unstructured_eval · note · pipeline
> 관계: [0054](0054-agent-test-nonsql-outcome-kinds-and-deterministic-rubric.md) 결정 (2)(무데이터의 gold anchor)·(3)(직접답변 2종)과, 결정 (4) 중 그 종류들에 걸린 부분 — 무데이터·직접답변의 sessionless 승격과 분기 우선순위의 직접답변 자리 — 를 **대체한다**. [nwb8mh](nwb8mh-agent-test-does-not-grade-the-answer-sentence-it-locks-the-data-recipe.md) 결정 1 중 이 세 종류에 기댄 부분(종류 목록·무데이터의 gold 0행 anchor·직접답변의 근거 조회·종류 분류가 답 문장의 유무를 본다)과 결정 5 의 turn-0 `WITH_RESPONSE` 근거를 **대체한다** — nwb8mh 의 나머지(답 문장은 채점하지 않는다, Rubric·👍/👎 를 걷는다, 단일 turn 은 `EXECUTE`)는 그대로이고 이 결정은 그 위에 선다. [8ip7y9](8ip7y9-orchestrator-calls-agents-in-turn-and-keeps-results-in-one-turn.md) 결정 5(답은 orchestrator 가 쓴다)와 [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) 결정 12(Orchestrator 는 데이터 표면의 client)를 기대 종류에 적용한다.

## 1. 맥락 / Context

nwb8mh 로 Agent Test 는 답 문장을 채점하지 않게 됐다. 그래도 기대 종류 여섯 중 셋 — 무데이터(`NO_DATA`)·Note 를 근거로 한 직접답변(`GROUNDED_IN_NOTE`)·근거 없는 직접답변(`UNGROUNDED`) — 은 남았다. 이 셋은 quvi 가 답을 쓰던 때의 종류다. NODATA_RESPONDENT 가 0행 결과를 "데이터가 없습니다" 로 옮기는 것, SQL_AGENT 가 SQL 없이 말로 끝내는 것에 이름을 붙였다(0054).

답의 주인은 orchestrator 다(8ip7y9 결정 5, m8qx2c). quvi 가 orchestrator 에게 내는 것은 데이터 표면의 결과이고, 0행 결과도 그 결과의 하나일 뿐이다. "찾은 것이 없다" 고 말하는 것도, SQL 없이 답하는 것도 orchestrator 의 일이다. 남은 세 종류는 그 말하기를 quvi 의 회귀로 잠그고 있었다.

- **무데이터**는 gold 0행 anchor 덕에 레시피처럼 보였다. 하지만 판정의 나머지 절반은 "pred 도 0행으로 정상 종단했는가" 였고, 그 종단이 곧 무데이터 응답이다.
- **직접답변 2종**의 판정은 답 문장이 있는가와 Note catalog 를 조회했는가였다. SQL 이 없으니 비교할 결과가 없고, 남는 것은 "말로 끝났다" 는 사실이다.

## 2. 결정 / Decision

1. **기대 종류에서 `NO_DATA`·`GROUNDED_IN_NOTE`·`UNGROUNDED` 를 걷는다.** 선언할 수 있는 종류는 SQL 산출·되물음·반려 셋이고, 오류(`ERROR`)는 실제 전용으로 남는다.
2. **분류는 데이터 레시피만 본다** — 되물음 → 실패 → 반려 → SQL 산출 → 오류. 데이터 SQL 도 반려도 없이 끝난 turn 은 답 문장이 있어도, Note 를 읽었어도 오류다. 0행 결과는 SQL 산출이다.
3. **0행이 정답인 질문은 Agent Test 가 잠그지 않는다.** `sql_eval.md` I2(gold 결과가 비면 통과로 치지 않는다)는 그대로이고 예외가 없다.
4. **저장된 옛 종류 이름은 미선언으로 읽는다** — 거부하지도, 다른 종류로 옮겨 읽지도 않는다. 그 turn 은 SQL 산출로 채점된다. gold 가 없는 SQL 산출 turn 은 대화에서 빠지지 않고 "Gold SQL 이 없다" 는 사유로 실패한다.
5. **sheet 반입은 걷은 이름을 다른 모르는 값과 같이 거부한다.**

### 버린 접근

- **`NO_DATA` 를 데이터 검사로 남기기**(gold 0행 ∧ pred 0행). 잠그는 것이 결국 quvi 의 무데이터 *응답* 이다 — pred 쪽 절반은 "0행으로 정상 종단했는가", 곧 무데이터 응답이 나왔는가다. 그리고 I2 가 이미 0행 gold 를 통과로 치지 않는다. `sql_eval.md` 에 I2 의 예외를 여는 화해 절이 있었던 것은 이 종류 하나 때문이었다.
- **직접답변 2종을 하나로 접고 Trajectory 로 보강하기.** 하나로 접어도 잠그는 것은 "SQL 없이 자연어로 끝났다" 는 끝맺음이다. 무엇을 조회했는지 확인하고 싶으면 Trajectory 가 이미 종류와 무관하게 모든 turn 에 걸린다 — 끝맺음 종류가 그것을 대신할 이유가 없다.
- **저장된 옛 이름을 남은 종류로 옮겨 읽기**(예: 직접답변 → 오류 기대). 오류는 선언할 수 없는 실제 전용 종류이고, 옮겨 읽으면 사람이 고르지 않은 기대가 case 에 생긴다. 미선언으로 읽으면 그 turn 이 시끄럽게 실패해 사람이 고치거나 지운다.
- **changeset 으로 저장된 값 정리.** 값이 text store 의 JSON 조각 안에 있어 changeset 이 닿지 않는다(`test_infrastructure.md` I31).

## 3. 근거 / Why

nwb8mh 의 근거와 같다 — quvi 가 orchestrator 에게 약속하는 것은 데이터다. 0행 결과에서 quvi 가 할 일은 맞는 SQL 을 짜서 맞게 0행을 내는 데까지이고, 그 결과를 말로 옮기는 것은 쓰는 쪽의 일이다.

잃는 것은 0행이 정답인 질문의 회귀다. 그 질문에서 quvi 의 SQL 이 틀려 0행이 나와도 Agent Test 는 모른다. 그러나 무데이터 종류도 그것을 잡지 못했다 — gold 0행 ∧ pred 0행이면 pred SQL 이 무엇이든 통과였다. 0행 둘을 견주는 결과집합 비교는 정보가 없고, I2 가 그 비교를 통과로 치지 않는 이유가 그것이다.

## 4. 함의 / Consequences

- **`test_infrastructure.md`** — §10.2 종류 표가 넷(선언 셋)이 되고, 분류 우선순위에서 직접답변이 빠진다. I34·I40·I43·§10.4 의 Time 축 예외·§12.1 이 세 종류를 덜어 낸다. I43: turn-0 을 선언한 case 는 모두 session 으로 돈다 — 남은 선언 종류(되물음·반려)가 둘 다 classify/killjoy 의 session gate 안이라 sessionless 승격 경로가 없어진다. 그 turn 의 `WITH_RESPONSE` 는 session 경로가 강제하는 것으로 남는다(I30). I31 에 옛 이름을 미선언으로 읽는 규칙과 gold 없는 SQL 산출 turn 의 처리를 둔다. 답 문장 규칙 I86 과 "데이터 레시피" 용어가 이 file 로 온다 — 번호는 그대로다.
- **`unstructured_eval.md`** — 지운다. 남는 규칙 I86 은 `test_infrastructure.md` 로 옮기고, I41 은 비운다(번호는 재사용하지 않는다).
- **`sql_eval.md`** — I2 는 그대로다. 무데이터를 위한 화해 절과 Out of scope 의 무데이터 항목을 걷고, 0행이 정답인 질문은 Agent Test 가 잠그지 않는다는 문장을 둔다.
- **`note.md`** — "근거 없이 답한 turn 은 test 분류가 격리한다" 를 걷는다.
- **`pipeline.md`** — `RUBRIC_DRAFT` 를 optional node 로 둔다. nwb8mh 가 enum 값만 남겼는데 필수 node 라 default seed·back-fill 이 매 범위에 seed 에서 내려간 `rubric_draft` prompt 를 가리키는 행을 심고 있었다. 이미 심긴 행은 남고, 운영자가 node 설정 화면에서 끌 수 있다.
- **seed** — Test Case Suggestion tool(`SuggestAddTestCase`·`SuggestEditTestCase`)이 받는 `outcomeType` 의 `enum` 이 셋으로 줄고, gold_sql skill 의 "0행이 정답이면 무데이터로 선언" 이 "0행이 정답인 질문은 Test Case 로 만들지 않는다" 로 바뀐다.
- **저장된 data**:
  - 옛 무데이터 case 는 gold 를 그대로 가진 SQL 산출 turn 이 된다. gold 가 여전히 0행이면 I2 로 실패하고, 사람이 gold 를 고치거나 case 를 지울 때까지 빨갛다 — 의도된 동작이다.
  - 옛 직접답변 case 는 gold 가 없는 SQL 산출 turn 이 되어 "Gold SQL 이 없습니다" 사유로 실패한다. 화면에서 다시 저장하려면 turn-0 은 gold 를 넣어야 하고, 후속 turn 은 gold 를 넣지 않으면 저장에서 빠진다.
  - 옛 run 결과의 turn 요약에 남은 이름은 빈 칸(미선언)으로 읽힌다. 판정은 그때 내린 그대로이고 종류 표시만 비어 보인다.
  - 걷은 이름이 든 옛 sheet 는 반입이 그 행을 거부하며 허용 값을 알려 준다. 반출은 저장된 옛 이름을 싣지 않는다 — 미선언으로 읽히기 때문이다.

## 5. 의도된 비대칭 / 예외

- **저장된 값은 받아 주고(미선언) sheet 의 값은 거부한다.** 저장된 값은 사람이 이미 등록한 case 다 — 읽지 못하면 case 의 후속 turn 이 통째로 사라져 단일 turn 으로 강등된다. sheet 는 지금 넣는 입력이다 — 모르는 값을 삼키면 사람이 넣었다고 믿는 종류가 조용히 SQL 산출로 바뀌므로, sheet 는 모르는 값을 원래부터 거부한다.

## Appendix

### Changelog
- **2026-10-23** — 신규 작성.
