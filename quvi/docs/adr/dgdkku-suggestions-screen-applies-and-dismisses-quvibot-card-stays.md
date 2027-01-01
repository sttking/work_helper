# dgdkku. Suggestions 화면에서도 반영·버림을 누른다 — QuviBot 의 판정 카드는 그대로 둔다 — Decision Record

⚠️ **Partially superseded by ADR [qk35bd](qk35bd-a-discard-reason-is-optional-and-quvibot-fills-it-on-the-card.md)** (2026-11-20) — §0's [버림…] needing a reason to close (the reason field still opens and may be left empty): a discard reason is optional, and QuviBot fills it in on the judgment card; the rest stands.

> Date: 2026-10-26
> 영향 도메인: suggestion · quvibot · ui_ux · mcp_server_forward
> 관계: ADR [`zzypv8`](zzypv8-a-person-presses-the-card-that-judges-a-suggestion-or-gold-candidate.md) 의 D5(화면은 큐·상세만
>   남기고 판정 버튼을 걷는다)를 **대체한다**. zzypv8 의 D3(판정은 사람이 누르는 것, 누른 인자가 그대로 실행된다)는 그대로다.

## 0. 요약 / TL;DR

- Suggestions 화면의 보기에 **[반영] · [대화하기] · [버림…]** 이 선다. 고칠 게 없으면 화면에서 끝내고, 고칠 게 있으면
  [대화하기] 가 QuviBot 작성기를 채워 연다.
- 목록에서 **새 Test Case Suggestion 을 골라 한 번에 반영**한다. 한 건씩 반영하는 것과 같은 길이라 Gold SQL 이 안 도는 건은
  미판정으로 남는다.
- QuviBot 의 판정 카드([반영]·[버림])는 그대로 둔다. 두 창구는 같은 서버 길(`/suggestions/{id}/apply`·`dismiss`)을 탄다.
  이것은 UX-I1(쓰기 창구는 channel 당 하나)의 명시된 예외다.

## 1. 맥락 / Context

- zzypv8 은 Gold 판정에 필요한 일 — turn 읽기, 앞선 turn 에서 독립 질문 쓰기, 틀린 SQL 고쳐 돌려 보기 — 이 대화에 있다고 보고,
  화면의 판정 버튼을 걷어 모든 판정을 QuviBot 의 카드로 보냈다.
- Gold Candidate 가 은퇴하고(r7gq4m) 큐에 오는 것은 질문과 Gold SQL 을 다 갖춘 Suggestion 이 됐다. MCP 로 부른 QuviBot 의
  `SuggestAddTestCase` 도 이 큐로 온다. 고칠 것이 없는 Suggestion 에는 대화로 갈 이유가 없다.
- 실제로 검토를 마친 새 Test Case 32건을 큐에 올리자, 등록하려면 건마다 작성기 열기 → 보내기 → 카드 → [반영] 을 32번
  해야 했다. 사람은 "대화에서 고치는 버튼도 있고 승인하는 버튼도 있으면 된다" 고 정했다.

## 2. 결정 / Decision

- **D1. 화면 보기에 [반영] · [대화하기] · [버림…].**
  - 보기는 카드와 같은 내용을 보인다: 편집 Suggestion 은 겨눈 자리의 지금 값 → 바꿀 값(긴 칸은 diff), 새 Test Case 는 질문·
    Gold SQL 전문과 실행 확인. 카드를 세우는 도구를 그대로 불러 읽으므로 두 창구가 보이는 것이 갈리지 않는다.
  - [반영] 은 보이는 인자 그대로 화면 위 버전 막대의 Branch 에 누른 사람으로 실행한다. main 이면 버튼이 그 까닭을 말하고
    눌리지 않는다. 편집 도구가 함께 바뀌는 것을 보이며 확인을 요구하면 그 목록을 보이고 다시 확인을 받는다 — 카드와 같다.
  - [버림…] 은 사유 칸을 열고, 사유가 있어야 닫는다.
  - [대화하기] 는 지금의 [QuviBot 에서 반영] 을 이름만 바꾼 것이다. 작성기를 채워 열 뿐 보내지 않는다. 목록의 행에도 선다.
- **D2. 목록에서 새 Test Case 를 골라 한 번에 반영한다.** 한 건씩 같은 길로 보내고, 실행되지 않는 건은 미판정으로 남긴 채
  그 까닭을 알린다. 편집 Suggestion 은 함께 바뀌는 것을 건마다 확인해야 할 수 있어 고를 수 없다.
- **D3. QuviBot 의 카드는 그대로다.** 카드에는 [대화하기] 가 없다 — 카드가 떠 있어도 대화는 이어 쓸 수 있다(카드는 대화를
  막지 않는다).

**버린 접근.**
- *카드를 걷고 화면만 남긴다* — 대화에서 인자를 다듬은 뒤 그 자리에서 누를 곳이 없어진다.
- *카드는 고치기 전용으로 두고, 고친 결과를 다시 Suggestion 으로 돌려놓는다* — 쓰기 창구는 하나로 남지만, 대화에서 고친 것을
  반영하려면 화면으로 한 번 더 가야 한다.

## 3. 근거 / Why

판정이 사람의 누름이어야 한다는 것(zzypv8 의 근거 첫째)은 화면 버튼도 지킨다: 누르기 전에 무엇이 실행되는지 보이고, 보인
인자가 그대로 실행된다. 대화로만 보내야 할 이유는 "판정에 필요한 일이 대화에 있다" 였는데, 고칠 게 없는 Suggestion 에는 그
일이 없다. 창구가 둘이 되는 비용(UX-I1 의 "어디서 바꾸나")은 두 창구가 한 서버 길을 공유해 검사·Branch·확인이 갈리지 않는
것으로 줄이고, 고칠 게 없으면 화면, 있으면 대화라는 구분으로 갈 곳을 정한다.

## 4. 함의 / Consequences

- **`suggestion.md`** — 상태·동작(Applied, apply, hand over → talk it over), SG-I2(누른 곳의 Branch), SG-I14(화면 또는 카드),
  SG-A1, 한 번에 반영의 비대칭(SG-A6), 범위 밖의 MCP 줄.
- **`ui_ux.md`** — UX-I1 에 이 예외.
- **`quvibot.md`** — BOT-A5 에 화면도 같은 판정을 누른다는 것.
- **`mcp_server_forward.md`** — 판정하는 곳을 콘솔(화면 또는 대화)로.
- 서버는 반영·버림 경로를 새로 두지 않는다 — 카드가 부르던 것을 화면도 부른다. 보기의 지금 값 → 바꿀 값은 카드를 세우는
  도구를 그대로 부르는 읽기 경로(`/suggestions/{id}/card`)로 받는다.

## 5. 의도된 비대칭 / 예외

- **한 번에 반영은 새 Test Case 만.** 편집 Suggestion 은 함께 바뀌는 것(지워지는 파생 정의 등)의 확인이 건마다 다르다.
- (없음 — 처음에 둔 "화면은 지금 값을 보이지 않는다" 는 걷었다. 아래 Changelog.)

## Appendix

### Changelog

- 2026-10-26 — 처음 씀.
- 2026-10-26 — 화면 보기도 편집 Suggestion 의 지금 값 → 바꿀 값(diff)을 보인다. 무엇이 바뀌는지 모른 채 [반영] 을 누르게
  두지 않는다.
