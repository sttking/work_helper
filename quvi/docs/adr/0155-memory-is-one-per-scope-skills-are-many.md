# 0155. memory 는 범위마다 하나를 고르고 skill 은 여럿을 켠다 — 그리고 넷이 한 자리에 그 순서로 선다 — Decision Record

> Date: 2026-09-20
> 영향 도메인: agent_custom_context, tui, sl_version

## 1. 맥락 / Context

커스텀 컨텍스트의 두 kind 는 [0112](0112-custom-context-kinds-are-memory-and-skill.md) 에서 이름을
밖에서 가져왔다 — 상주하는 저작 컨텍스트가 memory, 설명이 게이트가 되어 본문이 올라오는 것이 skill.
그런데 **이름만 가져오고 모양은 안 가져왔다.**

밖에서 memory 는 **범위마다 문서 하나**다(코딩 에이전트의 `CLAUDE.md` 가 그렇다 — 사용자 범위에
하나, 프로젝트 범위에 하나, 실릴 때는 범위 순서로 쌓인다). 이 저장소의 memory 는 소유자당 10건·
20건까지 등록되고 **켜진 것이 전부** `<item>` 으로 이어붙어 실린다. 항목마다 켜고 끄기가 따로이고
서로 배타가 아니다. 그래서 "지금 실리는 memory 가 무엇인가" 에 답하려면 켜진 것을 전부 모아 읽어야
하고, 여럿이 같이 실리는 탓에 그 나열 순서를 정하는 값(priority)이 따로 필요해졌다.

skill 은 이미 밖의 모양이다 — 여럿을 등록하고 각각 켜고 끄며, 켜진 것이 목록에 선다. 파이프라인 노드가
prompt 는 **하나**를 고르고 tool 은 **여럿**을 거는 것과 같은 짝이다.

또 하나: [0152](0152-skill-is-one-mechanism-loaded-by-the-skill-tool.md) 가 skill 목록을 system prompt
말미에 따로 붙였다. memory 는 `{custom_context}` 자리에, skill 목록은 다른 자리에 — 한 도메인의 것이
프롬프트의 두 곳에 흩어져 있고, 목록 안에서 두 소유의 순서도 정해져 있지 않다.

## 2. 결정 / Decision

**memory 는 범위마다 하나를 고른다. skill 은 범위마다 여럿을 켠다. 실릴 때는 넷이 한 자리에 이
순서로 선다 — universe memory → user memory → universe skill 목록 → user skill 목록.**

1. **memory 는 preset 이다.** 한 범위(universe 의 그 버전, 또는 그 사용자)에 여러 건을 등록할 수
   있지만 **켜진 것은 하나**다. 하나를 켜면 같은 범위에서 그것과 agent(`pipelineTypes`)가 겹치는 다른
   memory 가 꺼진다. 겹치지 않는 것(질의용 하나, 운영자 bot 용 하나)은 서로 경쟁하지 않는다.
2. **skill 은 그대로다** — 여럿을 켜고, 켜진 것이 목록에 선다.
3. **배타는 켤 때 강제한다 — 읽을 때가 아니라.** 이미 여러 memory 가 켜져 있는 배포는 누군가 다음에
   memory 를 켜기 전까지 지금처럼 전부 실린다.
4. **넷이 `{custom_context}` 한 자리에 선다.** skill 목록은 그 값 안으로 들어오고, 목록 안에서
   universe 것이 앞·user 것이 뒤다. 목록은 당길 수 있는 노드(tool-calling 이고 `Skill` 이 link 된
   노드)의 값에만 든다 — 나머지 노드의 값은 memory 와 이미 로드된 skill 본문뿐이다.
5. **제품 skill 은 같은 목록의 맨 앞에 선다.** 그 노드가 `custom_context` 를 선언하지 않았으면
   (오늘의 QuviBot) 목록은 지금처럼 system prompt 말미에 붙는다 — 설 자리가 그것뿐이다.
6. **priority 는 memory 에서 뜻을 잃는다.** 컬럼은 남기고(skill 목록의 순서에 쓰인다) 편집 표면은
   만들지 않는다.

버린 길: 읽을 때 하나로 자르기 · 업그레이드 때 여러 memory 를 한 문서로 자동 병합 · memory 를
노드 배선에서 고르게 하기 · skill 목록을 소유별로 다른 자리에 두기.

## 3. 근거 / Why

**"지금 무엇이 실리나" 가 문서 하나로 답해져야 한다.** 이 도메인에서 가장 비싼 실패는 침묵이다 —
실려야 할 것이 안 실려도, 안 실려야 할 것이 실려도 예외 없이 답의 모양만 달라진다. 켜진 조각을
모아야 전체가 보이는 구조는 그 침묵을 키운다: 조각 하나를 끄고 켠 결과가 나머지 조각과의 조합으로만
나타난다. 하나를 고르는 구조에서는 고른 그 문서가 곧 실리는 전부다.

**prompt 와 tool 의 짝이 이미 이 모양이다.** 노드는 prompt 하나와 tool 여럿을 건다. 운영자가 이미 아는
모양을 그대로 쓰면 설명할 것이 없다 — memory 는 고르고, skill 은 켠다.

**읽을 때 자르지 않는 이유는 업그레이드만으로 답이 달라지면 안 되기 때문이다**(I3 과 같은 이유).
읽는 쪽에서 첫 번째만 남기면 여러 memory 를 켜 둔 배포의 지시가 배포 직후 조용히 빠진다. 켤 때만
강제하면 그 배포는 누군가 memory 를 만질 때 — 즉 사람이 보고 있을 때 — 하나로 정리된다. 그 전까지는
콘솔이 "여럿이 같이 켜져 있다" 를 찍어 상태를 드러낸다.

**한 자리에 모으는 이유는 서열이 코드에서 한 번만 정해지게 하기 위해서다**(I11 과 같은 이유). 자리가
둘이면 memory 와 skill 목록 중 무엇이 앞인지가 프롬프트 편집자의 손에 있고, 그 결정은 어느 화면에도
나타나지 않는다.

## 4. 함의 / Consequences

- **`agent_custom_context.md`** — Vocabulary 의 memory 가 "그 범위에서 고른 하나" 가 된다. 새
  invariant: 범위당 켜진 memory 는 agent 마다 하나, 배타는 켤 때 강제. 주입 블록의 순서가 넷으로
  늘어난다. I5b 의 "카탈로그는 system prompt 에 붙는다" 를 "`{custom_context}` 값 안에 선다" 로 고친다.
- **`tui.md`** — memory 의 켜기는 "고르기" 다. 켜면 무엇이 꺼졌는지를 같이 말한다.
- **`sl_version.md`** — 바뀌는 것 없음. 브랜치에서 memory 를 바꿔 고르면 두 항목의 status 변경이
  diff 에 나타나고 그대로 merge 된다.

## 5. 의도된 비대칭 / 예외

**개인 memory 는 등록이 곧 적용이라(태어날 때 켜짐), 새로 등록하면 쓰던 것이 꺼진다.** universe
memory 는 꺼진 채 태어나므로 등록만으로는 아무것도 바뀌지 않는다. 같은 규칙의 결과가 소유에 따라
다르게 보이는 것이고, 콘솔은 꺼진 항목의 이름을 말해 그 차이를 드러낸다.

**merge 는 배타를 다시 강제하지 않는다.** 브랜치에서 하나를 골랐으면 그 선택은 두 status 변경으로
diff 에 실려 있다. merge 에서 또 강제하면 diff 에 없는 변경이 운영에 생긴다.

## Appendix

### Changelog
- **2026-09-20** — 신규 작성.
- **2026-10-11** — "켜진 memory 는 agent 마다 하나" 는 ADR [`qgajfd`](qgajfd-custom-context-picks-the-nodes-it-loads-into.md)
  이 node 마다 하나로 고쳤다 — 같은 node 에 함께 실리는 memory 끼리만 경쟁한다.
