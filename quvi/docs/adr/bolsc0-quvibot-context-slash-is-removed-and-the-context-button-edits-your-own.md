# bolsc0. QuviBot 의 `/context` 를 걷는다 — Context 버튼이 자기 개인 custom context 를 고치고, 남의 것과 태그는 Pipeline 화면으로 간다 — Decision Record

⚠️ **Partially superseded by ADR [161anr](161anr-quring-alone-writes-a-persons-custom-context.md)** (2026-12-27) — §2 가 개인
custom context 에 정한 두 자리(console 의 Context 버튼, 소유자를 지목해 여는 Pipeline 화면)가 quvi-data 에서 없어진다. 쓰는 곳은
quring 하나다. `/context` 를 걷은 것과 pipeline type 태그의 자리는 그대로 유효하다.

> Date: 2026-10-26
> Decision: QuviBot console 의 slash command `/context` 를 없앤다. console 의 "Context" 버튼은 이 session 이 받는 것을
>   보이는 데 더해 부른 사람 자신의 개인 custom context 를 고친다(목록·만들기·고치기·켜고 끄기·지우기, commit·restore) —
>   chat part 가 있든 없든 모든 배포에서. 소유자를 지목해 남의 개인 custom context 를 여는 일(운영자만)과 prompt·response
>   format 의 pipeline type 태그 편집은 Pipeline 화면으로 옮긴다.
> Rejected: QuviBot 사용자를 chat 의 My context 로 보냄 — 다른 channel 의 다른 화면이고, QuviBot 만 있는 배포의 사용자에겐
>   chat 이 없다; 소유자 지목을 없앰 — 운영자가 한 사람의 질의에 무엇이 실렸는지 읽어야 한다(ACC-I17); 태그를 고칠 자리 없이
>   둠 — 태그를 소비하는 filter 가 화면으로 옮기므로 고치는 자리도 따라간다(UX-A7); `/context` 를 손잡이로 남김 — 화면을
>   그리는 channel 이라 UX-I7 의 두 자리 어디에도 들지 않는다
> 영향 도메인: ui_ux · agent_custom_context · tui · context · quvibot · web_quvi · auth_and_roles · pipeline
> 관계: ADR [0135](0135-operational-settings-move-to-screens.md) D9 이 손잡이로 남긴 `context` 를 걷는다. ADR
>   [ox6byw](ox6byw-context-is-edited-on-screen-and-the-menu-groups-by-context.md) §3 이 QuviBot channel 의 창구로 든
>   `/context` 가 빠지고, 그 자리에 Context 버튼이 선다. ADR [0062](0062-socket-tui-client-retirement.md) 가 socket TUI
>   client 를 은퇴시킨 결과를 끝까지 따른다. ADR [0119](0119-customer-reads-its-own-scope-one-shell.md) D4-b 가 쓰던 자리
>   (console 에서 universe 소유를 읽기 전용으로 보기)가 없어진다.

## 1. 맥락 / Context

`/context` 는 prompt · tool · response format · custom context 를 고치는 slash command 였다. 0135 D9 은 이것을
"대응 도구가 있는 손잡이" 로 세어 console 에 남겼다(`ui_ux.md` UX-I7 1행). 그 뒤 두 가지가 바뀌었다.

- **고치는 일 전부가 다른 자리를 얻었다.** ox6byw D1 로 prompt·tool·response format·운영자 소유 custom context 의 본문은
  Pipeline 화면에서 고치고, QuviBot 안에서는 admin agent 의 context 도구가 같은 일을 한다. `/context` 가 하던 일 중 그 두
  자리가 받지 않은 것은 셋뿐이었다 — 부른 사람 자신의 개인 custom context, 소유자를 지목해 남의 개인 custom context 열기,
  prompt·response format 의 pipeline type 태그.
- **화면 없는 console channel 이 없다.** socket TUI client 는 0062 로 은퇴했고, QuviBot console 은 browser 에서 화면을
  그린다 — Context 버튼의 modal, Pipeline 화면으로 가는 link. UX-I7 2행(화면이 아예 없는 channel 의 사람 몫 조작)은 여기
  해당하지 않는다.

남은 셋도 자리가 어긋나 있었다. ACC-C6 은 "user 화면이 있는 배포에서 운영자 console 은 부른 사람의 개인 context 를
보이되 고치지 못하게 한다 — console 은 같은 browser channel 이라 열어 두면 한 사람에게 쓰기 자리가 둘이 된다" 고 적었다.
그러나 ox6byw §3 은 이미 "화면은 browser channel 의 창구이고, QuviBot 의 `/context` 와 admin agent 는 QuviBot channel 의
창구다" 로 둘을 다른 channel 로 셌다. 한 문서 묶음이 같은 console 을 두 channel 셈으로 읽고 있었다. 그리고 QuviBot 만
있는 배포(chat part 꺼짐)의 운영자는 자기 개인 context 를 `/context` 로만 고칠 수 있었다.

## 2. 결정 / Decision

- **D1. `/context` 를 없앤다.** QuviBot console 의 slash command 목록에서 빠지고, 대신 서는 slash command 는 없다.
- **D2. QuviBot console 의 "Context" 버튼이 부른 사람 자신의 개인 custom context 를 고친다.** 목록·만들기·고치기·켜고
  끄기·지우기와 restore 지점(commit·restore)을 모든 배포에서 — chat part 가 있든 없든 — 연다. 이 session 이 받는 것을
  보이는 일은 그대로 한다. 대상은 늘 인증된 본인이고 소유자 인자가 없다. chat 의 My context 와 같은 core 경로
  (`/my/custom-context`)를 부른다.
- **D3. 소유자를 지목해 여는 일은 Pipeline 화면의 Custom context 탭으로 간다.** 운영자만, 소유자 고르기(Universe | userId
  로 지목한 사용자)로 열고, 지목한 사람의 개인 custom context 를 만들고·고치고·실릴 자리(agent·node)를 바꾸고·켜고 끄고·지운다. 자기 자신을 지목하면
  거절한다 — 자기 것은 자기 자리(QuviBot 의 Context, chat 의 My context)에서 고친다.
- **D4. prompt·response format 의 pipeline type 태그는 Pipeline 화면의 All prompts · Response formats 목록에서 고친다.**
  그 목록에 pipeline type filter 가 서고(UX-I14 1행), 태그 편집이 같은 자리에 선다. 태그는 version 의 배선(ADR
  [9wrv2k](9wrv2k-wiring-is-a-version-value.md))이라 version 줄이 가리키는 Branch 에서 고친다. tool 에는 여전히
  pipeline 단위 태그가 없고(ADR [hnd7rh](hnd7rh-tool-placement-is-per-node-not-per-pipeline.md)), 어느 agent tool 인자도
  태그를 고치지 않는다.
- **D5. 개인 custom context 의 commit 은 소유자의 두 화면에 선다** — chat 의 My context 와 QuviBot 의 Context. console
  agent 는 여전히 commit tool 이 없고, 편집 직전에 찍힌 commit 을 알리며 돌아갈 자리를 말한다. 그 자리는 이제 같은
  console 의 Context modal 일 수 있다.
- **D6. 운영자가 아닌 사람에게 Context modal 은 universe 소유 custom context 를 읽기 전용으로 보인다.** 이 session 이
  받는 것(node 배선·prompt 포함)은 운영자에게만 보이고, 그 밖의 사람에게는 자기 질의에 실리는 universe 소유 memory·skill
  목록을 그 자리에 둔다(`/my/custom-context/universe`). `/context` 의 Universe 갈래가 Customer 에게 하던 일이다.

## 3. 근거 / Why

**D1 — UX-I7 의 두 자리 어디에도 들지 않는다.** 1행(도구의 손잡이)으로 남겨 둔 근거는 "같은 일을 정확한 입력으로 LLM
없이" 였다. 그 일의 정확한 입력 자리는 이제 화면이다 — ox6byw D1 의 Pipeline 화면이 배선·본문·custom context 를 한
node 둘레에 펼친다. 2행은 화면이 아예 없는 channel 의 것이고 QuviBot console 은 화면을 그린다. 손잡이를 두면 같은
channel 안에서 화면과 손잡이가 각자 검증하는 쓰기 자리 둘이 된다(UX-I1). 0062 가 socket TUI 를 걷은 뒤 그 자리를
지키던 이유가 남아 있지 않았다.

**D2 — channel 마다 하나다(UX-I1).** ox6byw §3 의 셈대로 QuviBot 과 chat 은 각자 화면을 가진 다른 channel 이다. 한
사람이 두 channel 을 다 쓰면 쓰기 자리가 둘로 보이지만, UX-I1 이 세는 것은 channel 안의 창구다 — UX-A3 이 말하는
"세면 둘, 한 사람에게는 늘 하나" 와 같은 배치다. 두 자리가 같은 core 경로를 불러 상한·필수값·소유 판정이 갈리지
않는다(UX-I2, ACC-C1). ACC-C6 의 옛 문장 "console 은 같은 browser channel" 은 ox6byw §3 과 어긋났고, 그 문장을 따르면
QuviBot 만 있는 배포의 운영자는 `/context` 가 사라지는 순간 자기 개인 context 를 고칠 자리를 잃는다.

**D3 — 필요는 남고 자리만 옮긴다.** 운영자가 한 사람의 주장을 확인하려면 그 사람의 질의에 무엇이 실렸는지 읽어야
한다(ACC-I17). 그 일은 운영자의 일이고, 운영자 소유 custom context 를 다루는 Pipeline 화면의 Custom context 탭에 소유자
축 하나를 더하면 된다(UX-I12 — 함께 쓰는 것끼리). 자기 자신 지목을 거절하는 이유: 열어 두면 운영자 한 사람에게 같은
channel(browser 의 운영 화면) 안에 자기 개인 context 를 쓰는 자리가 Pipeline 화면과 chat 의 My context 둘이 된다.

**D4 — 소비자가 자리를 정한다(UX-A7).** 태그를 console 에 둔 근거는 "유일한 소비자가 console 목록 filter" 였다. filter
가 Pipeline 화면의 목록으로 옮기면 같은 원리로 태그 편집도 거기로 간다. 한 목록을 상태로 가르는 것이므로 탭이 아니라
filter 다(UX-I14 1행).

**D5** 는 D2 의 결과다 — commit·restore 는 소유자가 고치는 자리에 선다(ACC-C5).

**D6 — 0119 D4-b 의 근거가 그대로 남는다.** chat part 가 없는 배포에서 QuviBot console 은 Customer 에게도 열리고(ConsoleGate),
그 사람은 자기 질의에 실리는 텍스트 전체를 볼 수 있어야 한다 — 바꿀 수 없는 배포의 동작이라 읽기만이다(ACC-I17). prompt·tool
은 `/context` 에서도 운영자 갈래였으므로 보이는 범위는 넓히지 않는다.

## 4. 함의 / Consequences

- **`ui_ux.md`** — UX-A7 이 "태그는 console" 에서 "태그는 Pipeline 화면의 목록" 으로. UX-A3 의 예가 "channel 마다 화면
  하나(chat 의 My context · QuviBot 의 Context)" 를 함께 든다. UX-I7 에 "QuviBot console 은 화면을 그리는 channel" 을 적는다.
- **`agent_custom_context.md`** — ACC-C6 의 "console 은 같은 browser channel 이라 고치지 못한다" 를 뒤집는다. ACC-I17·
  ACC-C7·ACC-A5 의 "console 화면에서 소유자를 지목" 이 Pipeline 화면을 가리킨다. ACC-C5 의 소유자 화면이 둘이 된다.
- **`tui.md`** — TUI-C12·TUI-C13 의 "같은 slash command 의 한 종류" 를 걷고 Pipeline 화면·Context modal 로. TUI-I6-S 의
  Customer 줄, TUI-C11 의 여러 줄 입력 예.
- **`context.md`** — CTX-I9 의 QuviBot 쪽 편집 표면이 admin agent 하나가 되고, 태그는 Pipeline 화면에서 고친다.
- **`quvibot.md`** — BOT-A24 의 Context 가 읽기 전용이 아니게 된다(자기 개인 custom context 만).
- **`web_quvi.md`** — WQ-I4 1행의 "prompt·tool·response format 은 console 의 것" 을 고친다.
- **`auth_and_roles.md`** — AR-C11 의 근거 문장(Customer 가 console 에 온 이유).
- **`pipeline.md`** — PL-I7d 가 Custom context 탭의 소유자 고르기와 태그 편집 자리를 든다.
- **code** — `ContextCommand`·`AgentCustomContextCommand` 가 사라지고, 그 Code link 를 단 card 는 새 자리(`ContextEditController`,
  `MyCustomContextController`, `quvibot-context.js`, Pipeline 화면 script)로 다시 넣는다(`spec_links.py code`).

## 5. 의도된 비대칭 / 예외

- **한 사람에게 자기 개인 context 를 고치는 화면이 둘 보일 수 있다** — QuviBot 의 Context 와 chat 의 My context. channel
  이 둘이라 UX-I1 위반이 아니다(D2). 둘은 같은 core 를 부르므로 한쪽에서 고친 것이 다른 쪽에 그대로 보인다.
- **운영자는 Pipeline 화면에서 남의 개인 context 는 열지만 자기 것은 못 연다.** 권한이 아니라 창구 수의 규칙이다(D3).
- **QuviBot 의 Context modal 은 읽기(session 이 받는 것)와 쓰기(자기 개인 context)를 한 자리에 둔다.** 읽는 범위는
  session 이 받는 전부이고, 쓰는 범위는 그중 자기 소유뿐이다 — universe 소유와 배선은 여전히 Pipeline 화면의 것이다.

## Appendix

### Changelog
- **2026-10-26** — 신규 작성.
