# 33yypy. Column Label 은 운영자가 QuviBot 에게 시켜서도 고친다 — Decision Record

> Date: 2026-10-04
> 영향 도메인: column_label_gate, quvibot, mcp_server_forward, web_quvi, tui
> 관계: ADR [0135](0135-operational-settings-move-to-screens.md) **D4 의 column label 절반을 고쳐 쓴다.**
>   0135 의 나머지(설정의 화면 이동 전체)와 D4 의 code mapping 절반은 그대로다.
>   [0160](0160-labels-are-approved-by-default-reject-teaches-the-next-one.md) 이 승인을 없앤 것이 이 결정의 전제다.

## 1. 맥락 / Context

결과 열 이름은 두 자리에서 온다. Semantic Layer element 의 label 이 있으면 그것이고, 없으면 Column Label
저장소의 ACTIVE 행이다(LABEL node 가 짓고 쌓는다). 두 자리 모두 QuviBot 이 손대지 못했다.

- Semantic Layer label 은 `quvibot.md` 가 "운영자 결정 영역이라 자동 개선 가치가 부족" 하다며 element 편집
  범위에서 뺐다. 화면(element 편집 모달)과 JSON import 로만 고친다.
- Column Label 저장소는 0135 D4 가 **영구적 거절** 로 화면에만 두었다. 근거는 "LLM 이 만든 라벨을 LLM 이
  승인하게 된다 — 자동의 감사를 자동에게 주면 감사가 사라진다" 였다.

그런데 운영자가 틀린 열 이름을 발견하는 자리는 대개 QuviBot 과 이야기하는 중이다(답을 보고, trace 를
보고, 테스트를 돌리다가). 그 자리에서 "이 열 이름 X 로 해" 를 못 하고 화면으로 가서 그 열을 찾아 눌러야
한다. `column_label_gate.md` §4 가 이미 적어 둔 한계 — **보는 사람과 누르는 사람이 다르다** — 가 운영자
한 사람 안에서도 생긴다.

## 2. 결정 / Decision

- **D1. QuviBot 에 Column Label 도구 둘을 준다 — `ListColumnLabels`(읽기)·`EditColumnLabel`(쓰기).**
  저장 위치별로 나누지 않고 운영자가 하려는 일로 나눈다. 읽기는 열마다 지금 보이는 이름·출처·두 자리의
  값을 함께 보이고, 쓰기는 "이 열 이름을 X 로" 와 "이 이름 내려" 두 가지다.
- **D2. 어디에 쓸지는 도구가 정한다.** Semantic Layer column 으로 되짚어지는 열은 그 element 의 label 에
  (working Branch), 아니면 저장소에 운영자 값으로(Universe 전체에 즉시) 쓴다. 내리기는 element label 이면
  비우고, 저장소면 그 열의 ACTIVE 행을 전부 거절한다. 응답이 어느 쪽에 썼는지(`target`)를 밝힌다.
- **D3. 판단은 운영자가 한다.** 도구는 운영자가 지목한 열만 고친다 — 도구 설명과 skill 이 이것을 못박고,
  QuviBot 이 테스트 진단 중에 스스로 내리는 것을 금한다. 저장소 쓰기는 첫 호출에서 실행하지 않고 바뀔
  내용만 돌려주며, 운영자의 동의를 받아 `confirm=true` 로 다시 불러야 쓴다. 기록(`reviewedBy`)에는
  agent 가 아니라 그 운영자가 남는다.
- **D4. `EditColumn` 에 label 인자를 더하지 않는다.** `EditColumn` 은 테스트 진단 중 자주 펼치는 도구이고
  label 은 드물게 따로 맡기는 일이다. 같은 도구에 두면 label 을 쓰지 않는 배포에서도 매번 실리고, 설명을
  고치다 label 까지 채울 수 있다.
- **D5. 절차는 제품 skill 하나(`Column Label 정리`)에 둔다.** 해소 순서, 내릴지 정할지, 확인 절차. 드물게
  하는 일이라 매 대화에 싣지 않는다.

**버린 접근.**
- *Semantic Layer label 도구와 저장소 상태 도구를 따로*(`SetColumnLabel`·`SetColumnLabelStatus`) — 이름이
  거의 같은 두 도구가 서로 다른 저장 위치를 고치고, 매 호출마다 "이 이름은 어느 쪽 것인가" 를 agent 가
  맞춰야 한다. 그 판정이 해소 순서와 갈리면 고쳐도 안 보이는 쪽을 고친다.
- *한 도구에 두 저장 위치를 넣되 agent 가 고르게* — 위와 같은 판정을 인자로 옮긴 것일 뿐이다.

## 3. 근거 / Why

**0135 D4 의 전제가 0160 으로 사라졌다.** D4 가 막은 것은 *승인* 이었다 — 자동 판정을 사람이 감사하는
자리를 agent 에게 주면 감사가 사라진다. 0160 이 그 승인을 없앴다: 라벨은 생성 즉시 ACTIVE 이고 사람의
일은 잘못된 것을 **내리는** 것뿐이다. 남은 쓰기는 승인이 아니라 교정(내림·지정)이고, 성격이 code
mapping·Semantic Layer 편집과 같은 큐레이션이다. `ui_ux.md` I6 의 영구적 거절 대상(승인·자격·되돌릴 수
없는 것)에 더는 들지 않는다 — 내린 이름은 운영자가 다시 정하면 되살아나고, Semantic Layer 쪽은 Branch
위다.

**그래도 판단 주체는 바꾸지 않는다.** 저장소에서 내린 이름은 LABEL node prompt 에 "쓰지 말 이름" 으로
실려 다음 저작을 가르친다(`column_label_gate.md` I3). agent 가 스스로 내리면 agent 의 판단이 다음 저작을
가르치게 되고, 그건 0135 가 걱정한 "자동의 감사를 자동에게" 의 다른 모양이다. 그래서 D3 은 손만 넘기고
판단은 넘기지 않는다. 확인 단계는 그 경계를 프로토콜로 잡는 장치다 — `SetColumnVisibility` 의 삭제
확인과 같은 자리이고, 같은 한계(모델이 confirm 을 스스로 채울 수 있다)를 갖는다. 그 한계를 받아들이는
이유는 저장소 쓰기의 손해가 표시 이름에 머물고 운영자가 다시 정해 되돌릴 수 있기 때문이다.

**도구 상주 비용.** QuviBot 은 Resident 도구가 없어(`quvibot.md` I12) 평소엔 두 이름만 실린다. 외부 MCP
표면에서는 정의 전체가 보이지만, 그 표면의 소비자는 운영자의 frontier agent 다.

## 4. 함의 / Consequences

- **`column_label_gate.md`** — 내림과 지정의 창구가 화면과 QuviBot 둘(channel 마다 하나)이 된다. QuviBot 은
  운영자가 지목한 열만, 저장소 쓰기는 확인 뒤에만. §4 "보는 사람과 누르는 사람이 다르다" 가 운영자 쪽에서는
  풀린다.
- **`quvibot.md`** — element 편집 범위에서 label 을 뺀 문장을 고친다. Column Label 저장소가 Un-versioned
  영역에 든다(Code Mapping 과 같은 Universe 직속).
- **`mcp_server_forward.md`** — BOT 표면이 27종이 된다. `EditColumnLabel` 의 저장소 쓰기는 BOT 표면에서
  유일하게 Branch 를 거치지 않는 write 다.
- **`web_quvi.md`·`tui.md`** — Column Label 을 "agent 에게 가지 않는 사람 축 쓰기" 예에서 뺀다.

## 5. 의도된 비대칭 / 예외

- **BOT 표면의 write 가 전부 Branch 위인 것은 아니게 된다.** `EditColumnLabel` 이 Semantic Layer 로 가면
  Branch, 저장소로 가면 즉시다. 같은 도구가 두 반영 시점을 갖는 것이 이상해 보이지만, 운영자의 지시가
  하나("이 열 이름")라 도구도 하나이고, 반영 시점은 응답의 `target` 과 확인 단계가 드러낸다.
- **화면의 Column Label 일괄 승인 버튼은 그대로다.** 0160 이후 쓰임이 거의 없지만 이 결정의 범위가 아니다.

## Appendix

### Changelog
- **2026-10-04** — 신규 작성.
