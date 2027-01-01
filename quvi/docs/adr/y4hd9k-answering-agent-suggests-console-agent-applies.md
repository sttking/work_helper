# y4hd9k. 답하는 agent 는 console agent 의 편집을 Suggestion 으로 남기고, console agent 가 반영한다 — Test Case 는 만들기·고치기·지우기 모두 Suggestion 이다 — Decision Record

> ⚠️ **Partially superseded by ADR [`zzypv8`](zzypv8-a-person-presses-the-card-that-judges-a-suggestion-or-gold-candidate.md)** (2026-10-15) — D4(반영은 QuviBot 이 편집 도구로 실행하고 `ResolveSuggestion` 으로 닫는다)는 QuviBot 이 `ReviewSuggestion` 으로 세운 카드를 사람이 눌러 실행·닫는 것으로, D6(답하는 agent 는 Gold SQL 없이 자기 turn 을 남기자는 Suggestion 하나만)은 Test Case 의 칸을 그대로 받는 `SuggestAddTestCase` 가 Suggestion 큐에 남는 것으로 대체됐다. D7 의 근거에서 답하는 agent 의 Suggestion 이 빠졌다. 나머지는 그대로다.

> Date: 2026-10-12
> 영향 도메인: suggestion(신규), gold_digger, quvibot, mcp_server_forward, agent_custom_context, ui_glossary
> 관계: `agent_custom_context.md` §Out of scope 의 "custom context 자동 학습·제안" 항목을 **좁힌다** — 사용자에게
>   개인 custom context 를 제안하지 않는다는 것은 그대로이고, 대화에서 정해진 조직의 정의를 운영자에게 Suggestion 으로 올리는
>   길을 새로 둔다. ADR [`t6pc3m`](t6pc3m-test-case-changes-are-proposed-and-a-person-applies-them.md) 의 D4(범위는 결과
>   비교 설정 다섯 칸)와 도구 이름을 **대체한다** — 제안하고 사람이 적용한다는 D1·D2·D3 는 그대로다.
>   `gold_digger.md` I12 의 "신호는 queue 를 가르지 않는다" 를 정렬에 한정하고 기본 화면의 거르기(I27)를 둔다.
>   발단: daquv-core/quvi#1816.

## 0. 요약 / TL;DR

사용자 질문에 답하는 agent(SQL_AGENT)는 대화에서 정해진 조직의 정의를 남길 때, console agent(QuviBot)의 Semantic
Layer·context 편집 도구마다 하나씩 선 Suggest 도구(`SuggestAddExpression`·`SuggestEditColumn` … 11개)로 그 편집 호출을
**Suggestion** 으로 남긴다. 반영은 운영자가 QuviBot 으로 그 호출을 Branch 에서 실행하는 것이고 판정은 QuviBot 에서 닫는다.
Test Case 는 만들기·고치기(질문·Gold SQL 포함)·지우기 모두 QuviBot 이 Suggestion 으로 내고 사람이 카드의 [Apply] 로 적용한다. 답하는
agent 는 Test Case 쪽에서 자기 turn 을 남기자는 Suggestion 하나만 내고, 그것은 Gold Digger 큐의 기본 화면에 서는 근거가 된다.
Gold Digger 큐의 기본 화면은 근거 있는 turn 만 세운다.

## 1. 맥락 / Context

- #1816: 사용자 요청과 Human-in-the-Loop 답변 중 의미 있는 것을 선별해
  지식으로 자산화하는 도구가 있는가. 있는 것은 Gold Digger 하나였고, 승격된 것은 평가용 Gold 로만 갔다. ReQuestion
  의 답은 그 turn 의 다음 질문 history 에만 실리고 끝났다.
- custom context(Memory·Skill)는 개인화와 배포별 정의를 담으려고 들인 자리다. 그런데 그 자리를 채우는 길은
  사람의 명시적 등록뿐이었고, spec 은 "사용자가 반복하는 요구를 관찰해 custom context 를 제안하지 않는다" 를
  범위 밖에 두었다. 자리는 있는데 대화에서 그 자리까지 가는 길이 없었다.
- 토큰 공간의 continual learning 에서 반복되는 관측(근거: `knowledge-storage/thinking/gold_set_growth.md`,
  `knowledge-storage/thinking/semantic_layer_personalization.md`, `knowledge-storage/thinking/trajectory_reuse.md`,
  `knowledge-storage/thinking/drift_maintenance.md`):
  - 사람이 고르지 않은 채 쌓이는 정의는 답을 낫게 하지 못한다. 기계는 제안하고 정렬하되 판정하지 않는다.
  - 운영자의 개입은 줄일 비용이 아니라 루프의 입력이다 — 조직의 암묵지는 누가 물어볼 때만 나온다. ReQuestion 이
    바로 그 물어보는 자리다.
  - 쌓이는 곳은 일회성 기록이 아니라 공유 catalog(Semantic Layer)여야 효과가 누적된다.
  - 전체를 다시 쓰지 말고 항목 단위로 넣는다. 틀린 설명은 없는 설명보다 나쁘다.
- 그 turn 에서 무엇이 정해졌는지 가장 잘 아는 것은 답하는 agent 자신이다 — 왜 되물었는지, 답이 무엇을 확정했는지, SQL
  의 어디에 반영했는지. Semantic Layer 를 고치는 손은 이미 console agent 에 있다.
- 답하는 agent 뒤에는 운영자가 아니라 질문한 사람이 있고, 외부 API·MCP 로도 불린다 — 쓰기를 주면 사용자의 대화가 그대로
  배포의 정의가 된다.
- Test Case 는 정답 기준이다. t6pc3m 은 결과 비교 설정만 제안으로 열었는데, 운영 중에 질문·Gold SQL 을 고치고 케이스를
  만들고 지우는 일도 QuviBot 대화 안에서 끝나야 했다.
- 모든 NL2SQL turn 이 Gold Candidate 가 되어 큐가 "고마워"·"그럼 3월은?" 같은 turn 으로 채워졌다.

## 2. 결정 / Decision

- **D1. 답하는 agent 의 Suggestion 은 console agent 편집 도구마다 하나씩 선 Suggest 도구로 낸다.** 짝은 AddExpression·
  EditExpression·DeleteExpression·EditColumn·EditTable·AddJoin·EditJoin·DeleteJoin·AddContext·EditContext·DeleteContext.
  호출은 짝의 이름과 인자로 Suggestion 에 남고, 아무것도 쓰지 않는다.
- **D2. Suggest 도구의 인자는 짝의 인자에서 etag·confirm 을 빼고 reason(필수)·said 를 더한 것과 같다.** seed 에 사본으로 두고,
  property 테스트가 둘이 갈리면 실패한다.
- **D3. Suggest 도구는 opt-in 이고 Deferred 다.** 기본 배선에 없고 Resident 도 아니다 — 운영자가 SQL_AGENT node 에 붙여야 하고,
  붙인 node 에서 도구가 열을 넘으면 이름만 실린다(그룹 "Semantic Layer·context Suggestion").
- **D4. 반영은 QuviBot 이 그 호출을 자기 편집 도구로 Branch 에서 실행하는 것이다.** `ListSuggestions` 로 읽고,
  실행한 뒤 `ResolveSuggestion` 으로 반영함(Branch 이름)·버림(사유)을 남긴다. 같은 자리를 겨눈 건수는 정렬 기준일
  뿐이다. 화면은 큐를 보이고 QuviBot 으로 넘길 뿐 닫지 않는다.
- **D5. Test Case 는 `SuggestAddTestCase`·`SuggestEditTestCase`·`SuggestDeleteTestCase` 로 Suggestion 을 내고, 사람이 카드의 [Apply]
  로 적용한다.** `SuggestEditTestCase` 는 `ProposeTestCaseChange` 를 개명한 것이고 질문·Gold SQL 을 더한다. 카드는 케이스를
  내부 식별자로 든다 — 지우면 번호가 다시 매겨진다.
- **D6. 답하는 agent 는 Test Case 쪽에서 `SuggestAddTestCase` 하나만 쓴다 — 자기 turn 을 남기자는 Suggestion 이다.** 근거는
  "사용자가 조건을 확정해 정답을 가릴 수 있다" 이고 답이 맞았다는 판단이 아니다. 그 agent 가 남긴 독립 질문이 그 turn 의 재작성
  제안이 되고, 등록은 Gold Digger 검수자가 한다. 고치기·지우기는 주지 않는다.
- **D7. Gold Digger 큐의 기본 화면은 근거 있는 turn 만 세운다.** 근거는 사용자 신호·신고·D6 의 Suggestion 이다. 근거 없는 turn 은
  지우지 않고 "전체" 에 둔다.
- **D8. Suggestion 은 전용 table 없이 긴 text 저장소에 둔다.** 접근이 미결인 실험이라 걷어낼 때 schema 변경이 없게
  한다.

**버린 접근.**
- *답이 나간 뒤 따로 도는 LLM 이 대화를 다시 읽어 정의를 초안하고, 운영자가 화면에서 승인하면 화면이 Branch 에 쓴다* —
  그 LLM 은 답하는 agent 보다 재료가 적고, 화면이 Branch 에 쓰면 console agent 의 편집과 같은 쓰기의 창구가 한 channel 에
  둘이 된다.
- *답하는 agent 에게 console agent 의 쓰기 도구를 그대로 준다* — 사용자의 대화가 그대로 배포의 정의가 된다. 권한 등급으로
  가르는 길은 같은 agent 가 여러 표면으로 들어와 집행되지 않는다.
- *console agent 의 Semantic Layer·context 도구까지 Suggestion 으로 바꾼다* — Branch 쓰기가 이미 제안이고 Pull Request 승인이 판정이다.
  두 번 승인하게 되고, Suggestion 상태의 변경은 Branch 테스트에 실리지 않아 고치고·돌려 보고·다시 고치는 흐름이 끊긴다.
- *Suggestion 을 도구 하나로 감싼다(편집 도구 이름과 형식 없는 인자를 받는 단일 도구)* — 모델이 짝의 schema 를 보지 못한 채 인자를
  짓고, 틀린 모양은 서버가 사후에 거절한다. 도구 수가 적다는 이점은 Deferred 가 이미 준다.
- *`ListAnalysisContexts`·`GetAnalysisContext`·`Skill` 을 SQL_AGENT 의 Resident 로 올린다* — Suggest 도구를 붙였을 때 답하는 흐름의
  `LoadTools` 한 번을 아끼지만, 거의 매 질문 부르는 도구가 아니라 Resident 의 정의에 맞지 않고 붙이지 않은 배포에도 정의째
  실린다. `GetTableSchema`·`ExecuteSql` 은 이미 Resident 라 Suggest 도구를 붙여도 밀리지 않는다.
- *짝의 정의에서 Suggest 도구를 기동 때 자동으로 만든다* — 사본 drift 는 막지만 seed 에 없는 도구가 생겨 이름 계약 검사·node 배선·
  MCP 노출 목록이 모두 갈라진다. 사본 + 거울 테스트가 같은 보증을 더 적은 장치로 준다.
- *같은 자리를 N 번 겨누면 자동으로 넣는다* — 신호가 승급 권한을 갖지 않는다는 Gold 의 선과 같다. 건수는 많은
  사람이 같은 것을 물었다는 뜻이지 그 답이 이 조직의 정의라는 뜻이 아니다.
- *사용자에게 "이걸 내 Memory 로 남길까요?" 를 묻는다* — 물어서 얻는 응답은 신호가 아니고(`gold_digger.md` I15),
  개인 선호를 조직 규칙으로 올리는 길이 열린다. 개인 custom context 는 소유자의 명시적 등록으로 남는다.
- *Note 로 옮긴다* — Note 의 영구 지식 입구는 운영자가 등록한 Document Query 하나다. 대화에서 정해진 정의는 그 입구의
  모양(고객 DB 의 행)이 아니다.
- *문장이 비슷한 Suggestion 을 LLM 으로 묶는다* — 묶음이 틀리면 운영자가 한 번에 여럿을 잘못 판정한다. 결정적인 "같은
  자리" 만 센다.
- *답하는 agent 에게 Test Case 고치기·지우기 Suggest 도구를 준다* — 그 agent 는 Test Case 를 보지 못하고, 보게 하면 정답지를 읽게 된다.
  기준을 피평가자가 고치자고 하는 통로다.
- *답하는 agent 의 Suggestion 을 Gold Candidate 의 유일한 입구로 둔다* — agent 가 틀린 turn, 즉 가장 값진 실패가 큐에서 빠진다.
- *기본 화면을 거르지 않고 근거 순으로 정렬만 한다* — 근거 없는 turn 이 그대로 목록에 남아 큐가 난잡한 문제가 풀리지 않는다.

## 3. 근거 / Why

부등호를 정한 것은 셋이다. 첫째, 이 조직의 기준으로 맞는지는 그 조직의 사람만 가린다 — 사람을 빼는 설계는 정의를 빨리
쌓는 대신 틀린 정의를 멀쩡하게 쌓는다. 그래서 자동화는 판정 앞(Suggestion·정렬)에만 둔다. 둘째, 쓰기의 주인은 뒤에 있는 사람으로
정해진다 — 운영자가 뒤에 있는 console agent 는 Branch 에 쓰고, 질문한 사람이 뒤에 있는 답하는 agent 는 Suggestion 을 남긴다. 셋째, 재는
기준과 재는 대상을 섞지 않는다 — Test Case 는 누구의 손으로도 사람의 [Apply] 없이 바뀌지 않고, 답하는 agent 는 자기 답을
정답지로 올리지 못한다. 그 agent 가 할 수 있는 말은 "이 질문은 조건이 확정됐다" 뿐이고, 그것은 사실에 대한 진술이라 자기
채점이 아니다.

Suggest 도구를 편집 도구마다 두는 것은 Suggestion 이 반영 때 그 편집 도구로 그대로 실행되기 때문이다. Suggestion 을 짓는 모델이 짝의 schema 를
보고 있는 것이 인자를 맞게 짓는 가장 직접적인 길이고, 같은 모양의 호출이라 Suggestion 에서 반영까지 옮겨 적을 것이 없다. 그 대가인
도구 수는 Deferred 가 이름 한 줄로 줄이고, 사본이 갈리는 위험은 거울 테스트가 빌드에서 잡는다.

## 4. 함의 / Consequences

- **`suggestion.md`** (신규) — 이 domain 의 invariant 전부. Vocabulary 의 Suggest 도구, I13 의 opt-in·Deferred.
- **`gold_digger.md`** — 같은 화면에 Suggestion 큐가 선다는 것과 Gold 와 다른 물건이라는 것. I12 를 정렬에 한정하고
  I27(기본 화면, 답하는 agent 의 Test Case Suggestion)을 더한다.
- **`quvibot.md`** — Test Case Suggest 도구 셋과 Suggestion 큐 도구 둘.
- **`mcp_server_forward.md`** — BOT 표면에 Test Case Suggest 도구 셋(가이드), Suggestion 큐는 서지 않는다.
- **`agent_custom_context.md`** — §Out of scope 의 "자동 학습·제안" 을 "개인 custom context 를 사용자에게 제안하지
  않는다" 로 좁히고 Suggestion 을 가리킨다.
- **`ui_glossary.md`** — `Suggestion` 표기와 뜻. `Proposal` 의 쓰지 않는 말에서 `Suggestion` 을 뺀다.

## 5. 의도된 비대칭 / 예외

- Gold 의 등록은 평가 기준을 키우고 Suggestion 의 반영은 agent 가 읽는 정의를 키운다. 같은 화면이지만
  서로를 대신하지 않는다 — Suggestion 을 반영해도 Gold 는 생기지 않고, Gold 를 등록해도 정의는 안 생긴다.
- 반영은 "Branch 에 썼다" 이지 "운영에 반영됐다" 가 아니다. 그 Branch 가 merge 없이 닫히면 그 편집도 버려진다.

## Appendix

### Changelog
- **2026-10-12** — 신규 작성.
