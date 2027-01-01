# `docs/` — 문서 타입 지도 (Doc Taxonomy)

> 문서 규약(spec/adr 작성법)의 정본은 `docs/DOC_CONVENTION.md`(daquv-core 공통).
> 이 file 은 이 repo 고유 사항만 소유한다.

세 칸(spec / deployment / adr)·판별자 셋·ADR 게이트·미결의 거처·"서술 문서를 만들지 않는다"는
전부 공통 규약이 소유한다. 여기 적는 것은 **quvi 에서만 참인 것**이다 — quvi 고유의 감사 tool,
`docs/` 안의 다른 디렉토리, 이행 scaffold, 다른 repo 와의 관계.

## quvi 의 감사 tool

spec 칸의 감사는 `/quvi-review <spec>` skill 이다. spec 은 문서가 정본이라 코드가 어긋나면 코드가
틀린 것이고, 그 어긋남을 찾는 것이 이 tool 다. adr 칸에는 감사 tool 가 없다.

## 공통 규약의 quvi 사례

- **ADR 게이트를 통과한 예**: repo 구성 전환(`0002`), engine 통합 모델 변경(`0003`), 런타임
  co-packaging(`0049`) — 전부 spec 은 안 건드리지만 **빌드·배포 형상을 바꿨다**.
- **통과하지 못한 예**: SaaS 로 팔지 않는다 → `README.md` §"어디에 배포되는가". `docs/adr/` 는 그런
  결정을 담아본 적이 없다.
- **서술 문서를 해체한 예**: 구 `docs/architecture.md` 는 마지막 줄이 *"세부가 코드와 어긋나면
  코드가 정본"* 이었는데, 본문 §5·§6 은 HTTP 메서드 제약과 저장소 경계라는 진짜 invariant 를 담고
  있었다. 2026-08-21 해체 — invariant 는 `spec/service_seam.md`·`spec/data_layer.md` 로, 토폴로지·빌드
  seam 은 `spec/deployment.md` 로, 모듈 방향은 `AGENTS.md` §Architecture 로 갈랐다.

## 세 칸에 안 들어가는 것

taxonomy 는 `docs/` 를 전부 덮지 않는다. 아래는 **의도적으로 밖**이다 — 억지로 세 칸에
욱여넣지 말 것.

| 위치 | 무엇 |
|---|---|
| `AGENTS.md` (repo 루트, `CLAUDE.md` 는 `@AGENTS.md` 한 줄) | agent 작업 규약·코딩 컨벤션. 항상 로드되는 **operative directive** — 규칙의 *왜*는 adr, 계약은 spec |
| `README.md` (repo 루트) | "왜 제품이 이 모양인가". 제품 철학·대외 정의·팔지 않기로 한 것 |
| `docs/DOC_CONVENTION.md` | daquv-core 모든 repo 가 공유하는 문서 규약의 정본. spec·adr·deployment 문서가 아니라 그 셋을 쓰는 법이다 |
| `tmp_plan/` | 이행 scaffold (아래) |
| `code_review/` | `/quvi-review` skill 의 작업 공간 (sub-agent 의 raw 결과·검증 기록·prompt). 공유 기록은 GitHub 실행 이슈 |
| `ui-mocks/` | UI 의도 mock PR 의 브랜치에만 있다 — `<화면>--<의도>/current.html`·`proposed.html`. 채택되면 같은 브랜치에서 구현하고 지운다. main 에 들어오지 않는다 |
| `liquibase/` | 에어갭 DBA 전달용 SQL 아티팩트 |
| `reference/` | 외부 벤더 자료(LLM API 스펙). 우리가 쓰는 문서가 아니다 |
| `context_examples/` | 일부 도메인만 쓰는 능력의 context 예시. **어느 배포에도 심기지 않는다** — 배포처 관리자가 읽고 자기 자리에 옮겨 쓰는 원본이다. durable 아티팩트이며 `spec/context.md` 가 가리킨다 |
| `.claude/skills/` (repo 루트) | 자주 하는 작업의 **절차** — changeset 작성·tool 정의 작성·화면 부품·설치 스냅샷·배포 튜닝·코드 리뷰·연구 corpus 운영(`research/`). 계약은 spec 에 두고 skill 은 그것을 따르는 방법만 담는다 |
| `patent/` | 특허 청구항 초안과 변리사 검토 기록. **청구항은 코드를 추종하지 않는다** — spec 과의 drift 를 추적하지 않고 stale 로 보지 않는다. 받은 문서의 원본은 filebox `patent`. 규칙은 `patent/README.md` |
| `research/` | 연구 corpus — 논문·블로그 digest(9개 category), 원장 `catalog.json`·`removed.json`, 경쟁사 스냅샷, 그것을 다루는 스크립트. 제품의 계약도 결정도 아니다 — 제품 쪽 사실은 `README.md`·`spec/`·`adr/` 를 repo 상대경로로 가리킬 뿐 사본을 두지 않는다. 규칙은 `research/AGENTS.md`, 절차는 `daily-news`·`research-*`·`competitor-sync`·`read-pdf` skill. 이 repo 로 들어온 결정은 ADR `grrqg4` |
| `others/` | 말 그대로 others. 분류되지 않은 것들이 여기 있다 — durable 아티팩트가 여기를 참조하지 않는다 |

**quvi 에는 deployment 칸이 따로 없다.** 배포 구조의 계약은 `spec/deployment.md`(spec 칸)에 있고, 배포별
튜닝은 `/deploy-tuning` skill 이다. `docs/` 최상위에 운영 안내 문서를 새로 두지 않는다 —
구조면 spec, 자주 하는 절차면 skill 로 간다.

## `tmp_plan/` — 이행 scaffold (taxonomy 밖, 이행 후 삭제)

세 칸은 durable 하다. `tmp_plan/`은 **그중 무엇도 아니다** — 아직 code가 없어
서로의 seam을 추측하면 안 될 때, 병렬 구현을 조율하려 진실을 임시로 고정해두는
**이행용 scaffold**다(시그니처 고정판·phase 계획·마이그레이션 체크리스트).

- **이행이 랜딩하면 dissolve → 삭제.** 내용의 거처는 이미 정해져 있다 — HOW→`code`,
  결정→`adr`, invariant·의도→`spec`, 배포 형상→`deployment`. 흩어지고 나면 tmp_plan 문서는
  지운다(git이 이력 보존). **승격(→`spec`) 아님** — 구현 계획은 spec 성격(현재형 invariant)이 아니다.
- **durable 아티팩트는 `tmp_plan`을 참조하지 않는다.** `code`·`spec`·`adr`이
  `docs/tmp_plan/X.md §N`을 가리키면 durable→ephemeral 역류(anti-pattern)다 — 그 참조는
  tmp_plan이 지워지는 순간 dangling이 된다. 애초에 그 invariant·결정의 durable
  home(`spec`/`adr`)으로 앵커한다.

## 다른 repo 와의 관계

- 문서 규약의 정본은 이 repo 의 `docs/DOC_CONVENTION.md` 다. daquv-core 의 다른 repo 는 자기
  `docs/AGENTS.md` 에서 `q-platform/docs/DOC_CONVENTION.md` 처럼 **repo 이름을 붙인 순수 텍스트**로 가리키고,
  본문은 복사하지 않는다 — 사본은 정본이 바뀌어도 아무도 안 고쳐 조용히 갈라진다. 이 repo 의
  `AGENTS.md` 셋은 quvi 고유의 것만 든다.
- 규약을 읽어야 하는 quvi tool 은 이 repo 의 그 file 을 직접 읽는다 — intent review(`/quvi-review`
  skill 의 intent 단위)가 그것을 채점 기준으로 읽고, 없으면 시작하지 않는다.
- 연구 corpus 는 이 repo 의 `docs/research/` 다 (ADR `grrqg4`). 제품 문서를 같은 checkout 에서 경로로
  직접 읽으므로 spec 을 연구 쪽으로 옮겨 적는 mirror 도, 그 동기화도 없다.
- ⚠️ **동결된 ADR 본문의 `Provenance: knowledge-storage/thinking/X.md` 는 그대로 둔다.** 그 노트들은
  daquv-core/knowledge-storage repo 의 것이었고(지금은 이 repo 의 `thinking` issue 다), ADR 본문은 고치지 않는다.
  **repo 이름을 붙인 순수 텍스트**라 깨질 링크가 없다 — 역참조는 `grep -rn "thinking/<노트>" docs/` 다.
  새 문서가 연구 corpus 를 가리킬 때는 `docs/research/…` repo 상대경로를 쓴다.

## 결정 서사의 단일 거처 = ADR (history/ 폐지)

> **`docs/spec/history/` 는 폐지됐다 (2026-06-08).** 과거에 단일 spec 진화를
> `spec/history/{spec}.md` sidecar로 분리했으나, 결정 서사의 거처가 둘로 갈리는
> 비대칭을 없애려 ADR로 일원화한다. 기존 history/ 내용은 ADR-worthy 서사만 번호
> ADR로 salvage하고 history/ 디렉토리는 제거한다.

## 각 타입 상세

- quvi 의 ADR 완료 경로(감사 tool 연동) · 새 ADR 절차 → **`adr/AGENTS.md`** (ADR 목록은 `adr/` 디렉토리 자체)
- quvi 의 spec domain 지도 / 디렉토리 구조 / intent review 통합 → **`spec/AGENTS.md`**
- 배포 구조 → **`spec/deployment.md`**, 배포 튜닝 → `/deploy-tuning`
