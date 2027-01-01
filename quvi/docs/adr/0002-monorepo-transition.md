# 0002. Monorepo 전환 — quvi repo가 qvdev 역할 흡수

> Date: 2026-03-09
> 영향 도메인: 전 컴포넌트 빌드·배포 구조 (quvi, web_quvi/admin_quvi/chat_quvi, engine, langqv, infra)

## 1. 맥락 / Context

전환 이전, 시스템은 **여러 독립 git repo로 분산**되어 있었다:

- `quvi` — NL2SQL 엔진 API 서버 (Spring Boot)
- `admin_quvi`, `chat_quvi` — 각자 독립 `.git` 을 가진 별도 repo
- `qvdev` — 배포·인프라 루트 (docker-compose, nginx, semantic_layers 등 운영 자산)
- `langqv` — LLM 통합 SDK

각 컴포넌트가 별도 repo이므로, 한 기능이 quvi API + admin UI + 배포 config 를
동시에 건드리면 **여러 repo에 걸친 비원자적 변경**이 됐다. 버전 정합성(어느 quvi가
어느 admin과 어느 배포 config에 맞는지)을 사람이 맞춰야 했고, cross-cutting 리뷰·
롤백이 어려웠다.

## 2. 결정 / Decision

**단일 monorepo로 통합한다.** `quvi` repo를 루트로 삼아 qvdev의 인프라 역할까지
흡수한다. 구체적으로 (`c8aabd919`):

- quvi 소스를 `quvi/` 하위로 이동 (git rename 감지로 히스토리 보존)
- `admin_quvi`, `chat_quvi` 코드를 monorepo에 흡수 (독립 `.git` 제거)
- `langqv` 를 **git submodule** 로 전환 (독립 SDK라 별도 lifecycle 유지)
- qvdev 루트 자산(`docker-compose.yml`, `nginx/`, `semantic_layers/` 등)을 통합
- `.gitignore` 통합 (quvi + qvdev)
- `docs/knowledge` 는 독립 git 유지 (`.gitignore` 처리 — 별도 submodule)

## 3. 근거 / Why

monorepo의 핵심 이득은 **cross-cutting 변경의 원자성**이다. NL2SQL 기능 하나가
quvi API · admin UI · chat UI · 배포 config 를 동시에 바꿀 때, 단일 commit/PR로
원자적으로 처리되고 단일 리뷰·롤백 단위가 된다. 분산 repo 시절의 버전 정합성
수작업이 사라진다.

비대칭 — **무엇을 흡수하고 무엇을 submodule로 남겼나**:

- **흡수 (admin_quvi, chat_quvi)**: quvi와 lockstep으로 바뀌는, 같은 제품의 부분.
  독립 lifecycle이 없으므로 monorepo 안으로.
- **submodule 유지 (langqv, knowledge)**: 독립적으로 버전이 도는 자산. langqv는
  여러 프로젝트가 쓸 수 있는 범용 LLM SDK, knowledge는 별도 관리 대상. lockstep이
  아니므로 pin된 pointer로 참조.

> 근거 단락은 commit 메시지가 명시한 WHAT(흡수/submodule 구분)에서 *관찰 가능한
> 의도*를 재구성한 것이다. "왜 admin/chat은 흡수, langqv는 submodule"의 명시
> rationale은 commit에 기록돼 있지 않다 — owner 확인 시 보강.

## 4. 함의 / Consequences

- **빌드/배포**: 모든 서비스가 한 repo에서 빌드된다. `docker-compose.yml`·배포
  스크립트가 repo 루트에 위치. 이후 CI/CD는 단일 repo push 기준으로 동작
  (`docs/deployment.md`).
- **submodule 운영 부담**: `langqv`, `knowledge` 는 pointer 갱신을 잊으면 stale.
  submodule init/update 가 빌드 선행 조건.
- **engine 의 후속 결정**: engine은 이 시점엔 아직 submodule이었고, 2026-04-29에
  subtree로 전환된다 — [[0003-engine-subtree]].
- **CLAUDE.md Architecture 절**: 컴포넌트 구성(quvi/web_quvi/langqv/engine)의
  현재 기준점이 이 monorepo 구조다.

## Appendix

### Changelog
- **2026-03-09** — 신규 작성(소급). `c8aabd919` "refactor: monorepo 전환 — quvi repo가
  qvdev 역할 흡수"를 ADR로 정착. git log 기반 재구성.
