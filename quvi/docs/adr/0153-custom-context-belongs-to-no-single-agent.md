# 0153. 커스텀 컨텍스트는 어느 agent 의 것도 아니다 — 토큰을 `{custom_context}` 로 모으고 배선을 공통 축으로 올린다 — Decision Record

> Date: 2026-09-20
> 영향 도메인: agent_custom_context, quvibot, custom_report, note, nl2sql_runtime, pipeline, context, ui_glossary

## 1. 맥락 / Context

[0152](0152-skill-is-one-mechanism-loaded-by-the-skill-tool.md) 이 skill 의 로딩 창구를 `Skill` 도구
하나로 모았다. 그 결정은 맞았지만 **한 agent 에만 배선했다.** 그 뒤에 드러난 것이 셋이다.

**1) 이름이 도메인과 어긋나 있다.** 도메인은 `Custom context` 이고 엔티티는 `AgentCustomContext`,
테이블은 `quvi_agent_custom_context` 인데 프롬프트 토큰만 `{agent_context}` 다. ADR 0112 가
`규칙` 을 memory/skill 로 개명할 때 토큰을 안 건드려 생긴 드리프트다. `ui_glossary.md` 는 동의어를
만들지 말라고 하는데, 하필 **모델에게 노출되는 이름**이 동의어로 남아 있다.

**2) 배선이 nl2sql 에 박혀 있다.** 해석기의 시그니처가 `resolveInto(Nl2sqlAgentState)` 이고 호출자는
`ExecuteAgent` 하나다. 이것은 결정이 아니라 **배선**이다 — 어느 spec 도 "커스텀 컨텍스트는 질의
agent 의 것" 이라고 말한 적이 없다.

**3) 그래서 당길 능력이 있는 노드의 5분의 1만 쓰고 있다.** `PipelineNodeType.isToolCalling()` 은
`SQL_AGENT` · `QUVI_BOT` · `CUSTOM_REPORT_GENERATE` · `CUSTOM_REPORT_REFINE` · `ALCHEMIST` 다섯을
든다. 그중 커스텀 컨텍스트가 닿는 곳은 `SQL_AGENT` 하나다. 0152 는 이 사실을 "tool-calling 루프가
거기뿐" 이라는 **기제**로 설명했는데, 기제가 아니라 배선이 이유였다.

세 번째가 제일 비싸다. memory 를 받을 노드도, skill 을 당길 노드도 앞으로 는다. 그때마다
해석기 시그니처를 고치고 치환을 노드 빌더에 복제해야 한다면, 그 비용이 "이 노드에도 넣자" 를
매번 막는다.

## 2. 결정 / Decision

**커스텀 컨텍스트는 특정 agent 의 것이 아니다. 새 노드가 이것을 쓰려면 `custom_context` 를 그
프롬프트의 format field 에 더하는 것으로 끝나야 한다.**

1. **토큰을 `{custom_context}` 로 개명한다.** `{agent_context}` 는 **alias 로 계속 받는다** —
   배포된 프롬프트 본문이 그 이름이고, seed 는 insert-if-absent 라 갱신되지 않는다. 치환 직전에
   옛 토큰을 새 토큰으로 접는다(`{rls}`→`{access_rules}` 가 쓰는 것과 같은 수법).
2. **값의 거처를 `ToolCallingAgentContext` 로 올린다.** 다섯 agent 가 공유하는 자리다. 도메인
   state 는 `AgentDomainState` 의 default 메서드로 그것을 본다 — 이 저장소가 cross-cutting 상태에
   이미 쓰는 방식이다(ADR 0016).
3. **해석기는 `AgentDomainState` 를 받는다.** `resolveInto(AgentDomainState, Long versionId)` —
   버전 좌표는 호출자가 준다. 그것이 없는 agent 는 `null` 로 부르고 현재 main 을 본다.
4. **치환과 카탈로그를 `AbstractPromptBuilder` 가 한다.** 노드 빌더가 각자 치환하지 않는다.
   그 타입이 `custom_context` 를 format field 로 선언했으면 값이 실리고, 안 했으면 안 실린다.
   skill 카탈로그도 같은 자리에서 붙는다 — **그 노드가 tool-calling 일 때만.**
5. **핸들러·카탈로그·로드 집합은 하나다.** 제품 skill(도구 묶음)과 custom skill(본문)을 같은
   `SkillHandler` 가 받고, 같은 `# Available skills` 목록에 서고, 같은 로드 집합에 쌓인다. 0152 가
   "한 기제" 라고 하고도 핸들러를 agent 마다 따로 둔 것을 걷는다. 이름이 양쪽에 다 있으면 제품
   skill 이 이긴다 — 등록한 사람이 이름 하나로 제품의 도구 묶음을 가릴 수 있으면 안 된다.
6. **카탈로그는 `Skill` 도구가 그 노드에 실제로 link 돼 있을 때만 붙는다.** tool-calling 인 것만으로는
   부족하다 — 도구 link 는 배포마다 운영자가 정하고, 안 붙은 노드에 목록을 보이면 모델이 없는 도구를
   부른다.
7. **해석은 선언이 있을 때만 돈다.** 각 agent 의 진입이 `declaresCustomContext(그 agent 의 타입)` 을
   보고 해석기를 부른다. 선언이 없으면 DB 조회도 없다.
8. **format field 목록은 이번에 늘리지 않는다.** 지금처럼 `SQL_AGENT` 와 `RESPONDENT` 둘이다.
   배선만 깔고 **어느 노드가 실제로 쓸지는 나중에 그 field 를 더하는 것으로 정한다.**

버린 길: 토큰을 그대로 두고 배선만 올리기(이름 드리프트가 남는다) · 옛 토큰을 끊고 마이그레이션
시키기(배포된 프롬프트가 조용히 빈다) · 다섯 agent 의 format field 를 지금 다 열기(쓸지 안 쓸지
모르는 자리에 값을 싣는 것은 I12 위반) · 커스텀 컨텍스트를 agent 마다 따로 두기.

## 3. 근거 / Why

**확장 비용이 결정을 대신 내리고 있었다.** "이 노드에도 memory 를 넣을까" 는 제품 질문인데, 지금
구조에서는 그 답이 "해석기 시그니처를 고치고 빌더에 치환을 복제할 값어치가 있나" 로 번역된다.
번역된 질문은 거의 항상 "아니오" 다. 배선을 공통 축으로 올리면 질문이 제 모습으로 돌아온다.

**이름은 모델도 읽는다.** ADR 0112 가 memory/skill 을 고른 근거가 "LLM 도 사전학습에서 그 말을
안다" 였다. 같은 기준이 토큰에도 걸린다 — `agent_context` 는 "이 agent 의 컨텍스트" 로 읽혀 무엇이
들어 있는지 말하지 않고, 운영자가 프롬프트를 편집할 때 화면의 `Custom context` 와 연결하지 못한다.

**format field 가 이미 그 축이다.** `PromptType.getFormatFields()` 는 "이 프롬프트가 무엇을 받는가"
의 선언이고, `AbstractPromptBuilder` 가 빌더의 치환 목록과 대조해 어긋나면 경고한다. 즉 **노드가
무엇을 받을지 정하는 자리가 이미 있다.** 커스텀 컨텍스트만 그 자리를 안 쓰고 빌더마다 직접
치환하고 있었다.

**일회성 호출까지 열지 않는 것이 이 결정의 대가이자 안전판이다.** format field 를 안 더한 노드는
아무것도 안 받는다. 설치 추천·컴팩션처럼 한 번 부르고 끝나는 자리는 그대로 두면 되고, 필요해지면
그때 한 줄을 더한다.

## 4. 함의 / Consequences

- **`agent_custom_context.md`** — 주입 자리의 이름이 `{custom_context}` 다. **소비 축**(토큰을
  format field 로 선언한 노드 — 제한 없이 늘 수 있다)과 **판정 축**(skill 을 당길 수 있는
  tool-calling 노드)을 이름 붙여 가른다. 판정 축은 소비 축의 부분집합이다 — 당길 주체가 없는
  곳에서 skill 은 성립하지 않고, 그때 남는 선택지는 memory 뿐이다. 0152 의 I5 가 `SQL_AGENT` 를
  이름으로 못 박은 것을 이 축으로 바꾼다.
- **`context.md`** — 프롬프트 편집 화면이 보여주는 토큰 이름이 바뀐다. 배포된 행의 옛 토큰은
  alias 로 계속 동작한다.
- **`quvibot.md` · `custom_report.md` · `note.md`** — 이 agent 들은 판정 축 위에 있으나 아직 format
  field 를 선언하지 않았다. **배선은 닿아 있고 선언만 없는 상태**다: 진입의 해석 호출, 프롬프트의
  치환·카탈로그, `SkillHandler` 등록이 셋 다 들어가 있다. 그것이 결함이 아니라 미정의 결정이다.
  열 때 함께 볼 것이 하나 있다 — seed 의 `Skill` 행은 `pipelineTypes: [BOT, NL2SQL]` 라 다른
  파이프라인의 노드 편집기에는 선택지로 서지 않는다. 그 자리는 노드를 여는 결정과 함께 넓힌다:
  도구 정의는 존재만으로 매 대화에 과금되므로, 당길 skill 이 없는 노드에 미리 붙이지 않는다.
- **`pipeline.md`** — `isToolCalling()` 이 "skill 을 당길 수 있는 노드" 라는 두 번째 뜻을 갖는다.
- **`ui_glossary.md`** — `Custom context` 의 토큰 표기가 이름과 같아진다.

## 5. 의도된 비대칭 / 예외

**옛 토큰 `{agent_context}` 는 은퇴하지 않는다.** 이 저장소는 보통 옛 이름을 alias 로 남기지 않고
사람이 지우게 두는데(은퇴 도구 행이 그렇다), 여기서는 남긴다 — 도구 행은 운영자가 목록에서 보고
지울 수 있지만, 프롬프트 **본문 안의 토큰**은 배포마다 다르게 편집된 산문 속에 있어 기계가 찾아
고칠 수도, 사람이 전수로 볼 수도 없다. 끊으면 그 배포의 커스텀 컨텍스트가 조용히 빈다.

**업그레이드한 배포에서 custom skill 은 `Skill` 을 노드에 link 하기 전까지 로드되지 않는다.** 0152
이전에는 라우팅 LLM 이 도구 없이 골랐으므로, 그 배포의 skill 은 업그레이드 직후 조용히 멈춘다.
memory 는 영향받지 않는다. 이 상태를 막지 않고 **드러낸다** — 등록 화면의 적용 상태가 "Skill 도구가
노드에 link 돼 있지 않다" 를 따로 찍는다(`agent_custom_context.md` I4). 자동으로 link 하지 않는 이유는
노드의 도구 목록이 운영자의 것이기 때문이다.

**report agent 는 버전 좌표 없이 해석한다.** 그 state 에 버전 축이 없어 `null`(= 현재 main)로 부른다.

**`RESPONDENT` 는 소비 축에 있고 판정 축에 없다.** 로드는 tool-calling 노드가 하고, 로드된 본문은
소비 축 전부가 받는다. 그래서 답변 단계에서만 실현되는 지시를 skill 로 쓰면 SQL 단계의 모델이
그것을 당겨야 하는 어긋남이 남는다 — 그 지시는 memory 로 쓰는 것이 이 구조의 답이고,
`agent_custom_context.md` 가 그것을 말한다.

## Appendix

### Changelog
- **2026-09-20** — ⚠️ §2 의 "format field 에 더하는 것으로 끝나야 한다" 는 이 ADR 만으로는 성립하지
  않았다 — 항목이 어느 agent 의 것인지를 말하는 축이 없어, 그 한 줄이 질의용 지시를 전부 그 agent 로
  들였다. [0154](0154-custom-context-is-scoped-by-pipeline-type-not-by-node.md) 가 그 축을 세운다.
- **2026-09-20** — 신규 작성. 0152 가 한 agent 에만 배선한 것을 공통 축으로 올린다. 같은 날 핸들러·
  카탈로그·로드 집합을 하나로 합치고 네 agent 의 배선을 마저 넣었다.
