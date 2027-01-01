# m2v6qd. 외부 발급자 token 의 claim 은 기존 IdP 역할 매핑으로 역할·범위를 정하고, 운영자 표면도 받는다 — Decision Record

⚠️ **Partially superseded by ADR [a50gad](a50gad-every-non-protocol-claim-is-a-request-attribute.md)** (2026-10-24) — 결정 5(`attribute-claims` 를 비우면 연동하지 않는다): 고르는 설정이 걷혔고, 외부 발급자 token 은 프로토콜 claim 을 뺀 전부를 속성으로 매 호출 연동한다.

> Date: 2026-10-21
> 영향 도메인: mcp_server_forward(§8b) · auth_and_roles(I6·I8) · universe(Assignment Condition)
> 관계: [h8c4rz](h8c4rz-user-surfaces-take-an-external-issuers-access-token.md) 의 결정 4(1차는 사용자 표면에서만 받는다)와 결정 6(비우면 속성이 없다)을 **넓힌다** — 결정 1~3·5·7~9(발급자 설정·좁은 검증·표면별 audience·등록된 사용자만·공존·키 조회)는 그대로다. 이슈 #2269.

## 1. 맥락 / Context

h8c4rz 는 외부 발급자(Keycloak)의 token 으로 **사람과 속성**을 세웠다. 남은 것이 둘이었다. (1) 운영 역할을 IdP claim 으로 줄지 정하지 않아 운영자 표면(`quvibot`·`alchemist`)을 열지 않았다. (2) 속성이 접근 규칙(Request Attribute)에는 가지만 **그 사람의 역할과 범위(Universe)**는 웹 로그인 때만 IdP 에서 갈아 끼워진다 — MCP 만 쓰는 사람의 역할은 옛 값으로 남는다.

사내 규칙이 이 둘을 요구한다(control-plane). 운영자 ⇔ `department == "비즈니스팀"` 또는 `"quvi-operators" ∈ groups`, 그 밖은 `customer`(claim 이 없거나 모르는 값이어도 닫힌 쪽으로 실패). 규칙은 고객마다 claim 이름과 값이 달라 **설정**이어야 한다.

QUVI 에는 이미 그 설정이 있다. Access Admin 의 **IdP 역할 매핑**("IdP 속성 이 값 → 이 역할", 배포 전체 한 벌, Resources Version 이력)과 범위 **Assignment Condition**이고, 웹 로그인이 이 둘을 IdP 가 실어 온 속성으로 돌린다. 새 규칙 설정을 하나 더 만들면 같은 사실을 두 곳에서 정하게 된다.

## 2. 결정 / Decision

1. **외부 token 이 세운 속성으로 매 호출 IdP 역할 연동과 범위 배정을 한다.** `attribute-claims` 를 고른 배포에서, token 이 검증되고 그 사람이 QUVI 에 있으면 `syncIdpRoles`(IdP 역할 매핑)와 `reassign`(Assignment Condition)을 그 속성으로 부른다. 웹 로그인과 같은 두 함수이고 둘 다 idempotent 라 달라진 것이 없으면 쓰지 않는다. 신원과 속성을 같은 주체(서명한 발급자)가 세운 경로라 두 함수의 계약(`syncIdpRoles`: "신원과 속성을 같은 주체가 세운 경로여야 한다")을 지킨다.
2. **규칙은 새 설정이 아니라 기존 IdP 역할 매핑이다.** 사내 규칙은 매핑 행으로 적는다 — `department=비즈니스팀 → <운영 역할>`, `groups=quvi-operators → <운영 역할>`(같은 역할을 주는 두 행이 OR 이다). 목록 값(`groups`)은 포함 비교다. 매핑에 없는 사람은 IdP 역할이 비고 기본 등급 `customer` 다(**닫힌 쪽으로 실패**).
3. **운영자 표면도 외부 token 을 받는다.** audience 는 표면마다 그 표면의 주소이고, 표면의 floor(admin)는 그 사람의 **역할**이 정한다 — token 이 정하지 않는다. protected resource metadata 는 모든 표면에서 외부 발급자만 광고한다.
4. **System Admin·Access Admin 은 이 경로로 서지 않는다**(I8, `isIdpGrantable`). IdP 그룹을 고칠 수 있는 사람이 이 배포의 관리자를 늘리지 못한다. 외부 token 이 줄 수 있는 것은 Universe 안의 역할(Universe Admin·Semantic Layer Editor·Maintainer 등)이다.
5. **`attribute-claims` 를 비우면 이 연동을 하지 않는다.** 빈 속성으로 연동하면 "매핑이 없으면 IdP 역할이 거둬진다"는 계약 때문에 웹 로그인이 세운 IdP 역할을 MCP 호출이 거둬 버린다. 속성을 싣기로 한 배포(claim 을 고른 배포)만 token 이 역할의 출처다.

### 버린 접근

- **역할을 정하는 환경변수(claim → 역할 규칙)를 따로 둔다.** 고객마다 달라 UI 에서 Access Admin 이 정하는 매핑이 이미 있고, 둘이면 같은 사실의 출처가 갈린다. 이력(Resources Version)·감사(`role.idp-sync`)도 기존 경로에 있다.
- **연동을 첫 호출이나 주기적으로만 한다.** 회수가 늦어진다. 두 함수가 idempotent 라 매 호출이 비싸지 않다고 보았다(측정하지 않았다 — 미결).
- **운영자 표면을 계속 닫는다.** 운영자가 MCP 로 Semantic Layer 를 관리하는 것이 이 제품의 한 축이고, 사내 규칙이 요구한다.

## 3. 근거 / Why

역할의 출처가 IdP 라면 IdP 에서 빠진 권한은 다음 호출에서 빠져야 한다(auth_and_roles I6: 회수가 "은행 권한 시스템을 따라와야 해서"). 웹 로그인 때만 갈아 끼우면 MCP 만 쓰는 사람의 회수가 무기한 늦다.

## 4. 함의 / Consequences

- **realm(발급자)이 지켜야 할 것**: 역할·범위를 정하는 claim(`department`·`groups` 등)을 사용자가 **스스로 고칠 수 없어야** 한다(Keycloak user profile 의 `edit: [admin]`, 그룹은 운영자 명단). 이 claim 을 고칠 수 있는 사람이 곧 이 배포의 운영자를 늘릴 수 있는 사람이다 — 단 System Admin·Access Admin 은 못 준다.
- **웹 로그인과 같은 claim 이름을 쓴다**: `quvi.oidc.attribute-claims`(웹)와 `quvi.oauth.trusted-issuer.attribute-claims`(MCP)가 가리키는 속성이 다르면 두 경로가 서로의 IdP 역할을 거둔다.
- **`mcp_server_forward.md`** I-A10 을 고친다. h8c4rz 의 결정 4·6 에 부분 대체 표시를 단다.

## 5. 의도된 비대칭 / 예외

- **외부 token 의 IdP 역할 연동은 MCP 호출마다 돈다.** QUVI 자체 token 은 동의 시점의 속성을 쓰고 이 연동을 하지 않는다.
- **QUVI 에 없는 사람은 연동하지 않는다**(`provision` 이 없으면 거절 — I-D3). 처음 쓰는 순간 만들어진 사람은 같은 호출에서 연동된다.

## Appendix

### 미결

- 매 호출의 비용(IdP 매핑 전체 조회 + 역할 행 조회 + Assignment Condition 전체 판정)을 측정하지 않았다. 필요하면 (사람, 속성 해시) 단위로 짧게 캐시한다.
- web_quvi 의 OIDC 로그인(웹)과 속성 이름을 같게 유지하는 일을 설정 하나로 합칠지.
- 운영자 표면에서 외부 token 의 사람이 branch·session 을 쓸 때 별도 문제가 없는지 실제 client 로 확인하지 않았다.

### Changelog
- **2026-10-21** — 신규 작성.
