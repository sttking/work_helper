# k3mw7q. 자기 PR 을 들이는 것은 Semantic Layer Maintainer 이고, 남의 PR 은 승인 하나로 들어간다 — Decision Record

> Date: 2026-10-13
> 영향 도메인: auth_and_roles · sl_version · universe · ui_glossary
> 관계: ADR [a9l6pt](a9l6pt-roles-are-many-and-main-moves-only-by-approved-pr.md) 의 "제안자는 자기 PR 을 merge 하지
>   못한다, 예외 없음" 과 "필요한 승인 수는 Universe 마다 1–10" 을 뒤집는다. 역할이 여럿이고 위아래가 없다는 것, main 은
>   PR 로만 바뀐다는 것, Model Owner 요건은 그대로다.

## 1. 맥락 / Context

a9l6pt 는 제안자의 자기 merge 를 예외 없이 막고, 필요한 승인 수를 Universe 설정(1–10, 0 없음)으로 뒀다. 하루 뒤
두 가지가 드러났다.

- **관리자 한 명인 배포는 Semantic Layer 를 영영 못 바꾼다.** 그 한 명이 Editor 로 PR 을 열면 본인이 제안자라
  승인도 merge 도 못 하고, 승인할 다른 사람은 없다. 요구를 채울 길이 없는 통제는 통제가 아니라 금지다.
- **필요한 승인 수를 제안자가 정한다.** Universe Admin 이 자기 Universe 의 승인 수를 쓰는데, 업그레이드 이전이
  옛 admin 을 Universe Admin + Editor + Approver 로 묶었으니 PR 을 여는 사람·승인 수를 정하는 사람·승인하는
  사람이 같은 사람이다. 조직이 제안자에게 거는 조건을 제안자가 스스로 정하면 조건이 아니다.

둘 다 같은 뿌리다. "한 사람의 뜻만으로 main 이 바뀌면 안 된다" 는 원칙이 아니라 조건이다 — 책임을 나눠 지는
사람이 둘 이상인 조직에서 성립하고, 한 사람이 전부 책임지는 조직에서는 그 사람의 뜻이 곧 조직의 뜻이다. 그 조건을
Universe 의 숫자로 표현하면 (1) 숫자는 그 Universe 에 검토할 수 있는 사람이 몇인지에 묶여 있어 독립된 값이 아니고,
(2) 누가 그 숫자를 정하느냐가 다시 같은 질문이 된다.

agent 가 사람 이름으로 고친 변경도 같은 틀에서 봤다. agent 는 tool 로 묶인 더 좁은 주체라 사람과 같은 주체는
아니지만, 시킨 사람의 판단은 agent 와 독립이 아니다. 그래서 "시킨 사람이 자기 agent 의 PR 을 승인한다" 를 따로
열지 않았다 — 혼자 넣을 수 있는 사람이면 역할로 그렇게 두고, 아니면 다른 사람이 본다.

## 2. 결정 / Decision

**"이 사람의 변경은 혼자 넣어도 된다" 는 신뢰를 사람 수에서 유도하지 않고 역할로 준다.**

- **Semantic Layer Maintainer** 역할을 더한다. Approver 가 하는 일(남의 PR 승인·merge·revert)에 더해 **자기 PR 을
  승인 없이 main 에 들인다.** Approver 는 그대로 남의 PR 만 들이고, 자기 PR 은 다른 Approver·Maintainer 가 들인다.
  제안자가 자기 PR 을 *승인* 하지 못하는 것은 그대로다 — Maintainer 는 승인하지 않고 바로 들인다.
- **Maintainer 는 branch 에서 한 걸음에 들인다.** 서버가 PR 을 열고 같은 자리에서 merge 한다 — PR 을 열고 다시
  merge 를 누르는 두 걸음은 옛 admin 이 바로 넣던 일을 바꾼다. main 이 PR 로만 바뀐다는 것은 그대로라 이력에는 PR
  로 남고, 오너 요건이나 변경 요청이 남으면 PR 도 열지 않는다.
- **남의 PR 에 필요한 승인은 한 명이고 고정이다.** Universe 마다 고르는 숫자 칸을 없앤다. 둘째 사람을 요구할지는
  Access Admin 이 그 사람에게 Approver 를 주느냐 Maintainer 를 주느냐로 정한다.
- **Model Owner 요건은 Maintainer 의 자기 PR 에도 걸린다.** 혼자 넣는 신뢰와 그 Model 주인의 동의는 다른 것이다.
  오너가 제안자 본인이면 동의로 보는 것은 그대로다. 남아 있는 변경 요청도 그대로 막는다.
- **업그레이드 이전은 옛 admin 을 Universe Admin + Editor + Maintainer 로 옮긴다.** 옛 admin 은 자기 변경을 바로
  넣던 사람이라, 업그레이드가 그 사람의 일을 바꾸지 않는다. 옛 master 는 System Admin + Access Admin 그대로다 —
  Semantic Layer 를 고치던 자리가 아니었다. a9l6pt 의 이전이 이미 돈 배포에는 둘째 단계가 돈다: 그 이전이 세운
  Approver 행(준 사람이 `migration`)을 Maintainer 로 바꾸고, 사람이 준 Approver 행은 건드리지 않는다.
- **역할을 주고 거두는 자리에 그 Universe 의 검토 인원이 보인다.** Approver 와 Maintainer 가 몇인지, 이 사람 말고
  PR 을 들일 사람이 남는지. 검토할 사람이 없는 구성은 결함이 아니라 "이 조직은 그 사람 혼자 넣는 것을 허락하지
  않았다" 는 뜻이고, 그 상태가 보이기만 하면 된다.

**버린 접근**

- **검토할 사람 수에서 승인 요건을 유도하기** (제안자 말고 Approver 가 있으면 요구, 없으면 제안자가 들임). 신뢰를
  머릿수에서 몰래 꺼내 쓰는 것이다 — 한 명이면 신뢰, 둘이면 불신. 그 신뢰는 사람마다 조직이 정하는 것이지 머릿수의
  함수가 아니다. 역할로 드러내면 Access Admin 의 명시적 결정이 된다.
- **필요한 승인 수 0 을 Universe 설정으로 열기.** 누가 0 으로 정하느냐가 남고, 제안자가 정하면 위의 모순이 그대로다.
- **시킨 사람이 자기 agent 의 PR 을 승인할 수 있게 하기.** 누구든 자기 변경을 agent 에게 시키는 것으로 승인 요건을
  지운다. 같은 결과를 원하면 그 사람에게 Maintainer 를 준다.
- **둘 이상의 승인을 요구하는 숫자 칸을 남기기.** 요구하는 고객이 아직 없고, 남기면 "누가 올리느냐" 와 "Approver 가
  줄어 PR 이 막히는 상태" 를 같이 들여야 한다. 필요해지면 그때 상한과 막힘 표시를 함께 넣는다.

## 3. 근거 / Why

a9l6pt 가 "관리자 우회" 를 버린 이유는 우회가 있으면 승인 체계가 증빙이 되지 못해서였다. Maintainer 는 우회가
아니다 — 우회는 "검토가 있는데 이 사람만 건너뛴다" 이고, Maintainer 는 "이 사람의 변경에는 둘째 사람이 없다" 를
역할로 적어 두는 것이다. 감사가 묻는 "이 변경은 누가 넣었고 누가 봤나" 에 이력은 그대로 답하고, 둘째 사람이
없었다는 사실도 역할 부여 기록으로 남는다.

a9l6pt 가 "Universe 마다 켜고 끄기" 를 버린 이유(꺼진 Universe 가 있으면 배포 단위로 통제를 말할 수 없다)는
그대로 선다 — 그래서 Universe 설정을 두지 않고 사람의 역할로 뒀다. "이 배포에서 혼자 넣을 수 있는 사람은 누구인가"
는 역할 목록 하나로 답한다.

## 4. 함의 / Consequences

- **`auth_and_roles.md`** — 역할 일곱. I1 의 역할 목록과 옛 admin 의 이전 묶음, Semantic Layer 게이트의 역할 이름.
- **`sl_version.md`** — I13: 남의 PR 은 승인 하나, 자기 PR 은 Maintainer 만, Model Owner 요건은 둘 다.
- **`universe.md`** — I16 에서 "필요한 승인 수" 가 빠지고 Model Owner 만 남는다. `quvi_universe.sl_required_approvals`
  column 은 읽지 않는 채로 남는다(배포된 changeset 은 고치지 않는다).
- **`ui_glossary.md`** — Semantic Layer Maintainer 추가.

## 5. 의도된 비대칭 / 예외

- **Approver 한 명만 있는 Universe 에서 그 사람의 PR 은 main 에 들어가지 못한다.** 결함이 아니다 — Access Admin
  이 그 사람에게 Maintainer 를 주지 않은 결정이다. 역할 화면이 그 상태를 보여 준다.
- **Maintainer 의 자기 PR 에도 Model Owner 승인이 필요하다.** 오너가 Maintainer 본인이 아니면 그 오너를 기다린다.
  혼자 넣어도 되는 사람이라도 남의 Model 주인의 동의는 대신하지 못한다.
- **제안자는 Maintainer 여도 자기 PR 을 "승인" 하지는 않는다.** 승인 기록은 남이 본 기록이다. Maintainer 의 자기
  merge 는 승인 0 으로 merge 기록에만 남는다.

## Appendix

### Changelog
- **2026-10-13** — 신규 작성.
