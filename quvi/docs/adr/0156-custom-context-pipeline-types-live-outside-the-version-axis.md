# 0156. 커스텀 컨텍스트의 pipelineTypes 도 버전 축 밖에 산다 — Decision Record

⚠️ **Superseded by ADR [9wrv2k](9wrv2k-wiring-is-a-version-value.md)** (2026-10-13) — custom context 의 pipelineTypes 는 node 배선과 같이 version 의 배선이 됐다. 개인 소유가 자기 행에 둔다는 것은 유효하다.

> Date: 2026-09-20
> 영향 도메인: agent_custom_context, sl_version, tui
> 관계: ADR [`0154`](0154-custom-context-is-scoped-by-pipeline-type-not-by-node.md) 의 §2.6("universe 소유
>   항목에서 이 값은 버전의 값이다")과 그 근거 문단을 **뒤집는다.** 0154 의 나머지 — 축이 노드가 아니라
>   pipeline type 이라는 것, 미지정이 `NL2SQL` 이라는 것, 빈 집합 거부 — 는 그대로다.
>   ADR [`0141`](0141-pipeline-types-live-outside-the-version-axis.md) 의 저장소를 그대로 쓴다.

## 1. 맥락 / Context

0154 는 universe 소유 항목의 `pipelineTypes` 를 버전의 값으로 두었다 — 같은 날 같은 이름의 필드가
prompt·tool·response format 에서는 버전 밖(0141), 커스텀 컨텍스트에서는 버전 안이 됐다. 0154 가 든 근거는
둘이었다: (a) 커스텀 컨텍스트의 이름은 소유자 안에서만 유일해 Universe 의 이름 키에 못 담는다, (b) 이 값만
밖에 두면 브랜치에서 agent 를 넓혀 보는 실험이 곧바로 운영을 바꾼다.

둘 다 버티지 못한다.

- (a) 는 universe 소유에는 해당하지 않는다. universe 소유의 이름은 한 버전 안에서 유일하고, 버전 사이에서
  항목을 맞추는 키가 이미 `(소유, 이름)` 이다. 이름이 겹칠 수 있는 것은 개인 소유인데, 그것은 행 자체가
  버전 밖이라 옮길 필요가 없다.
- (b) 는 이 값이 무엇인지를 잘못 읽었다. "이 지시는 어느 agent 의 것인가" 는 본문(무슨 말을 하는가)이
  아니라 **배선**(어디에 꽂는가)이다. 노드 배선(NodeConfig)은 Universe 단위이고 브랜치 없이 즉시
  운영에 걸린다 — 어느 프롬프트·도구를 노드에 꽂을지가 이미 그런 실험이 안 되는데, 어느 agent 에 지시를
  꽂을지만 merge 를 기다리는 것은 일관성이 없다. 실험할 것은 본문과 켜기끄기이고 그것은 버전 안에 남는다.

그리고 "같은 이름의 필드가 리소스에 따라 축이 갈린다" 는 것 자체가 비용이다: 운영자는 `/context` 에서
prompt 의 pipelineTypes 를 main 에 서서 고치는데, 바로 옆 화면의 같은 이름은 브랜치를 요구했다.

## 2. 결정 / Decision

1. **커스텀 컨텍스트의 `pipelineTypes` 는 소유를 불문하고 버전 축 밖이다.**
2. **universe 소유는 0141 의 저장소에 산다** — `ContextScopeService`, kind `CUSTOM_CONTEXT`, Universe 에
   하나, **이름(title)이 키**. **개인 소유는 지금 자리(자기 행의 text_store 칸)에 남는다** — 행이 이미
   버전 밖이고, Universe 에 매달려 있지 않아 그 저장소의 키(universeId)를 댈 수 없다. 두 자리는
   `CustomContextScopes` 하나 뒤에 숨는다.
3. **fork·diff·merge·revert 는 이 값을 모른다.** export 에는 여전히 항목별로 실리되 출처가 Universe
   저장소이고, import 는 그 Universe 에 덮어쓴다(0141 §2.3 과 같다).
4. **고치는 데 브랜치가 필요 없다.** 콘솔의 "Edit pipelineTypes" 는 universe 항목에서도 스코프를 보지
   않고, 고친 즉시 그 Universe 의 모든 버전에 걸린다는 것을 말한다. 나머지 universe 편집(본문·이름·
   켜기끄기·추가·삭제)은 그대로 브랜치에서만 한다.
5. **이름을 바꾸면 값을 새 이름으로 잇는다.** 이름은 버전의 값이라 브랜치에서 바뀌는데 키가 이름이므로,
   rename 이 옛 이름의 값을 새 이름에 복사한다. **옛 키는 지우지 않는다** — main 은 merge 전까지 옛
   이름으로 읽는다. 삭제도 키를 지우지 않는다(같은 이유). 등록은 언제나 키를 적는다 — 지워진 옛 항목과
   이름이 같아도 그 값을 물려받지 않게.
6. **universe 소유에서는 이 값을 바꿔도 memory 를 끄지 않는다.** 0155 의 "켜진 memory 의 agent 를 넓혀
   겹치면 방금 만진 쪽이 이긴다" 는 개인 소유에만 남는다. 값은 Universe 에 하나인데 켜짐은 버전마다
   달라서, 끄려면 어느 버전에서 끌지를 골라야 하고 그 버전이 main 이면 쓸 수도 없다. 겹침은 0155 의
   경고("Several memories are on")가 말한다 — 배타는 원래 켤 때만 강제된다.
7. **부팅 1회 이행**(`CustomContextScopeMigration`): Universe 마다 키가 없을 때, active main 의 행에 적혀
   있던 값을 이름으로 옮긴다. merge 안 된 브랜치에서만 고친 값은 버린다 — 새 모델에 그 값이 설 자리가
   없다. 옛 칸은 지우지 않는다(아무도 안 읽고, 행이 지워질 때 같이 지워진다. FK 가 없어 0141 §5 의
   잠금이 생기지 않는다).

## 3. 근거 / Why

- **자리는 값의 성격이 정한다.** 본문·적용 조건·켜짐은 "무엇을 말하는가" 라 리뷰·롤백의 대상이고, agent
  지목은 "어디에 꽂는가" 라 배선이다. 0141 은 소비자가 Universe 단위라는 데서 같은 결론에 닿았다.
- **0141 과 다른 점 하나 — 이 값은 런타임이 읽는다.** prompt·tool 의 태그는 편집기의 필터일 뿐이지만
  커스텀 컨텍스트의 그것은 해석기가 매 질의에 거른다. 그래서 main 에서 값을 바꾸면 운영의 답이 그
  자리에서 바뀐다. 이것은 노드 배선을 바꿀 때와 같은 성질이고, 콘솔이 그 사실을 말하는 것으로 받는다.
- **이름 키의 비용은 rename 하나다.** 행 id 는 merge 마다 새로 매겨져 키가 못 되고, 버전 사이의 정체성은
  이미 이름이다. rename 이 값을 잇는 한 줄로 끝난다.

## 4. 함의 / Consequences

- **`agent_custom_context.md`** — I7b 의 "버전의 값" 문장이 반전, I14 의 버전 값 목록에서 빠짐, 비교 표,
  export 절의 출처.
- **`sl_version.md`** — I1 의 "행 밖" 문단에 커스텀 컨텍스트가 합류. diff 필드는 셋(`body`·`status`·`when`).
- **`tui.md`** — universe 편집의 브랜치 규율에서 pipelineTypes 가 빠진다.
- 남는 것: rename 뒤 옛 이름의 키가 저장소에 남는다(고아). 읽는 쪽이 없어 무해하고, 같은 이름으로 다시
  등록하면 덮인다.

## 5. 의도된 비대칭 / 예외

- 같은 값이 소유에 따라 다른 자리에 산다(Universe 저장소 vs 자기 행). 둘 다 "버전 밖" 이라는 성질은
  같고, 갈리는 것은 매달린 곳이다.
- 브랜치에서 이름을 바꾼 항목의 값을 그 뒤에 고치면 새 이름의 키만 바뀐다 — main 은 merge 전까지 옛
  이름의 값을 읽는다. "즉시" 의 유일한 예외이고, 이름이 버전의 값인 한 피할 수 없다.

## Appendix

### Changelog
- **2026-09-20** — 신규 작성. 0154 §2.6 을 뒤집는다.
