# 0004. Vendor-neutral DB portability — DBMS를 우리가 못 정하는 곳이 있다

> Date: foundational (최초 증거: `text_store` 분할 migration v1.4.0~, `db.changelog` 전반)
> 영향 도메인: 전 영역 — 엔티티 매핑, native SQL, Liquibase migration, 테스트 SQL, 인증 trust boundary

## 1. 맥락 / Context

quvi는 자체 DB를 우리가 고른 한 벤더 위에서만 굴리는 제품이 아니다. **배포
컨텍스트에 따라 DBMS를 우리가 정하지 못하는 곳이 있다** — 고객사/SI 환경이 이미
운영 중인 상용 DBMS(Oracle, PostgreSQL, MySQL 등)를 강제하고, 그 DB는 고객사
DBA가 관리한다. 우리에겐 선택권이 없다.

이 사실의 함의: 설계가 **단일 벤더에 종속되면, DBMS가 지정되는 그런 컨텍스트에는
아예 진입할 수 없다.** 벤더 종속은 단순한 기술 부채가 아니라 *시장/배포
optionality의 상실*이다.

## 2. 결정 / Decision

**제품의 DB 계층은 벤더 중립이어야 한다.** 어떤 상용 DBMS에 올려도 동작하도록,
특정 벤더에만 존재하는 기능·타입·문법에 의존하지 않는다. 운영 규칙(operative
directive)은 `CLAUDE.md`가 보유하며, 본 ADR은 그 규칙들이 *왜* 존재하는지를 박는다.

핵심 규칙(= 이 결정의 귀결):

- native query는 **ANSI SQL만**. dialect 차이를 가정하지 않는다.
- 엔티티에 벤더 종속 타입 매핑 금지 — `@JdbcTypeCode` 금지, CLOB/TEXT/BLOB/JSON
  컬럼 직접 매핑 금지.
- 긴 텍스트/바이너리는 **`quvi_text_store` 에 VARCHAR(4000) × seq 로 분할 저장**
  (`TextStoreService`). 바이너리는 base64. → 벤더마다 다른 LOB 타입을 피하는 핵심
  메커니즘.
- 스키마 변경은 Liquibase로, **dialect 차이를 단일 changeset으로 못 만들면 그
  changeset을 빼고 application 로직으로 처리** (`docs/db_migration.md §32`).
- 테스트 SQL/JPQL도 동일하게 vendor-neutral (프로덕션과 같은 제약).

## 3. 근거 / Why

벤더 중립은 공짜가 아니다 — `text_store` 분할은 단순 CLOB 컬럼보다 read/write가
번거롭고, ANSI-only는 벤더 특화 최적화를 포기한다. 그럼에도 이 비용을 받아들이는
이유는 **§1의 진입 가능성**이다: DBMS가 지정되는 컨텍스트가 *실재*하므로, 벤더
종속 한 줄이 그 전체 컨텍스트로의 배포를 막는다. 비용(분할 저장의 번거로움) <
손실(시장 진입 불가).

> 비대칭의 정밀화: "모든 고객이 항상 on-prem 다양한 DBMS를 쓴다"가 아니다. *일부*
> 컨텍스트가 DBMS를 강제할 뿐이다. 그러나 제약은 **전역으로 바인딩**된다 — 한
> 군데라도 강제되는 곳이 있으면, 코드베이스 전체가 벤더 중립이어야 그곳에 들어갈
> 수 있기 때문. 우리가 DBMS를 고를 수 있는 배포에서도 굳이 갈라치지 않고 같은
> 중립 코드를 쓴다 (fork 비용 회피 + 단일 코드 경로).

## 4. 함의 / Consequences

- **`quvi_text_store` 패턴**은 이 결정의 직접 산물이다. 엔티티가 긴 텍스트를 가질
  때마다 분할 저장으로 우회 — Liquibase history의 반복되는 `migrate-*-to-text-store`
  changeset(v1.4.0 expression-description, v1.10.6 6개 필드, web_quvi v1.0.3
  long32varchar)이 그 enforcement 흔적.
- **Liquibase 운영 규칙**: dialect별 SQL 생성, `failOnError` 금지, preConditions
  멱등성 — 상세는 `docs/db_migration.md`.
- **인증 trust boundary와의 접점**: DB가 고객사 DBA 관리 하에 있으므로, API key의
  무결성을 DB row 신뢰에 기대지 않고 **서명**으로 보장한다 (고객사 DBA도 만료·내용
  조작 불가). 이 비대칭은 `auth_and_roles.md` / `tui.md`가 소유 — 본 ADR은 그
  *근거의 뿌리*(DBMS·DBA를 우리가 통제 못 함)가 공유됨을 cross-reference로 묶는다.
- **신규 코드 리뷰 기준**: 벤더 특화 코드(native dialect 함수, 벤더 LOB 타입,
  `@JdbcTypeCode`)는 review에서 차단 신호. CLAUDE.md Coding Conventions가 운영 기준.

## 5. 의도된 비대칭

- **우리가 DBMS를 통제하는 배포에서도 벤더 중립 유지** (§3). 갈라치면 두 코드 경로가
  생겨 그게 더 큰 비용. 강제되는 컨텍스트가 *존재*한다는 사실만으로 전역 제약이 정당.

## Appendix

### Changelog
- **2026-06-02** — 신규 작성(소급). Liquibase history 마이닝에서 식별. 흩어져 있던
  벤더 중립 규칙(CLAUDE.md)·dialect fallback(db_migration.md)·text_store 분할
  migration(스키마 history)을 단일 "왜" 아래 통합. rationale 정밀화("항상 on-prem"이
  아니라 "DBMS를 못 정하는 컨텍스트가 존재")는 owner 확인 반영.
