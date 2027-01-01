# 0003. engine 통합 모델 — git submodule → subtree

> Date: 2026-04-29
> 영향 도메인: repo 구성·빌드 (engine, quvi 빌드 파이프라인). [[0002-monorepo-transition]] 의 후속.

## 1. 맥락 / Context

[[0002-monorepo-transition]] 시점(2026-03-09)에 `engine`(Python FastAPI 모듈
서버)은 **git submodule** 로 편입돼 있었다 (`478880ac1 feat: add engine as git
submodule`). submodule 모델에서 engine은 별도 repo의 pinned pointer였고:

- 빌드·체크아웃마다 `git submodule init/update` 가 선행 조건
- engine pointer 갱신을 잊으면 monorepo가 stale engine을 가리킴
- engine은 quvi의 **단일 클라이언트**(quvi만 engine을 호출)인데도 lifecycle이
  분리돼 있어, quvi↔engine 동반 변경이 두 단계(engine commit → pointer bump)가 됨

## 2. 결정 / Decision

**engine을 git subtree로 monorepo에 inline한다.** submodule 등록을 해제하고
(`742657a9d`), engine 소스를 `engine/` 디렉토리로 subtree merge (`2fd076d24`
"Add 'engine/' from commit ...").

결과 현재 상태: `engine/` 은 monorepo가 직접 추적하는 일반 디렉토리 (`.gitmodules`
에 engine 항목 없음). langqv·knowledge 는 submodule로 **남는다**.

## 3. 근거 / Why

비대칭의 핵심 — **engine은 inline, langqv/knowledge는 submodule**:

- **engine (→ subtree)**: quvi의 단일 클라이언트. quvi와 lockstep으로 바뀐다
  (quvi↔engine HTTP contract 변경은 양쪽 동시). 독립 배포 대상이 아니라 quvi
  Docker 이미지 빌드의 일부. → monorepo 안에 직접 두면 동반 변경이 단일 commit,
  submodule init 마찰 0.

> **소스 축 vs 런타임 축 (2026-07-17 note, ADR [[0049-quvi-engine-container-copackaging]]).** 위 "quvi
> Docker 이미지 빌드의 일부"는 *소스/빌드* 축이다 — engine 소스가 quvi 이미지 빌드에 inline 된다는 뜻.
> 이 문구가 "그럼 *런타임*도 한 컨테이너?"를 반복 유발해왔는데, 그건 **별개 축**이었다. 2026-07-17
> ADR 0049 가 런타임 축도 닫아 **quvi+engine 을 한 런타임 컨테이너로 co-package** 한다(supervisor 2-process).
> 이제 두 축이 정렬되지만 polyglot 이라 same-process 는 여전히 불가 — 병합 후에도 2 프로세스 over localhost
> HTTP, 이 ADR 이 정한 quvi↔engine HTTP contract·boundary test 는 그대로 남는다.
- **langqv/knowledge (submodule 유지)**: 독립 lifecycle. langqv는 범용 LLM SDK,
  knowledge는 별도 관리 자산. lockstep이 아니므로 pinned pointer가 맞다.

> 근거 단락은 commit 메시지에 명시돼 있지 않다 — PR #282/관련 commit은 "submodule
> → subtree" 라는 WHAT만 기록한다. 위 trade-off는 (a) engine이 quvi의 단일
> 클라이언트라는 사실(CLAUDE.md Architecture), (b) langqv/knowledge가 submodule로
> 남은 관찰된 비대칭에서 재구성한 것. owner 확인 시 보강.

## 4. 함의 / Consequences

- **빌드 단순화**: engine은 monorepo 체크아웃에 항상 포함. engine만을 위한
  submodule init 단계 제거.
- **upstream 동기화 비용**: subtree는 별도 engine upstream repo와의 양방향 sync에
  `git subtree pull/push` 가 필요 (submodule의 pointer bump보다 무겁다). engine을
  주로 monorepo 안에서 직접 수정하는 운영이면 이 비용은 거의 들지 않는다.
- **engine 테스트 정책**: engine이 quvi의 단일 클라이언트라는 점은 그대로 — engine
  endpoint 검증은 quvi integration test가 실제 engine 컨테이너를 HTTP로 호출 (CLAUDE.md
  Architecture > engine, `docs/spec/*` boundary 테스트 정책).

## 5. 의도된 비대칭

- **engine=subtree vs langqv/knowledge=submodule** 은 의도된 비대칭이다 (§3). 셋을
  같은 모델로 통일하지 않은 것은 lockstep 여부의 차이 때문.

## Appendix

### Changelog
- **2026-04-29** — 신규 작성(소급). PR #282 `chore/inline-engine` + subtree add
  `2fd076d24` 를 ADR로 정착. 동시에 CLAUDE.md Architecture 절의 "engine: ... git
  submodule" 표기를 "subtree"로 정정 (이 ADR 작성 전까지 drift 상태였음).
- **2026-07-17** — §3 에 소스 축 vs 런타임 축 구분 note 추가(ADR
  [[0049-quvi-engine-container-copackaging]] 동반). "quvi 이미지 빌드의 일부" 문구가 런타임 co-packaging
  물음을 반복 유발해온 걸 명문화 — 소스는 이 ADR(subtree), 런타임은 0049(단일 컨테이너). 결정 변경 아님(문서
  drift 방지 note).
- **2026-08-05** — §5 의 비대칭이 소멸. `langqv` 는 ADR [[0018-langqv-dissolution-into-quvi]] 가
  흡수했고, `knowledge-storage` 는 이날 submodule 해체 후 워크스페이스 형제(`~/src/knowledge-storage`)로 나갔다
  (동기: 세션마다 `quvi/CLAUDE.md`·`src/CLAUDE.md` 가 딸려 들어오는 컨텍스트 비용). **이제 quvi 에
  submodule 은 없다** — `.gitmodules` 자체가 없다. 결정 변경 아님(§5 는 그때의 기록으로 동결) —
  본문을 현재형으로 읽지 말라는 표시. knowledge 는 빌드·CI 에 들어간 적이 없어 코드·빌드 영향 0.
  같은 날 repo 가 `knowledge-storage` 로 rename 되면서, `docs/` 에 남아 있던 상대링크 16개는
  경로를 고치는 대신 **규약형(repo 이름 붙인 순수 텍스트)으로 정규화**했다 — distill 흐름이
  일방향이라 quvi 가 그 repo 로 해석되는 경로를 쥐고 있을 이유가 없다(`docs/AGENTS.md`).
