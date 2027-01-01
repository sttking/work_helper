# h7rnn3. QuviBot 은 고치는 대상의 이름도 바꾼다 — model·element·Analysis Context·custom context — Decision Record

> Date: 2026-10-07
> 영향 도메인: quvibot, semantic_layer, analytic_layer, agent_custom_context
> 관계: `agent_custom_context.md` 의 "소유·kind·이름은 생성 시점에 정해지고 수정으로 바뀌지 않는다" 에서 **이름**
>   을 뺀다(소유·kind 는 그대로). `analytic_layer.md` 의 "이름 바꾸기는 agent 창구에 없다" 를 뒤집는다.

## 1. 맥락 / Context

QuviBot 의 편집 도구는 대상의 내용만 고치고 이름은 못 바꿨다. 네 자리가 같은 모양이었다.

| 대상 | 도구 | 이름을 못 바꾼 근거 |
|---|---|---|
| model | `EditTable` | 기록 없음 — 처음부터 description 만 받았다 |
| element | `EditColumn` | 기록 없음 — `quvibot.md` 는 오히려 "명백한 LLM 혼동 case 에서만 보수적 허용" 이라 적었다 |
| Analysis Context | `EditAnalysisContext` | "이름이 이 창구의 식별자라 사람이 화면에서 한다" |
| custom memory·skill | `EditContext` | "이름은 key 다" — diff 가 version 사이에서 항목을 맞추고, universe 소유의 pipelineTypes 가 이름에 매달리고, 도구가 이름으로 대상을 짚는다 |

model·element 이름은 물리 table·column 이름이 아니라 wrapper 이름이다(`semantic_layer.md` §1.5). 화면은 이미
바꿀 수 있고, 바꾸면 rename cascade 가 그 이름을 본문에 쓴 expression·join 을 다시 쓰고, 다른 model 의 물리
table 이름과 겹치는 이름은 저장 전에 거부된다. 운영자가 이름만으로 뜻이 읽히지 않는 table(`TB_ADW_MVP009S` 류)
의 이름을 바꿔 정답률을 비교하려 했는데 QuviBot 으로는 할 수 없었다(#1683).

custom skill 의 이름은 skill 목록에 적용 조건과 함께 실려 LLM 이 그 skill 을 부를지 고르는 입력이다
(`agent_custom_context.md` I6). 이름이 판정에 영향을 주는데 고칠 방법은 지우고 다시 만드는 것뿐이었다.

## 2. 결정 / Decision

- **D1. 네 편집 도구가 새 이름 인자 `newName` 을 받는다.** 새 도구를 만들지 않는다 — 도구가 늘면 매 대화에
  이름이 하나 더 실린다. 대상을 짚는 인자(`tableName`·`columnName`·`name`)의 뜻은 그대로다.
- **D2. model·element 의 이름 변경은 화면과 같은 service 경로를 탄다.** rename cascade 로 다시 쓰일
  expression·join 이 있으면 첫 호출은 아무것도 저장하지 않고 그 목록만 돌려준다. 운영자가 확인하면 agent 가
  `confirm=true` 로 다시 부른다(`SetColumnVisibility` 와 같은 자리). 다시 쓰일 것이 없으면 바로 바뀐다.
- **D3. Analysis Context 이름은 같은 version 의 다른 Analysis Context 와 겹치면 거부한다.** 만들 때와 같은 규칙이다.
- **D4. custom memory·skill 의 이름도 바꾼다.** 소유자 안에서 겹치면 거부하고, skill 은 제품 skill 이름과 겹쳐도
  거부한다(겹친 custom skill 은 싣지 않으므로 바꾸는 순간 조용히 사라진다). universe 소유의 pipelineTypes 는 새
  이름으로 옮겨 적는다. 켜짐 상태·본문·적용 조건은 그대로다.

**버린 접근.**
- *이름 변경 전용 도구 하나(`Rename`)* — 도구가 하나 늘고, 대상 종류를 인자로 고르게 되어 짚는 규칙이 네 벌
  섞인다.
- *확인 없이 바로 적용하고 다시 쓴 목록을 결과로 알림* — 화면은 확인을 받는다. 같은 일을 창구마다 다르게 하면
  QuviBot 창구로 오는 순간 확인이 빠진다.
- *custom context 는 지우고 다시 만들기로 충분* — 본문·적용 조건·pipelineTypes 를 agent 가 손으로 다시 옮겨 적어야
  하고, 옮기다 빠뜨린 것은 아무도 모른다.

## 3. 근거 / Why

**막은 근거가 기록된 곳은 custom context 하나였고, 그 근거는 장부 처리였다.** 이름이 key 라는 세 가지 중
diff 는 이미 이름이 바뀐 항목을 "옛 이름 삭제 + 새 이름 추가" 로 보고 merge 가 그대로 반영한다 — 지우고 다시
만드는 경로가 지금 그렇게 돈다. pipelineTypes 는 새 이름으로 옮겨 적으면 되고(옛 이름의 값은 main 이 merge 전까지
읽으므로 지우지 않는다), 도구가 이름으로 대상을 짚는 것은 expression 의 `expr` 처럼 바꾼 뒤 새 이름으로 짚으면
된다. Analysis Context 의 "이름이 식별자" 도 같다 — 바꾼 뒤엔 새 이름이 식별자다.

**model·element 는 막은 근거가 없었다.** 화면이 이미 하는 일이고 cascade·겹침 검사가 service 에 있으므로, 도구가
새 이름을 넘기기만 하면 결과가 화면과 같다.

## 4. 함의 / Consequences

- **`quvibot.md`** — element 편집 범위의 "`name` 은 명백한 LLM 혼동 case 에서만 보수적 허용" 은 그대로 두고 model
  이름에도 같이 걸며, 다시 쓰일 본문이 있으면 확인을 받는다는 것을 더한다. Analytic Layer 편집 op 의 "이름 바꾸기는
  사람이 화면에서" 를 지운다. custom context 쪽에서 agent 에게 닫힌 것은 켜고 끄기만 남는다.
- **`semantic_layer.md`** — rename cascade preview 를 화면 modal 과 QuviBot 의 확인 왕복이 같이 진다.
- **`analytic_layer.md`** — agent 창구에서도 이름을 바꾼다. 겹치면 거부.
- **`agent_custom_context.md`** — 이름은 바뀔 수 있다. 바꿀 때의 거부 규칙과 pipelineTypes 옮기기.

## 5. 의도된 비대칭 / 예외

- **custom context 이름 변경은 QuviBot 창구에만 있다.** 소유자의 편집 화면은 이름을 바꾸지 않는다 — 이 결정은
  QuviBot 창구에서 시작했고, 화면에 더할지는 따로 정한다.
- **prompt·tool·response format 의 이름은 여전히 바뀌지 않는다.** 그 셋은 node 배선이 이름으로 가리키고, tool·
  response format 은 제품 소유다.

## Appendix

### Changelog
- **2026-10-07** — 신규 작성.
