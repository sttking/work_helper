# ox6byw. Context 는 화면에서 고치고, 운영 메뉴는 Context 와 Resources 로 다시 묶는다 — Decision Record

⚠️ **Partially superseded by ADR [9wrv2k](9wrv2k-wiring-is-a-version-value.md)** (2026-10-13) — D3 의 "배선은 version 밖에 둔다" 와 그 전제를 쓴 버린 접근·근거·함의·비대칭은 더 이상 맞지 않다. 배선은 version 의 값이라 branch 에서 고치고 PR 로 main 에 오른다. D3 근거가 든 Code Mapping 도 정의·수기 값은 version 축에 올랐다(ADR [8cdfr1](8cdfr1-code-mapping-authored-part-rejoins-the-version-axis.md)). Context 를 화면에서 고치고 메뉴를 다시 묶는 결정은 유효하다.

⚠️ **Partially superseded by ADR [bolsc0](bolsc0-quvibot-context-slash-is-removed-and-the-context-button-edits-your-own.md)** (2026-10-26) — §3·§4 가 QuviBot channel 의 창구로 든 `/context` 는 걷혔다. QuviBot channel 에서 context 를 고치는 것은 admin agent 이고, 부른 사람 자신의 개인 custom context 는 console 의 Context 버튼이 고친다. D1 은 유효하다.

> Date: 2026-10-10
> 영향 도메인: ui_ux · context · pipeline · tui · agent_custom_context · web_quvi · ui_glossary

> 이 ADR 은 ADR [0135](0135-operational-settings-move-to-screens.md) 의 D10(본문은 읽기만)과 D2 의
> "활성 pipeline 선택은 설정 페이지의 탭" 을 고쳐 쓴다.

## 1. 맥락 / Context

agent 가 질문마다 받는 것은 prompt · tool(description·parameters) · response format · custom memory · skill ·
Semantic Layer · Analytic Layer 다. 이 전부가 Context 이고, 운영자가 답을 고칠 때 손대는 것도 이 전부다.

그런데 이것을 고치는 자리가 셋으로 흩어져 있었다.

- prompt·tool·response format·custom context 의 본문은 QuviBot 의 `/context` 와 admin agent 에서만 고쳤다
  (`context.md` I9). 웹 화면은 배선 편집 창 옆에서 본문을 **읽기만** 했다(0135 D10, `pipeline.md` I7d).
- node 배선은 Settings 의 Pipeline tab 에 있었다.
- Semantic Layer · Version · Code Mapping · Column Label 은 sidebar 의 Semantics 묶음에 있었다.

Version 은 Semantics 묶음 안에서 "Semantic Layer 의 version" 으로 놓여 있었지만, prompt·custom context 도 같은
branch 규율을 탄다(`tui.md`, `agent_custom_context.md` I14). 한 branch 로 같이 고치고 같이 시험하는 것들이
메뉴 세 곳에 갈려 있었던 것이다.

sidebar 의 나머지도 같은 기준으로 보면 어긋나 있었다. Unstructured 는 DB Source 위에 Document Query 를 걸어
Origin 을 정의하는 자리인데 Resources 밖에 단독으로 있었고, glossary 는 그것을 묶음 이름으로 적고 있었다.
YAJA 는 단독 항목이지만 다른 단독 항목(Trace·VOC·Audit Log)과 달리 묶지 않은 이유가 없었다.

## 2. 결정 / Decision

- **D1. Context 의 본문을 운영 화면에서 고친다.** node 를 축으로 펼친 Pipeline 페이지에서, node 에 걸린 prompt ·
  그 node 가 받는 tool 의 description·parameters · response format · custom memory·skill 을 그 자리에서 고친다.
  제품 소유 행(`seed`)은 이 화면에서도 고치지 못한다(`context.md` I1).
- **D2. Settings 의 Pipeline tab 은 이 페이지로 옮긴다.** 배선과 본문이 한 페이지에 선다.
- **D3. 배선은 version 밖에 둔다 — 옮긴 뒤에도 그대로다.** node 에 무엇을 거는가는 Universe 의 값이라 branch 와
  무관하게 고친 즉시 걸린다. 페이지가 version 줄 아래에 서므로, 화면은 version 밖의 칸마다 그 사실을 적는다.
- **D4. sidebar 의 Semantics 묶음을 Context 묶음으로 바꾼다.** 안에 Semantic Layer · Pipeline · Version ·
  Code Mapping · Column Label 이 선다.
- **D5. Unstructured 와 YAJA 는 Resources 묶음으로 간다.**

**버린 접근: 배선을 branch 에 태우는 것.** 같이 바뀌는 prompt 와 배선을 같이 시험할 수 있지만, 배선을 version
밖에 둔 것은 의도된 설계다(D3).

## 3. 근거 / Why

**D1 이 창구를 늘리지 않는 이유.** `ui_ux.md` I1 은 쓰기 창구를 channel 마다 하나로 센다. 화면은 browser
channel 의 창구이고, QuviBot 의 `/context` 와 admin agent 는 QuviBot channel 의 창구다. Column Label 이 화면과
QuviBot 양쪽에서 고쳐지는 것과 같은 배치다(ADR [33yypy](33yypy-column-labels-are-edited-by-operator-instruction-through-quvibot.md)).

**`context.md` I9 의 근거는 이 화면 쪽을 가리킨다.** I9 는 편집 표면을 대화형 자리로 묶은 이유로 "무엇이
실리고 있는지와 그것이 어느 node 에 붙어 있는지를 함께 봐야 하고, 고친 뒤에는 돌려서 확인해야 한다" 를
들었다. 0135 D10 이 배선 화면에 본문 읽기를 붙인 것도 그 왕복이 화면과 console 로 쪼개졌기 때문이었다. node 를
축으로 배선·본문·custom context 를 한 페이지에 펼치면 그 왕복이 한 자리에서 끝난다. 읽기만 붙인 상태는 보는
자리와 고치는 자리를 여전히 갈라 둔다.

**D4 의 판정.** `ui_ux.md` I12 는 한 일을 끝내는 데 함께 쓰는 것끼리 묶는다. 답을 고치는 일은 prompt 를
고칠지 Semantic Layer 를 고칠지 고르는 데서 시작하고, 둘 다 같은 branch 위에서 고쳐 같은 Version 으로
merge 한다. 반론은 I13 이다 — prompt 는 제품을 아는 사람이, Semantic Layer 는 업무를 아는 사람이 고친다. I12 는
결합이 먼저이고 대상은 그다음이라고 순서를 정해 두었다.

**D3 이 묶음과 어긋나지 않는 이유.** Context 묶음에는 이미 version 밖의 편집이 있다 — Code Mapping 이 그렇고,
prompt·response format·custom context 의 pipelineTypes 가 그렇다. 묶음은 함께 쓰는 것으로 정하고, version
안팎은 칸마다 화면이 말한다.

**D5 의 판정.** Unstructured 는 DB Source 에 기대어 Origin 을 정의한다. Note 는 agent 가 읽지만 prompt 에 실리는
것이 아니라 SQL 로 읽는 데이터라 Context 가 아니다. YAJA 는 DB 에 무거운 SQL 이 닿기 전에 막는 장치라 DB 를
붙이는 묶음과 함께 쓴다.

## 4. 함의 / Consequences

- **`context.md`** — I9 의 편집 표면이 운영 화면 · QuviBot · admin agent 가 된다(channel 마다 하나).
- **`pipeline.md`** — I7d 의 "고칠 수는 없다" 를 걷는다. 배선이 version 밖이라는 것은 그대로다.
- **`tui.md`** — custom context 를 prompt 와 같은 창구에 둔다는 문단의 근거(창구 동일성)는 그대로이고, 그 창구에
  화면이 더해진다. "web tab 은 두지 않는다" 를 걷는다.
- **`agent_custom_context.md`** — 그대로다. 운영자 소유 context 를 "prompt 를 다루는 그 자리 안에" 둔다는 문장이 이제
  Pipeline 화면을 가리킨다. 소유자가 자기 것을 고치는 자리는 사용자 화면 안 그대로다(0135 D6).
- **`ui_ux.md`·`quvibot.md`·`test_infrastructure.md`** — 배선을 고치는 자리를 가리키는 말이 "설정 화면의 Pipeline
  탭" 에서 "Pipeline 화면" 으로 바뀐다.
- **`ui_glossary.md`** — Semantics 행을 Context 행으로 바꾸고, Resources 행에 Unstructured · YAJA 를 더한다.
  Unstructured 는 묶음 이름이 아니라 화면 이름이다. Pipeline 행의 "(Settings 탭 이름)" 은 Context 묶음의 페이지
  이름이 된다.
- **`web_quvi.md`** — 화면은 core 의 REST 를 부르기만 한다(I4·I5 그대로). 편집 검증은 지금 `/context` 가 부르는 core
  서비스 하나에 있다.

## 5. 의도된 비대칭 / 예외

- **한 페이지 안에 version 안팎의 칸이 섞인다.** 본문은 branch 에서 고치고 배선은 바로 걸린다. 화면만 보면
  저장 규칙이 칸마다 다른 것이 의도다(D3).

## Appendix

### Changelog
- **2026-10-10** — 신규 작성.
