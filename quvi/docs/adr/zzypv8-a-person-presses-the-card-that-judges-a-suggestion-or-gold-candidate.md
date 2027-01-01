# zzypv8. Suggestion 과 Gold Candidate 는 QuviBot 이 세운 카드를 사람이 눌러 판정한다 — Test Case Suggestion 은 Test Case 의 칸을 그대로 쓴다 — Decision Record

⚠️ **Partially superseded by ADR [qk35bd](qk35bd-a-discard-reason-is-optional-and-quvibot-fills-it-on-the-card.md)** (2026-11-20) — §0 and §2 [버림] (closing with a reason the person wrote) and the §5 asymmetry that a discard needs a reason: a discard reason is optional, and QuviBot fills it in on the judgment card; the rest stands, D3 (a person presses the judgment and what is pressed runs) included.

> Date: 2026-10-15
> 영향 도메인: suggestion, gold_digger, quvibot, mcp_server_forward, ui_glossary
> 관계: ADR [`y4hd9k`](y4hd9k-answering-agent-suggests-console-agent-applies.md) 의 D4(반영은 QuviBot 이 편집 도구로 실행하고
>   `ResolveSuggestion` 으로 닫는다)·D6(답하는 agent 는 자기 turn 을 남기자는 Suggestion 하나만, Gold SQL 없이)·D7 의 근거 하나(답하는
>   agent 의 Test Case Suggestion)를 **대체한다**. `gold_digger.md` §4 "승인 창구" 의 창구를 Gold Digger 화면에서 QuviBot 의 카드로
>   옮긴다 — 승인은 SQL 과 실행 결과가 보이는 창구에서 사람이 누를 때만 받는다는 것은 그대로다.

## 0. 요약 / TL;DR

- **Test Case Suggest 도구 셋은 Test Case 의 칸을 그대로 받는다.** 칸 이름은 Agent Test 의 반입 형식과 같다. 답하는 agent 와
  QuviBot 이 같은 schema 를 쓰고, 다른 것은 응답이다: QuviBot 에서는 카드가 서고, 답하는 agent 에서는 Suggestion 큐에 남는다.
- **Suggestion 의 판정은 `ReviewSuggestion` 이 세운 카드를 사람이 눌러 한다.** [반영] 은 그 편집(또는 새 Test Case)을 이 대화의
  Branch 에 누른 사람으로 실행하고 닫는다. [버림] 은 사유와 함께 닫는다. 모델이 판정을 남기는 길은 없다.
- **Gold Candidate 의 판정도 QuviBot 의 카드로 옮긴다.** `ReviewGoldCandidate` 가 질문·SQL·실행 결과·가까운 Gold 를 카드에 세우고,
  사람이 [승인]·[기각]·[중복 아님] 을 누른다. Gold Digger 화면은 큐를 보이고 QuviBot 으로 넘길 뿐 판정 버튼이 없다.

## 1. 맥락 / Context

- `SuggestAddTestCase` 는 질문·사유가 필수이고 Gold SQL 은 선택이었다. Gold SQL 이 비면 `workflowId` 로 지정한 turn 의 마지막
  SQL 을 가져왔다. 그런데 QuviBot 은 turn 의 결과를 보고 제안하지 않는다. 답하는 agent 도 답에 나온 SQL 그대로가 아니라 제안하고
  싶은 모양으로 낼 수 있어야 한다. 대체 Gold·후속 turn·결과 비교·성능 한도·설명을 실을 칸도 없었다. 편집 Suggest 도구 11개는
  짝인 편집 도구의 인자를 그대로 받는데, Test Case 쪽만 그 규칙 밖에 있었다.
- 답하는 agent 의 Test Case Suggestion 은 Gold Candidate 를 기본 화면에 세우는 근거가 됐고, 그 질문은 재작성 제안으로 들어갔다.
  큐가 둘로 갈렸다. 편집 Suggestion 은 Suggestion 탭에, Test Case Suggestion 은 Gold Candidate 행의 꼬리표로 섰다.
- Semantic Layer·context Suggestion 의 반영은 QuviBot 이 운영자의 말을 해석해 편집 도구를 부르고 `ResolveSuggestion` 으로 닫는
  것이었다. 도구 설명이 "운영자가 정한 뒤에 부르세요" 라고 적었을 뿐, 판정을 내리는 손은 모델이었다. 모델이 "물어봤다" 고
  말하는 것은 통제가 아니다. 같은 QuviBot 에서 Test Case Suggestion 은 이미 카드였다 — 사람이 [Apply] 를 눌러야 쓰였다.
- Gold Candidate 의 판정(승인·기각·재분류·질문 재작성의 승인·거부)은 Gold Digger 화면의 버튼이었다. 틀린 답의 정답을
  보충하는 일은 그 화면의 textarea 에서 사람이 SQL 을 고치는 것이었다. QuviBot 은 그 turn 을 읽고 SQL 을 고쳐 돌려 볼 수
  있는데, 판정은 다른 창구에 있었다.

## 2. 결정 / Decision

- **D1. Test Case Suggest 도구 셋의 칸은 Test Case 의 칸이다.** 이름은 Agent Test 의 JSON 반입 형식과 같고, 반복 칸은 번호 붙은
  열 대신 배열이다.
  - `SuggestAddTestCase`: question·goldSql(필수), 대체 Gold·후속 turn·결과 비교 다섯·설명·성능 한도 셋·도구별 상한, reason(필수)·said.
  - `SuggestEditTestCase`: testId(필수)와 같은 칸, 바꿀 것만. 배열 칸은 통째로 바뀌고 빈 배열은 비운다. 같은 자리의 후속 turn 이 같은
    질문이면 이미 붙어 있던 선언(채점표·기대 Trajectory·실행 좌표)을 잇는다.
  - `SuggestDeleteTestCase`: testId·reason(필수)·said.
  - `workflowId` 로 Gold SQL 을 가져오는 지름길은 없앤다.
- **D2. 답하는 agent 와 QuviBot 은 `SuggestAddTestCase` 의 schema 를 함께 쓰고, 다른 것은 응답이다.** QuviBot 에서는 카드가 선다.
  답하는 agent 에서는 그 호출이 Suggestion 으로 큐에 남는다(도구 `SuggestAddTestCase`, 자리 = 질문). Gold Candidate 의 근거나 재작성
  제안이 되지 않는다. 답하는 agent 도 Gold SQL 을 적어 낸다. 고치기·지우기는 답하는 agent 에게 주지 않는다(y4hd9k 의 그 버린 접근은
  그대로다).
- **D3. Suggestion 은 `ReviewSuggestion`(옛 `ResolveSuggestion`)이 세운 카드를 사람이 눌러 판정한다.** 이 도구는 아무것도 쓰지도
  닫지도 않는다.
  - 편집 Suggestion: 카드에 겨눈 자리의 지금 값 → 바꿀 값이 서고, 카드가 읽은 증거(etag)를 실행할 인자에 붙인다.
  - [반영]: 그 편집을 카드를 띄운 대화의 Branch 에서 누른 사람으로 실행한다 — QuviBot 의 같은 이름 편집 도구로 실행하므로 그
    도구의 검사·증거·Audit 이 그대로 걸린다.
  - 편집 도구가 함께 바뀌는 것(지워지는 파생 정의, 이름 바꾸기에 따라 고쳐지는 본문)을 보이며 확인을 요구하면 아무것도 쓰지
    않고 카드가 그 목록을 사람에게 다시 묻는다.
  - 실행이 성공해야 반영함으로 닫힌다. main 이나 PR 이 열린 Branch 에는 쓰지 않는다.
  - 새 Test Case Suggestion 이면 카드는 `SuggestAddTestCase` 의 카드이고, [반영] 이 그 Branch 에 등록하며 닫는다.
  - [버림]: 카드에 사람이 적은 사유와 함께 닫는다.
  - 운영자와 함께 다듬은 인자는 `arguments` 로 넘긴다. 카드에 서는 것이 그 인자이고, 누르면 그대로 실행된다.
- **D4. Gold Candidate 의 판정은 `ReviewGoldCandidate` 가 세운 카드를 사람이 눌러 한다.**
  - 카드에 서는 것: 등록할 질문(발화와 다르면 그 차이), 등록할 Gold SQL(실행한 문장과 다르면 그 차이), 그 SQL 의 실행 결과(20행과
    전체 행 수), 결과 비교·성능 한도 설정, 중복 상대, 지금의 Gold 셋에서 가까운 케이스.
  - [승인] 은 카드에 선 질문·SQL·설정 그대로 카드를 띄운 대화의 Branch 에 등록한다. 질문 재작성의 승인도 그 누름이다.
  - 후보는 [승인]·[기각], 중복으로 판정된 것은 [중복 아님] 이 선다.
  - 앞선 turn 에 기대는 발화는 독립 질문이 없으면 카드가 서지 않는다. 앞선 turn 들이 돌아와 agent 가 질문을 쓴다.
  - 의존 문장은 카드가 서지 않는다.
- **D5. Gold Digger 화면은 큐·상세·재작성 보기만 남기고 판정 버튼을 걷는다.** 행마다 [QuviBot 에서 검수] 가 그 문장을 QuviBot
  작성기에 채워 연다. 화면의 질문 재작성 승인·거부도 걷는다 — 등록할 질문의 판정은 카드다.
- **D6. 후보를 읽는 목록 도구는 두지 않는다.** 큐는 화면이고, QuviBot 은 넘겨받은 문장 하나를 판정 카드로 세운다.
- **D7. MCP 표면에는 두 Review 도구가 서지 않는다.** 그 channel 에는 카드를 그릴 화면이 없다. Test Case Suggest 도구 셋은 전처럼
  사람이 따라 할 가이드를 돌려준다.

**버린 접근.**
- *`ResolveSuggestion` 을 두고 도구 설명으로 "운영자가 정한 뒤에" 를 지키게 한다* — 판정을 내리는 손이 모델이고, 모델이 정했다고
  말하는 것은 통제가 아니다. 같은 화면에서 Test Case 는 이미 카드였다.
- *카드의 [반영] 이 판정만 기록하고 편집은 QuviBot 이 한다* — 편집을 실행하는 것은 여전히 모델의 손이고, 사람이 누른 것과 실행된
  것이 같다는 보증이 없다.
- *Suggestion 을 질문한 사람에게 카드로 묻는다* — 조직의 정의인지는 운영자가 판정하고, 물어서 얻는 응답은 신호가 아니다
  (`suggestion.md` I7, `gold_digger.md` I15).
- *Gold 판정을 `SuggestAddTestCase` 의 후보 칸 하나로 잇는다* — D1 에서 걷어낸 turn 지름길이 다른 이름으로 돌아오고, 한 도구가
  "새 케이스 제안" 과 "후보 판정" 두 일을 한다.
- *Gold 후보를 신호 순으로 읽는 목록 도구를 둔다* — 도구는 있는 것만으로 매 대화에 실린다. 큐는 이미 화면이 보인다.
- *화면의 판정 버튼을 두고 QuviBot 카드를 더한다* — 같은 판정의 쓰기 창구가 한 channel 에 둘이 된다(`ui_ux.md` I1).

## 3. 근거 / Why

부등호를 정한 것은 둘이다. 첫째, 판정을 기록하는 손이 사람이어야 판정이다. 카드는 사람이 무엇에 동의하는지를 누르기 전에
그대로 보이고, 누른 것과 실행되는 것이 같은 인자다. 모델이 운영자의 말을 해석해 닫는 길을 두면, 그 해석이 판정에 끼어든다.
둘째, 같은 물건은 같은 모양이어야 옮겨 적을 것이 없다. Test Case Suggestion 이 Test Case 의 칸을 그대로 받으면, 답하는 agent 가
남긴 것과 QuviBot 이 세우는 카드와 등록되는 Test Case 가 같은 칸이다. 지름길(`workflowId`)은 제안하는 쪽의 사정을 schema 에
들인 것이라 걷는다.

Gold 의 판정을 화면에서 대화로 옮기는 것은 판정에 필요한 일이 대화에 있기 때문이다 — 그 turn 을 읽고, 앞선 turn 에서 독립 질문을
쓰고, 틀린 SQL 을 고쳐 돌려 본다. 화면은 그 일을 사람 손으로 하게 했다. 승인이 화면에 떠 있는 SQL·결과에 대한 사람의 누름이어야
한다는 규칙은 카드가 그대로 지킨다.

## 4. 함의 / Consequences

- **`suggestion.md`** — Vocabulary(Suggestion 에 새 Test Case 가 든다, Suggest 도구에 `SuggestAddTestCase`), I13(Test Case Suggestion 의
  모양), I14(판정 창구는 카드), §4 Contracts(카드 세우기·반영·버림), §5(Test Case 가 이 큐에 선다).
- **`gold_digger.md`** — §1(판정 창구), I27(근거에서 답하는 agent 의 Suggestion 을 뺀다), §4 재작성·승인·승인 창구, §5 등록 질문의 비대칭.
- **`quvibot.md`** — Test Case Suggest 도구의 칸, `ReviewSuggestion`·`ReviewGoldCandidate`.
- **`mcp_server_forward.md`** — 두 Review 도구는 이 표면에 서지 않는다.
- **기존 배포** — `ResolveSuggestion` 은 seed 의 `formerNames` 로 기동 때 `ReviewSuggestion` 으로 옮겨진다. `ReviewGoldCandidate` 는 새 도구라
  기본 배선(`defaultIn`)이 새로 만드는 node 에만 붙는다 — 이미 있는 QuviBot node 에는 운영자가 Pipeline 화면에서 붙여야 Gold 판정
  카드가 선다. 붙이기 전에는 Gold Digger 화면에서도 판정할 수 없다.
- **질문 재작성 거부의 사유** — 화면에서 재작성을 거부하며 남기던 사유(다음 재작성의 규칙이 되던 것)는 이 결정으로 남지 않는다.
  재작성 제안은 화면의 재작성 보기와 agent 가 읽는 재료로 남는다.

## 5. 의도된 비대칭 / 예외

- **QuviBot 자신의 Semantic Layer 편집은 카드 없이 Branch 에 쓰고, 답하는 agent 의 Suggestion 은 카드로 반영한다.** 앞의 것은 운영자가
  시킨 편집이고 Pull Request 가 판정이다(y4hd9k 의 버린 접근 "console agent 의 편집 도구까지 Suggestion 으로" 그대로). 뒤의 것은
  질문한 사람의 대화에서 온 정의라, 조직의 정의로 받아들이는 판정이 따로 있다.
- **Suggestion 의 버림에는 사유가 필요하고 Gold 의 기각에는 없다.** 다음에 같은 자리를 겨눈 Suggestion 을 볼 사람은 그 사유로
  판정하지만, 기각된 Gold Candidate 는 다시 큐에 서지 않는다.

## Appendix

### Changelog
- **2026-10-15** — 신규 작성.
