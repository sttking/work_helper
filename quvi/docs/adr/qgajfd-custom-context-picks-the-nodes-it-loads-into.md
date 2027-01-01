# qgajfd. custom memory·skill 은 실릴 node 를 고른다 — 고르지 않으면 그 agent 의 node 전부 — Decision Record

⚠️ **Partially superseded by ADR [9wrv2k](9wrv2k-wiring-is-a-version-value.md)** (2026-10-13) — 실릴 node 는 version 밖이 아니라 version 의 배선이다(D5·D7). 항목이 실릴 node 를 고른다는 결정은 유효하다.

⚠️ **Partially superseded by ADR [6ozsfk](6ozsfk-empty-nodes-are-refused-not-every-node.md)** (2026-10-13) — 빈 `nodes` 는 "그 agent 의 node 전부" 가 아니라 거부다(D1 의 기본값·§3 첫 문단·§5 첫 비대칭). 항목이 실릴 node 를 고른다는 결정은 유효하다.

> Date: 2026-10-11
> 영향 도메인: agent_custom_context, tui, sl_version, quvibot
> 관계: ADR [`0154`](0154-custom-context-is-scoped-by-pipeline-type-not-by-node.md) 의 "node 축은 여전히 두지
>   않는다"(§2 첫 문장, 버린 길의 첫 항목)와 그 근거 문단을 **뒤집는다.** 0154 의 나머지 — agent 축
>   `pipelineTypes`, 미지정 = `NL2SQL`, 빈 집합 거부 — 는 그대로다. ADR [`0155`](0155-memory-is-one-per-scope-skills-are-many.md)
>   의 "켜진 memory 는 agent 마다 하나" 를 **node 마다 하나**로 고친다. 저장은 ADR
>   [`0156`](0156-custom-context-pipeline-types-live-outside-the-version-axis.md) 의 자리(version 밖)를 그대로 쓴다.

## 1. 맥락 / Context

한 배포처의 테스트 서버에서 `TABLE_SELECTOR` 를 켜고 `SQL_AGENT` 의 user prompt 를 `seed - user.tableselector` 로
바꾼 뒤, `TABLE_SELECTOR` 가 필요 없는 테이블까지 골랐다. seed prompt 의 "확실하지 않으면 포함하세요" 때문이고, 고른
테이블의 column 설명이 전부 `SQL_AGENT` 에 실리면서 다른 질문용 규칙이 SQL 에 섞였다(issue #1774). 그 배포의 고르는
기준을 custom memory 로 `TABLE_SELECTOR` 에만 덧붙이려 했지만 할 수 없었다. 항목이 고르는 것은 agent 뿐이고, 그
agent 안에서는 주입 자리가 있는 node 전부에 같은 block 이 실린다(I7). node 하나를 막는 길은 그 node prompt 에서
주입 자리를 빼는 것뿐인데, 그것은 그 node 에 아무것도 싣지 않는 것이고 seed prompt 는 운영자가 고칠 수 없다(ADR rrrewd).

0154 와 I7 이 node 축을 거절한 근거는 하나였다 — "합계 행" 처럼 표시 요구인데 SQL 작성 단계에서만 실현되는 지시가
있어서, 사용자에게 node 를 고르게 하면 답변 node 를 고르고 아무 오류 없이 안 먹는다. 그리고 "node 를 좁혀 얻는 것은
prompt 잡음 감소뿐" 이라고 적었다.

그 함정은 실재한다. 그러나 반대쪽 함정도 실재하고, 그쪽은 고칠 길이 없었다. 한 단계를 위한 지시는 다른 단계에서
잡음이 아니라 **규칙으로 읽힌다** — 테이블을 고르는 기준이 SQL 의 조건이 된다. 같은 질문의 단계들이라고 서로에게
무해하다는 전제가 틀렸다.

## 2. 결정 / Decision

1. **항목마다 `nodes` 를 둔다 — `pipelineTypes` 의 agent 안에서 실릴 node 의 집합이다.** 비어 있으면 그 agent 에서
   custom context 를 받는 node 전부다. 지금까지의 동작이 이 기본값과 같다.
2. **후보는 고른 agent 의, `custom_context` 를 format field 로 선언한 node 뿐이다.** 그 밖의 node 는 등록에서 거부한다.
   node 를 이름으로 적지 않고 선언에서 유도한다 — 받는 node 가 늘면 후보가 따라 는다.
3. **skill 은 고른 node 중 당길 수 있는 node 가 하나는 있어야 한다.** 당길 수 있는 node 는 tool 을 부르는 node 다.
   그런 node 가 없으면 그 skill 은 목록에 영영 서지 못하므로 등록에서 거부한다. 고른 node 중 당기지 못하는 node 는
   load 된 본문을 지금처럼 `<loaded_skills>` 로 받는다. 고르지 않은 node 는 그 본문도 받지 않는다.
4. **켜진 memory 는 node 마다 하나다.** 같은 node 에 함께 실리는 켜진 memory 끼리만 경쟁한다. `TABLE_SELECTOR` 용
   하나와 `SQL_AGENT` 용 하나는 함께 켜진다. node 를 고르지 않은 memory 는 그 agent 의 node 전부에서 경쟁한다.
5. **`nodes` 는 `pipelineTypes` 와 같은 자리에 산다.** universe 소유는 Universe 에 하나이고 이름이 key 다. 개인
   소유는 자기 행의 칸이다. 그래서 version 밖이고 fork·diff·merge 는 이 값을 모른다. version export·import 와
   개인 커밋은 `pipelineTypes` 와 함께 나른다.
6. **확정은 agent 단위, 굳히기는 node 단위다.** 해석기는 지금처럼 agent 로 걸러 후보(본문과 고른 node)를 실행
   state 에 싣는다. block 으로 굳히는 것은 각 node 의 prompt builder 가 자기 node 로 한 번 더 걸러서 한다. 그래서 한
   실행 안에서도 node 마다 주입 값이 다르다.
7. **창구.** 운영자는 Pipeline 화면의 custom context 자리(등록 modal 의 node 고르기, 항목의 "Change where it
   loads")와 console `/context`(등록 흐름의 node 고르기, 상세의 "Edit nodes")에서 고른다. QuviBot 은 `AddContext`
   의 `nodes` 로 **만들 때만** 고른다. `EditContext` 는 실릴 자리(`pipelineTypes`·`nodes`)를 고치지 않고, 값이 오면
   Pipeline 화면을 가리키며 거부한다. 개인 소유의 사용자 화면은 이번에 node 를 묻지 않는다 — 그쪽 항목은 기본값으로
   생긴다.

버린 길:
- **`pipelineTypes` 를 node 목록으로 바꾸기.** agent 를 넓히는 일("이 지시를 운영자 bot 에도")과 node 를 좁히는 일이
  한 값에 섞인다. 그리고 기존 항목 전부를 이행해야 한다. agent 아래에 node 를 더 고르는 쪽은 이행이 없다.
- **memory 를 agent 마다 하나로 남기기.** `TABLE_SELECTOR` 용과 `SQL_AGENT` 용을 함께 켤 수 없어 결국 한 memory 에 섞어
  써야 한다. 그 섞임이 이 결정이 없애려는 것이다.
- **`EditContext` 가 실릴 자리를 고치기.** 이 값은 고치는 즉시 main 을 포함한 모든 version 에 걸린다. branch 에서만
  쓰는 도구가 고치면 merge 없이 운영이 바뀐다.

## 3. 근거 / Why

**기본값이 전부라 0154 의 함정은 고르는 사람에게만 열린다.** 고르지 않으면 지금과 같다. 고른 사람에게는 node
화면이 항목마다 "loads here / not loaded here" 와 고른 node 를 보여 준다(I4). "합계 행" 을 respondent 에만 건
사람은 그 화면에서 `SQL_AGENT` 에 안 실린다는 것을 본다. 반대쪽 함정, 곧 한 단계의 지시가 다른 단계의 규칙이 되는
것은 고칠 자리가 아예 없었다. 하나는 화면으로 보이는 선택이고 하나는 막힌 길이라 부등호가 뒤집혔다.

**기본값을 넓게 두는 것은 `pipelineTypes` 와 반대 방향이지만 근거가 같다.** `pipelineTypes` 의 빈 값을 `NL2SQL` 로
읽은 이유는 그 축이 생기기 전 항목이 전부 질의용이었기 때문이다(0154). `nodes` 가 생기기 전 항목은 전부 node 를
가리지 않고 실렸다. 둘 다 "값이 없던 시절의 사실을 지킨다" 는 같은 규칙이다. 업그레이드만으로 답이 달라지지 않는다.

**memory 하나 규칙의 근거는 node 단위에서 그대로 선다.** 0155 의 이유는 "지금 무엇이 실리나" 가 문서 하나로 답해져야
한다는 것이었다. node 마다 하나면 한 node 의 prompt 에 실리는 memory 는 여전히 하나다.

**version 밖인 이유는 0156 과 같다.** "어디에 꽂는가" 는 본문이 아니라 배선이다.

## 4. 함의 / Consequences

- **`agent_custom_context.md`** — I7 을 "custom context 는 agent 를 고르고, 그 안에서 node 를 고를 수 있다" 로 다시
  쓴다. I7b 의 이유 문단에서 node 축 거절을 걷는다. I7c 를 "node 마다 하나" 로 고친다. I3 이유의 "특정 node 만은
  주입 자리 제거로", I11-S 이유의 "애초에 두지 않기로 한 축", §4 등록 계약의 "node 는 지정하지 않는다", §5 의
  "대상 node 처럼 system 사정을 묻는 축도 없다" 를 고친다. §2 vocabulary 와 §3 대조표에 `nodes` 가 선다. I18 의 커밋
  snapshot 과 I19 의 session 선택에 `nodes` 가 함께 걸린다.
- **`tui.md`** — 등록 흐름이 agent 다음에 node 를 묻는다. 상세에 node 가 보이고 고칠 수 있다. memory 고르기는 node
  마다다.
- **`sl_version.md`** — `nodes` 도 `pipelineTypes` 와 같이 행 밖이다.

## 5. 의도된 비대칭 / 예외

**같은 축의 두 값이 빈 값을 반대로 읽는다.** `pipelineTypes` 의 빈 값은 `NL2SQL` 하나이고 `nodes` 의 빈 값은
그 agent 의 node 전부다. 둘 다 그 값이 생기기 전의 동작을 지킨 결과다(§3).

**QuviBot 은 실릴 자리를 만들 때만 정한다.** 이름·본문·적용 조건은 `EditContext` 로 고치지만 실릴 자리는 못
고친다. 만들 때 정하는 것은 그 항목이 아직 branch 에만 있어 main 의 답을 바꾸지 않기 때문이다.

## Appendix

### Changelog
- **2026-10-11** — 신규 작성. issue #1774.
