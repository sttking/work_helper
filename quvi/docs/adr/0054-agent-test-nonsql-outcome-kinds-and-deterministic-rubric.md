# 0054. agent-test 비-SQL 응답 — 기대 종류 3종 신설 + 결정적 루브릭 (LLM 은 채점기가 아니라 채점표 저작기) — Decision Record

⚠️ **Partially superseded by ADR [nwb8mh](nwb8mh-agent-test-does-not-grade-the-answer-sentence-it-locks-the-data-recipe.md)** (2026-10-23) — §2 결정 (1)(답 문장의 결정적 Rubric)과 §5 의 답 문장 내용에 걸린 열린 항목 전부 — Rubric 의 LLM 저작 보조·LLM advisory 층·EK 앵커 entailment·"좋아요/신고 피드백 큐"(Rubric 정정 제안)·루브릭 시트 왕복·`PRODUCES_SQL` 턴의 수치 grounding·DirectAnswer 덮어쓰기 버그: Agent Test 는 답 문장을 채점하지 않는다 — 답은 orchestrator 의 것이고 Agent Test 는 데이터 레시피를 잠근다.

⚠️ **Partially superseded by ADR [wnvaek](wnvaek-agent-test-drops-natural-language-outcome-kinds-zero-rows-and-sqlless-answers-are-the-orchestrators.md)** (2026-10-23) — §2 결정 (2) 무데이터의 gold anchor · (3) 직접답변 2종, 그리고 결정 (4) 중 그 종류들에 걸린 부분(무데이터·직접답변의 sessionless 승격, 분기 우선순위의 직접답변 자리): 기대 종류는 SQL 산출·되물음·반려 셋이고, 0행 결과와 SQL 없는 답을 말로 옮기는 것은 orchestrator 의 일이다. 결정 (4) 의 turn-0 기대 종류 opt-in(선언이 곧 switch 이고 전역 toggle 이 없다)은 그대로 유효하다.

⚠️ **Partially superseded by ADR [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md)** (2026-10-23) — §2 결정 (4) 중 반려에 걸린 부분(반려의 세션 승격 — "classify/killjoy 가 세션 게이트 안" — 과 분기 우선순위의 반려 자리): 반려는 기대 종류에서 빠졌고 turn-0 에 선언할 수 있는 종류는 되물음 하나다. 선언한 turn-0 이 session 으로 도는 이유는 turn 별 종류 분류가 그 경로에만 있기 때문이다. 결정 (4) 의 turn-0 기대 종류 opt-in(선언이 곧 switch 이고 전역 toggle 이 없다)은 그대로 유효하다.

> Date: 2026-07-23
> 관련 spec: `test_infrastructure.md`(멀티턴 — I34 갱신, I40), `unstructured_eval.md`(I41·I42 신설 —
>   2026-07-30 분리), `sql_eval.md`(I2 화해 — 2026-07-30 분리)

## 1. 맥락 / Context

QUVI 에이전트는 SQL 만 내지 않는다. 애매하면 **되물음**, 무관하면 **반려**, 결과가 0행이면 **무데이터**
응답, 그리고 SQL 없이 **자연어로 직접 답한다**(`AbstractToolCallingNode.DIRECT_ANSWER_TOOL` —
sqlAgent 가 tool 호출 없이 텍스트로 종단). 전부 프로덕션에 나가 있는 경로다.

그런데 agent-test 는 되물음·반려의 *종류* 까지만 검증했다. 더 나쁜 건 커버리지 공백이 아니라
**오분류**였다: `classifyActual` 의 마지막 줄이 "`COMPLETED` ∧ SQL 없음 ∧ killjoy 아님 = `ERROR`"
였으므로, **정당한 EK 근거 직접답변도 무조건 FAIL** 이었다. 무데이터 역시 `PRODUCES_SQL` 로 분류된 뒤
gold 0행 게이트(I2)에 걸려 실패했다 — 표현할 채널 자체가 없었다.

핵심 질문은 **"자연어 응답의 '맞다'를 어디까지 채점하나"** 였고,
그 결정의 진짜 무게는 `test_infrastructure.md` §10 I34 가 지켜온 **"종류 판정은 전부 결정적이다
(LLM judge 없음)"** 를 재개봉할 것인가에 있었다. 한 번 스위트가 LLM judge 에 의존하면 되돌리기 어렵고,
judge 와 답하는 에이전트가 같은 계열이면 생성기의 맹점이 곧 채점기의 맹점이 된다.

## 2. 결정 / Decision

**(1) 채점 깊이 = 구조(종류) + rule-게이트 루브릭. PASS/FAIL 은 결정적 층이 단독으로 소유한다.**

LLM 을 **채점기가 아니라 채점표 저작기**로 둔다. 채점 *시점* 에는 LLM 호출이 0 이며, 판정은
케이스 저작 시 사람이 승인해 고정한 데이터(`RubricItem` 리스트)에 대한 문자열 연산뿐이다
(`RubricEvaluator`, spec I42). 루브릭 항목은 `{aliases[], polarity}` 이고 `MUST` 는 any-of,
`MUST_NOT` 은 전부 부재. aliases 를 단일 문자열이 아니라 **동의 집합**으로 둔 것이 임베딩 없이 표현
변동을 흡수하는 지점이다.

먼저 검토한 3층 구조(rule 게이트 / 격리된 LLM advisory / human)와의 차이는 **LLM 의 위치**다.
advisory 층도 결국 실행마다 비용과 변동을 만들고 "집계로만 보고"는 실무에서 읽히지 않는다. 저작 시점
LLM 은 한 번 내고 끝이며, 오염이 있어도 사람이 승인한 고정 데이터의 오류라 고칠 수 있다.

**(2) 무데이터(`NO_DATA`) = gold 를 유지하되 의미를 뒤집는다** (B-2 계열).

초기에는 사용자 directive("무데이터 케이스는 gold SQL 을 갖지 않는다")로 적혔으나, 사용자 재확인으로
gold 유지로 정했다. **gold 는 비교 baseline 이 아니라 stale 감시 앵커**라는 재해석이 그 화해다 —
gold 0행 ∧ pred 0행 = PASS, gold 가 행을 반환하면 "이 질문은 더 이상 무데이터가 아니다"로 시끄럽게
FAIL. pred 행수를 확인할 수 없으면(rowCount 미보고) 역시 FAIL 이다(확인 불가한 0 은 0 이 아니다).

I2("gold 결과가 비면 항상 FAIL")와의 화해 논증: I2 가 막으려던 건 "*조용한* 0" 이다. **명시 선언 +
gold 앵커 확인**이 있으면 그 0 은 조용하지 않다. 구현도 `SqlResultEvaluator.evaluate` 를 경유하지
않아 I2 시행 경로에 모드 플래그가 스미지 않는다 — 단일턴·turn-0·대체 gold 경로 완전 불변.

**(3) 직접답변을 EK 근거 / 모델 지식 2종으로 분리한다.**

`toolCallCounts` 의 `GetOrigin`+`GetDigest` 합이 1 이상이면 `ANSWERS_FROM_EK`, 아니면
`ANSWERS_FROM_KNOWLEDGE`. 응답 DTO 만으로 결정적이다. 이 분리의 목적은 **내용 채점이 본질적으로
필요한 유일한 지점을 종류 수준에서 격리**하는 것이다 — "모델이 세상 지식을 얼마나 아나"는 우리
시스템의 회귀 대상이 아니고(모델을 바꾸면 답이 바뀌는 게 정상), 잠글 가치가 있는 건 "근거 없이
답해버린 사건"이다.

**(4) turn-0 도 케이스별 opt-in 으로 기대 종류·루브릭 선언 가능** (D-2 안전형 — spec I43).
미선언(또는 SQL 산출 선언) 케이스는 종전 sessionless 단일 호출 경로를 글자 그대로 타므로 기존
스위트는 구조적으로 불변이다. 승격 케이스의 세션 사용 여부는 선언한 종류가 결정한다 — 되물음·반려만
세션 승격(classify/killjoy 가 세션 게이트 안), 무데이터·직접답변 2종은 sessionless 로도 결정적으로
판정된다.

**분기 우선순위가 계약이다**: 되물음 → 실패 → 반려 → SQL 산출 → 직접답변 → 오류. 반려가 직접답변보다
위인 이유는 killjoy 도 `finalAnswer` 를 내기 때문이고, `sql≠null` 이 위인 이유는 WITH_RESPONSE SQL 턴도
`finalAnswer` 를 갖기 때문이다. 순서가 바뀌면 기존 종류가 직접답변으로 오분류된다.

## 3. 근거 / Why

**왜 A-1(구조만)이 아닌가.** 구조만으로는 "무데이터 응답이 떴다"까지만 잠긴다. 그런데 이 축에서 실제로
깨지는 방식은 *종류는 맞는데 말이 틀린* 경우다 — 데이터가 있는데 없다고 하거나, 근거를 읽고도 엉뚱한
수치를 말하거나. 루브릭은 그 틈을 결정성을 잃지 않고 메운다.

**왜 A-2(LLM judge)가 아닌가.** 정확히 짚자면 "I34 결정성이 깨지는 지점은 채점을 켜는 것
자체가 아니라 **비교 연산자 선택**" 이다. 루브릭은 비교 연산자를 결정적인 것으로 고정하고 그 연산자의
*인자* 만 사람(장차 LLM 보조)이 저작하게 한다. 그래서 채점을 켜면서도 I34 를 글자 그대로 지킨다.

**왜 gold 없는 무데이터가 아닌가.** gold 없이 "0행이면 통과"로 두면 잘못 생성된 SQL 의 0행, 권한 문제로
비는 0행, 데이터가 실제로 빠진 0행이 전부 초록으로 수렴한다 — 회귀 그물이 아니라 체가 된다. 저작 비용
한 줄(gold SQL)을 받고 "이 0 이 여전히 정답인가"를 매 실행 확인하는 쪽이 값이 크다.

**왜 EK 답변의 gold 를 "답변 내용"이 아니라 "근거 유무"에 두나.** EK 는 SL Version lifecycle 을 따르지
않고 편집자가 계속 고친다(`knowledge.md` §3 I5). 답변 내용을 gold 로 박으면 EK 를 개정할
때마다 케이스가 깨져 편집자와 스위트가 매일 싸운다. 문서가 개정돼 답이 바뀐 건 회귀가 아니다.

**기각한 대안**
- *임베딩 유사도 비교* — EK 검색 자체가 lexical BM25 이고 벡터는 committed 가 아니다
  (`knowledge.md` §4.1). 채점기만 임베딩을 들이면 이물질이고, 임계값이 또 하나의 비결정성이
  된다.
- *LLM advisory 층을 지금 넣기* — 실행마다 비용·변동이 생기고 아무도 읽지 않는 집계가 늘어난다.
  열린 항목으로 남긴다.
- *`NO_DATA` 를 `classifyActual` 에서 분류* — gold 를 봐야 하는 복합 판정이라, 분류기에 넣으면 SQL 산출
  기대 턴의 0행 실패 경로까지 흔든다. 기대한 턴에서만 refine 하는 비대칭으로 기존 경로를 보존했다.

## 4. 결과 / Consequences

- 정당한 EK 직접답변이 더 이상 `ERROR` 로 오분류되지 않는다 — 이 build 의 가장 즉각적인 효과.
- 무데이터가 회귀로 잠긴다. 부작용으로 **gold 가 행을 반환하기 시작하면 케이스가 빨개진다** — 의도된
  동작이며(stale 신호), 사람이 케이스를 갱신하라는 뜻이다.
- 스키마 변경 없음. 루브릭은 후속 턴 JSON 의 키 하나로 `quvi_text_store` 에 실린다(I31) — Liquibase 무접촉.
- **롤백 caveat**: 신 필드가 들어간 JSON 을 구 바이너리가 읽으면 lenient 역직렬화로 `rubric` 이 조용히
  탈락한다(케이스는 살아남고 루브릭만 사라짐). strict 파싱 설정이 켜진 환경이라면 후속 턴 파싱이 통째로
  실패해 단일 턴으로 강등될 수 있다 — 롤백 전에 확인할 것.
- **Goodhart 규율**: 루브릭을 프롬프트 저작 화면에 노출하지 않는다. 노출되면 "must-mention 토큰을 다
  박아라"가 프롬프트에 들어가고 신호가 죽는다(`knowledge-storage/thinking/outcome_vs_structural_reward.md`).
- **자기-오염 규율**: 장차 루브릭 초안을 LLM 이 보조하더라도 **pred 답변을 보여주고 만들지 않는다**.
  질문 + 근거(gold 결과 / EK 원문)에서만 만든다 — pred 를 보면 "이 답변이 통과하는 루브릭"이 나온다(순환).

## 5. 열린 항목 / Open

- ~~루브릭의 LLM 저작 보조~~ — **이 build 에서 구현됨**(`RubricDraftService`, `POST /rubric/draft`):
  초안 제안 → 사람 승인 → 저장이며 초안 자체는 저장되지 않는다. 입력은 질문+근거뿐 — pred 답변
  필드를 아예 두지 않아 자기-오염을 구조적으로 차단(§4 규율). 잔여: 초안 LLM 의 모델 계열 분리가
  강제가 아니라 파이프라인 스텝 설정 위임(미지정 시 베이스 llmConfig 폴백).
- **LLM advisory 층** — 개별 케이스를 빨갛게 만들지 않고 집계로만 보고하는 내용 충실성 신호.
- **EK 앵커 entailment** — 직접답변이 인용한 EK 원문 대비 검사. 현재 `Nl2sqlResponse` 에 digest/origin
  provenance 필드가 없어 근거 조회 *유무* 까지만 결정적이다(근거는 `quvi_node.node_state_json` 의
  `toolHistory` 에만 있다). provenance 필드 추가가 선행 조건.
- ~~좋아요/신고 피드백 큐~~ — **제안 큐로 이 build 에서 구현됨**(`RubricFeedbackService`: 사람 판정과
  루브릭 판정의 불일치를 스캔해 LOOSEN/TIGHTEN 제안 생성, 반영은 사람 편집으로만). 자동 반영 금지는
  계속 유효(`gold_digger.md` 의 VOC 비대칭). 잔여: 축적된 피드백 표본으로 루브릭 정밀도(사람 판정과의
  일치율)를 집계 측정하는 지표.
- **루브릭 시트 왕복** — 현재 웹 저작 전용(I40).
- **`PRODUCES_SQL` 턴의 수치 grounding** — gold 결과의 핵심 셀이 자연어 답변에 tolerance 내로 등장하는지.
  "거의 전부 rule 로 잠글 수 있다"고 본 지점인데 이 build 범위 밖.
- **DirectAnswer 덮어쓰기 버그** — `NodataRespondentNode` 가 직접답변 텍스트를 덮을 수 있다. 별도 작업
  (다른 워크스페이스에서 수정 중). 병합 전까지 직접답변 턴 루브릭은 실효성이 제한된다
  (`test_infrastructure.md` §10.5 Known limitation).
