# 0154. 커스텀 컨텍스트는 agent 를 가리고 노드는 가리지 않는다 — `pipelineTypes` 축 — Decision Record

> Date: 2026-09-20
> 영향 도메인: agent_custom_context, sl_version, tui, context

## 1. 맥락 / Context

[0153](0153-custom-context-belongs-to-no-single-agent.md) 이 커스텀 컨텍스트의 배선을 다섯 agent 공통
축으로 올리고 "새 노드가 이것을 쓰려면 format field 한 줄이면 끝" 이라고 적었다. **그 문장은 거짓이었다.**
"누가 받을 수 있는가" 를 넓히면서 "무엇이 누구에게 가는가" 를 정하지 않았기 때문이다.

등록된 항목에는 어디에 실을지를 말하는 값이 없다. 축은 소유·kind·버전 셋이고, 해석기는 소유와 버전으로만
고른다. 그래서 `custom_context` 를 선언한 **모든** 노드가 같은 항목들을 받는다.

이것은 I7(커스텀 컨텍스트는 노드를 가리지 않는다)이 의도한 동작이다. 다만 I7 이 쓰일 때 소비자는 한
파이프라인(nl2sql)의 두 노드뿐이었고, 그 근거 — "모델이 자기 단계에서 실현할 수 없는 지시는 걸러낸다" —
도 그 전제 위에 서 있다. `SQL_AGENT` 와 `RESPONDENT` 는 **같은 질문**에 답하는 두 단계라 지시의 절반이
서로에게 무관할 뿐 해롭지 않다.

agent 경계를 넘으면 그 전제가 깨진다. 사용자가 질의 답변을 두고 쓴 "숫자는 정수로" 가 운영자 콘솔의
bot 에, 노트 큐레이터에, 리포트 저작 agent 에 실린다. 그것들은 같은 질문의 다른 단계가 아니라 **다른
일**이다.

## 2. 결정 / Decision

**커스텀 컨텍스트는 항목마다 `pipelineTypes` 를 갖는다 — 어느 agent 의 실행에 실리는가. 노드 축은
여전히 두지 않는다.**

1. **축의 값은 `PipelineType`** (`NL2SQL` · `BOT` · `ANALYTICS` · `ALCHEMIST`) 의 집합이다. prompt·tool·
   response format 이 이미 같은 분류로 같은 질문에 답하고 있고, 이름도 그대로 `pipelineTypes` 를 쓴다.
2. **미지정은 `NL2SQL` 이다 — universal 이 아니다.** 이 결정 이전에 등록된 항목은 전부 값이 없고,
   전부 질의 답변을 두고 쓰였다.
3. **빈 집합은 허용하지 않는다.** 어디에도 안 실리는 항목은 "꺼짐" 과 구분되지 않는 두 번째 끄기가 된다.
4. **해석기는 부르는 agent 의 `PipelineType` 을 받아 거른다.** memory 와 skill 후보 양쪽에 같은 거름이
   걸린다.
5. **값은 text_store 에 산다** — 항목의 `body` 옆 칸(`pipelineTypes`). 테이블을 바꾸지 않는다.
6. **universe 소유 항목에서 이 값은 버전의 값이다.** 본문·활성 상태와 같이 브랜치에서 고치고 diff 에
   나타나고 merge 로 건너간다. user 소유는 그 자리에서 고친다.
7. **편집은 사람이 콘솔에서 한다.** agent 에게 열린 것은 여전히 본문 수정 하나다.

버린 길: 노드 축(I7 이 거절한 그대로) · 미지정 = universal · prompt/tool 처럼 Universe 키의 JSON 하나에
모으기 · 새 컬럼.

## 3. 근거 / Why

**노드 축과 agent 축은 같은 질문이 아니다.** I7 이 노드 축을 거절한 근거는 "고르는 사람이 틀린다" 였다 —
"합계 행" 은 표현 요구지만 SQL 단계에서만 실현되므로, 사용자에게 노드를 고르게 하면 답변 노드를 고르고
에러 없이 안 먹는다. 그 함정은 **한 질문의 단계들 사이**에만 있다. "이 지시는 데이터 질문용인가 리포트
저작용인가" 는 등록하는 사람이 아는 사실이고, 틀릴 반직관이 없다. 그래서 하나는 거절하고 하나는 연다.

**미지정을 universal 로 읽으면 이 결정이 막으려는 것이 기본 동작이 된다.** 다른 agent 가 format field 를
선언하는 순간 기존 항목 전부가 거기로 들어간다. prompt·tool 의 "빈 값 = universal" 과 반대인데, 그쪽은
제품이 심는 것이라 빈 값이 저작 의도이고 이쪽은 값이 생기기 전에 쓰인 것이라 빈 값이 **부재**다.

**Universe 키의 JSON 하나에 모으지 않는 이유는 키다.** prompt·tool 은 Universe 안에서 이름이 유일하지만
커스텀 컨텍스트의 이름은 **소유자 안에서만** 유일하다. 그리고 그 값들은 버전 밖에 사는데(ADR 0141),
universe 소유 항목은 나머지 전부가 버전의 값이다 — 이 값만 버전 밖에 두면 브랜치에서 agent 를 넓혀 보는
실험이 곧바로 운영을 바꾼다.

**컬럼을 더하지 않는 이유는 되돌리기 쉬운 형태로 들이기 위해서다.** 이 축이 넷으로 충분한지, 집합이어야
하는지는 다른 agent 가 실제로 열린 뒤에야 안다. 본문이 이미 text_store 에 살고 있어 읽기 경로가 하나
더 늘지도 않는다 — 후보의 본문을 읽는 그 조회에 칸 하나가 붙는다.

## 4. 함의 / Consequences

- **`agent_custom_context.md`** — I7 을 "노드는 가리지 않고 agent 는 가린다" 로 고친다. 대조표에
  `pipelineTypes` 행을 더한다. I5c(노드가 받는 방법은 format field 한 줄)는 이제 참이다 — 그 한 줄을
  더해도 그 agent 를 지목한 항목만 실린다.
- **`sl_version.md`** — 커스텀 컨텍스트의 diff 필드가 넷이 된다(`body`·`status`·`when`·`pipelineTypes`).
  ADDED 는 이 값도 함께 나른다. 버전 복사·export·import 가 이 칸을 같이 옮긴다.
- **`tui.md`** — 등록 흐름에 pipelineTypes 선택이 선다. 상세 화면에 값이 보이고 고칠 수 있다.
- **`context.md`** — 커스텀 컨텍스트의 pipelineTypes 는 prompt·tool 의 그것과 달리 **버전 축 안**이다.

## 5. 의도된 비대칭 / 예외

**같은 이름 `pipelineTypes` 가 두 곳에서 다르게 읽힌다.** prompt·tool·format 에서는 빈 값이 universal
이고 버전 밖에 산다. 커스텀 컨텍스트에서는 빈 값이 `NL2SQL` 이고 (universe 소유면) 버전 안에 산다.
이름을 가르지 않은 이유는 묻는 질문이 같기 때문이다 — "이것은 어느 agent 의 것인가". 갈리는 것은
그 값이 누구의 저작물이냐이고, 그 차이가 기본값과 거처를 정했다.

## Appendix

### Changelog
- **2026-09-20** — 신규 작성. 0153 이 남긴 구멍을 메운다.
- **2026-09-20** — §2.6("universe 소유 항목에서 이 값은 버전의 값이다")과 그 근거 문단은 ADR
  [`0156`](0156-custom-context-pipeline-types-live-outside-the-version-axis.md) 이 뒤집었다 — 이 값은 버전 밖이다.
- **2026-10-11** — §2 의 "노드 축은 여전히 두지 않는다" 와 버린 길의 노드 축, 그리고 §3 첫 문단은 ADR
  [`qgajfd`](qgajfd-custom-context-picks-the-nodes-it-loads-into.md) 이 뒤집었다 — 항목은 agent 안에서 실릴 node 를 고른다.
