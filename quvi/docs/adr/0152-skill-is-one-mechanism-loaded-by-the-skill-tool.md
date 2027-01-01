# 0152. skill 은 한 기제다 — 로딩 창구를 `Skill` 도구로 통일하고 custom skill 의 라우팅 LLM 을 폐기한다 — Decision Record

> Date: 2026-09-20
> 영향 도메인: agent_custom_context, quvibot, nl2sql_runtime, pipeline, context, ui_glossary

## 1. 맥락 / Context

이 저장소에는 `skill` 이라 불리는 것이 둘 있고, 같은 일을 서로 다른 기계로 한다.

**QuviBot skill** (`QuviBotSkill`) — `{id, description}` 에 도구 묶음이 딸린다. 카탈로그가
system prompt 말미에 상주하고(`catalogBlock`), 모델이 `LoadSkill` 을 불러 로드하면 그 skill 의
도구가 다음 턴부터 tool 배열에 실린다. 로드 상태는 세션에 누적되고 멱등이다.

**custom skill** (`AgentCustomContextKind.SKILL`) — `{title, description, body}` 다.
`description` 이 "언제 적용할까요" 이고 그것만으로 발동이 정해진다. 카탈로그가 없다. 대신
질의 진입에서 **별도 라우팅 LLM 이 한 번 돌아**(`AgentCustomContextRouter`) 실을 것을 고르고,
고른 것의 본문이 `{agent_context}` 자리에 미리 심긴다. 모델은 자기 프롬프트에 무엇이
심겼는지 모른다.

두 물건의 데이터 모양은 사실상 같다 — `{이름, 게이트 설명, 본문?, 도구?}` 에서 어느 필드가
채워졌는지만 다르다. QuviBot skill 은 도구가 있고 본문이 없으며, custom skill 은 본문이 있고
도구가 없다. **그런데 로딩 기제가 둘이다.** 하나는 모델이 도구로 당겨오고, 하나는 시스템이
LLM 을 한 번 더 돌려 밀어 넣는다.

세 가지가 여기서 나온다.

1. **어휘가 한 이름에 두 기계를 담고 있다.** `ui_glossary.md` 에 `Skill` 항목이 없다 — 정본
   표기가 정해진 적이 없다는 뜻이고, 그래서 어느 쪽도 "틀렸다" 고 말할 근거가 없었다.
2. **custom skill 은 질의마다 LLM 왕복을 하나 더 낸다.** 후보가 있으면 무조건이다. 그 호출이
   하는 일은 이름과 설명을 보고 고르는 것뿐인데, 그것은 본 모델이 카탈로그를 보고 하는 일과
   같다.
3. **모델이 자기가 무엇을 읽고 있는지 모른다.** 심긴 본문은 프롬프트의 일부로 보일 뿐이라,
   모델은 그것을 "내가 불러온 절차" 로 다루지 않고 "원래 있던 지시" 로 다룬다. skill 이 안
   먹을 때 그 사실이 대화 어디에도 나타나지 않는다.

## 2. 결정 / Decision

**skill 은 한 기제다. 로딩 창구를 `Skill` 도구 하나로 통일하고, custom skill 의 라우팅 LLM 을
폐기한다.**

1. **skill 의 형태는 `{이름, 게이트 설명, 본문?, 도구?}` 하나다.** QuviBot skill 은 도구가 채워진
   것이고 custom skill 은 본문이 채워진 것이다. 둘을 묶어 부를 새 말을 세우지 않는다 — 둘 다
   `Skill` 이다.
2. **도구 이름을 `Skill` 로 통일한다.** `LoadSkill` → `Skill`. Claude Code 가 같은 일에 쓰는
   이름이고, 동사 없는 명사인 이유도 같다 — 목록은 이미 system prompt 에 있어서 조회 동사가
   설 자리가 없다. 옛 이름 `LoadSkill` 은 wire alias 로 계속 받는다.
3. **호출 효과는 "그 skill 이 이번 세션에 실린다" 하나다.** 본문이 있으면 tool result 로
   돌아오고, 도구가 있으면 다음 턴부터 tool 배열에 실린다. 둘 다 있으면 둘 다 일어난다.
   멱등이고 세션에 누적된다.
4. **custom skill 의 카탈로그는 system prompt 에 상주한다** — 이름과 적용 조건만. 본문은
   호출 전까지 싣지 않는다. `QuviBotSkill.catalogBlock` 이 이미 하는 일을 같은 모양으로 한다.
5. **`AgentCustomContextRouter` 와 prompt 행 `agent_context_routing` 을 폐기한다.** 질의당
   LLM 왕복 하나가 사라진다.
6. **custom memory 는 건드리지 않는다.** 조건 없이 `{agent_context}` 에 심기는 것 그대로다.
   게이트가 없는 것이 memory 의 정의다.
7. **`Skill` 이 서는 nl2sql 노드는 `SQL_AGENT` 하나다.** tool-calling 루프가 거기뿐이다.
   로드된 본문은 `{agent_context}` 를 통해 `RESPONDENT` 에도 그대로 간다 — 지금 라우팅 결과가
   두 노드로 전파되는 것과 같은 모양이고, 주입 자리가 노드를 가리지 않는다는 성질은 유지된다.

버린 길: 두 기제를 이름만 맞추고 의미를 가르기 · custom skill 쪽만 두고 QuviBot 을 개명 ·
`RESPONDENT` 에도 도구 루프를 만들기 · 라우팅 LLM 을 남긴 채 카탈로그를 추가(판정이 둘이 된다) ·
memory 까지 도구로 당겨오게 하기.

## 3. 근거 / Why

**같은 데이터 모양에 기계가 둘이면 둘 중 하나는 우연이다.** custom skill 의 라우팅 LLM 이 태어난
맥락은 "본 모델에게 줄 창구가 없다" 였다 — 그때 nl2sql 에는 skill 을 당겨올 도구 표면이 없었다.
그 사이 QuviBot 이 `LoadSkill` 로 같은 문제를 풀었고, 그 방식이 이 저장소 안에서 이미 돌고 있다.
부등호를 뒤집은 것은 새 논증이 아니라 **선례의 존재**다.

**판정 입력이 이미 같다.** 라우팅 LLM 에 보내는 것은 이름과 적용 조건뿐이고 본문은 보내지
않는다(그것이 계약이다). 카탈로그에 싣는 것도 정확히 그 둘이다. 즉 판정에 쓰이는 정보가 바뀌지
않는다 — 바뀌는 것은 그 정보를 **누가 보느냐**뿐이고, 본 모델은 질문의 전체 맥락을 함께 보므로
정보가 줄지 않고 늘어난다.

**비용의 부등호가 명확하다.** 없어지는 것은 질의당 LLM 왕복 1회(후보가 있을 때 무조건).
생기는 것은 system prompt 말미의 카탈로그 몇 줄인데, system prompt 는 캐시되고 SQL Agent 는
어차피 여러 iteration 을 도는 루프다. `agent 도구는 존재만으로 매 대화에 과금된다` 는 이
저장소의 경계는 **도구를 더하는 결정**에 걸리는 것인데, 여기서는 도구 하나가 LLM 호출 하나를
대체한다.

**모델이 자기가 무엇을 불렀는지 아는 것이 값이다.** 심긴 텍스트는 되짚을 수 없지만 tool call 은
대화에 남는다. skill 이 안 먹었을 때 "안 불렀다" 와 "부르고도 안 따랐다" 가 갈리고, 그 구분이
운영자가 적용 조건을 고칠지 본문을 고칠지를 정한다. 지금은 둘 다 침묵으로 나타난다.

**`Skill` 이라는 이름은 밖에서 정착한 것이다.** ADR 0112 가 `규칙` 을 버리고 memory/skill 을
택한 근거가 "밖에서 정착한 이름을 쓰는 것이 자생 어휘를 다듬는 것보다 낫고, **LLM 도
사전학습에서 그 말을 안다**" 였다. 그 논증은 도구 이름에도 그대로 걸린다 — `LoadSkill` 은 이
저장소 안에서만 쓰는 말이다.

## 4. 함의 / Consequences

- **`agent_custom_context.md`** — 발동 판정의 기제가 바뀐다. I5(발동 판정은 파이프라인 노드와
  직교한다)가 **좁아진다**: 판정이 `SQL_AGENT` 의 도구 호출로 가므로 그 노드가 없는 범위에서는
  skill 이 로드되지 않는다. I5 가 막으려던 것은 *optional* 노드에 판정을 얹는 것이었고
  (`pipeline.md` 기준 optional 은 TABLE_SELECTOR·LABEL·CLASSIFY_INTENT·KILLJOY 넷),
  `SQL_AGENT` 는 그 집합에 없다. I7(커스텀 컨텍스트는 노드를 가리지 않는다)은 유지된다 —
  로드된 본문은 여전히 주입 자리가 있는 노드 전부에 같은 블록으로 실린다. 바뀌는 것은
  선택자뿐이다. I8(skill 은 fail-closed)도 유지된다: 모델이 안 부르면 안 실린다.
- **`quvibot.md`** — `LoadSkill` 의 이름이 `Skill` 이 된다. 게이팅 기제·멱등·세션 누적은 그대로다.
- **`nl2sql_runtime.md`** — `SQL_AGENT` 의 tool 표면에 `Skill` 이 선다. 질의 진입의 라우팅 LLM
  호출이 사라진다.
- **`context.md`** — prompt 행 `agent_context_routing` 이 은퇴한다. 은퇴한 행은 seed 가 지우지
  않으므로(seed 는 insert-if-absent) 기존 배포에는 남는다 — 아무도 읽지 않는 행으로 남는 것이
  의도된 동작이다.
- **`ui_glossary.md`** — `Skill` 항목을 세운다. 두 기제가 그 아래 선다.

## 5. 의도된 비대칭 / 예외

**memory 는 도구로 당겨오지 않는다.** 같은 테이블에 살고 같은 편집 표면을 쓰는데 로딩 경로만
갈린다. 게이트가 없는 것이 memory 의 정의이고, 게이트 없는 것을 도구로 당기게 하면 모델이 매
턴 그것을 불러야 하거나 안 불러서 빠뜨린다 — 둘 다 "조건 없이 실린다" 를 깬다.

**`Skill` 이 `RESPONDENT` 에는 서지 않는다.** 단발 생성이라 도구를 부를 턴이 없다. 그 노드는
`SQL_AGENT` 가 로드한 것을 `{agent_context}` 로 물려받는다. `SQL_AGENT` 가 돌지 않은 질의에서는
`RESPONDENT` 도 skill 없이 답한다.

## Appendix

### Changelog
- **2026-09-20** — 신규 작성.
