# a50gad. IdP token 의 프로토콜 claim 을 뺀 전부가 Request Attribute 다 — 고르는 설정을 걷는다 — Decision Record

> Date: 2026-10-24
> 영향 도메인: mcp_server_forward(I-A10) · auth_and_roles · access_shaping
> 관계: [m2v6qd](m2v6qd-external-token-claims-set-roles-through-the-idp-role-mapping.md) 의 결정 5(`attribute-claims` 를 비우면
> 연동하지 않는다)와 [h8c4rz](h8c4rz-user-surfaces-take-an-external-issuers-access-token.md) 의 결정 6 중 "고른 claim 만, 비우면
> 속성이 없다" 를 **대체한다**. 두 ADR 의 다른 결정은 그대로다.

## 1. 맥락 / Context

IdP token 의 어느 claim 을 Request Attribute 로 받을지 고르는 설정이 두 벌 있었다 — 웹 로그인의 `quvi.oidc.attribute-claims`
(비우면 프로토콜 claim 을 뺀 전부)와 MCP 의 `quvi.oauth.trusted-issuer.attribute-claims`(비우면 아무것도 안 받고 IdP 역할 연동도
안 한다). 기본값이 서로 반대이고, 두 목록이 갈리면 두 경로가 서로의 IdP 역할을 거뒀다.

고객이 "`organization` claim 을 새로 실을 테니 행 필터에 써 달라" 고 하면, IdP mapper 와 Access Rule 말고도 배포 서버의 환경변수를
고치고 재기동해야 했다. 그 설정이 무엇을 지키는지 다시 물었다.

## 2. 결정 / Decision

1. **두 설정을 걷는다.** 웹 로그인(ID token)과 MCP(access token) 모두 **프로토콜 claim 을 뺀 전부**를 Request Attribute 로 받는다.
   값은 문자열 또는 문자열 목록만이고 객체 값은 빠진다(종전과 같다). 프로토콜 claim 목록은 두 경로가 같다.
2. **외부 발급자 token 은 매 MCP 호출 IdP 역할 연동과 범위 배정을 한다** — 켜는 설정이 따로 없다. 발급자를 신뢰하기로 한
   배포(`quvi.oauth.trusted-issuer.url`)에서 그 token 이 역할의 출처다.
3. **어느 claim 이 권한에 쓰이는지는 운영자가 규칙에 적은 이름이 정한다** — Access Rule 의 `{{변수}}`·조건, IdP 역할 매핑, Assignment
   Condition. 규칙이 적지 않은 claim 은 아무 일도 하지 않는다. 규칙이 적은 claim 을 사용자가 못 고치게 하는 것은 **발급자의 몫**이다.

### 버린 접근

- **allowlist 를 신뢰 경계로 남긴다.** 운영자가 `{{organization}}` 을 쓰면 allowlist 에도 `organization` 을 적게 되고, 그 claim 을
  관리자만 고치는지는 allowlist 가 알 수 없다. 막는 경우는 "규칙이 적은 이름과 같은 이름의, 사용자가 고칠 수 있는 claim 이 token 에
  있다" 뿐인데, 그것은 발급자 설정의 결함이고 allowlist 가 아니라 발급자에서 고친다.
- **MCP 역할 연동을 끄고 켜는 boolean 으로 바꾼다.** 끄면 IdP 에서 빠진 권한이 다음 웹 로그인까지 남는다 — m2v6qd 가 고치려던 회수
  지연이 설정 하나로 되살아난다. 켰을 때 걱정하던 것("access token 에 역할 claim 이 없어 웹 로그인이 세운 역할을 거둔다")은 두
  token 이 같은 사람에 대해 다른 말을 하는 발급자 설정 오류이고, 그때 거두는 쪽은 덜 보이는 방향이라 닫힌 실패다.

## 3. 근거 / Why

신뢰는 발급자 단위로 이미 정했다 — 서명·`iss`·`aud`·`exp` 를 검증한다. 서명은 출처를 보증할 뿐 내용을 보증하지 않으므로(ADR 0161)
claim 내용의 책임은 어차피 발급자에 있고, QUVI 쪽 allowlist 는 그 책임을 대신 지지 못한다. 반면 효과가 생기는 자리는 운영자가
이름을 적은 규칙뿐이라 모르는 claim 이 들어와도 권한이 열리지 않는다. 남는 것은 같은 사실(어느 claim 을 쓰나)을 규칙과 환경변수
두 곳에 적게 하는 비용과, 두 경로의 기본값이 반대라 생기는 사고다.

IdP 역할 연동은 `IDP` 출처의 역할 행만 갈아 끼우므로, IdP 역할 매핑 행이 없는 배포에서는 매 호출 연동이 아무것도 바꾸지 않는다.
Assignment Condition 도 걸리는 조건이 없으면 옮기지 않는다.

## 4. 함의 / Consequences

- **`mcp_server_forward.md`** I-A10 — `attribute-claims` 를 걷고, 프로토콜 claim 을 뺀 전부·매 호출 연동·발급자의 몫을 적는다.
- **배포 이관** — `QUVI_OIDC_ATTRIBUTE_CLAIMS`·`QUVI_OAUTH_TRUSTED_ISSUER_ATTRIBUTE_CLAIMS` 는 읽히지 않는다(남아 있어도 무해).
  - 웹 목록을 좁혀 두었던 배포는 그 밖의 claim 도 속성이 된다. 규칙이 그 이름을 적지 않았으면 효과가 없다.
  - MCP 목록을 비워 두었던 배포는 외부 token 으로 IdP 역할 연동과 범위 배정이 돌기 시작한다. IdP 역할 매핑 행이 있고 access token
    에 그 claim 이 없으면 그 IdP 역할이 거둬진다 — 발급자에서 access token 에도 같은 claim 을 싣는다.
- **운영 화면 Users → IdP 탭의 IdP 연동 가이드** — 설정 행을 걷고, 두 token 에 같은 claim 을 싣는 것과 규칙이 적는 claim 의 편집 권한을
  점검표로 둔다.

## Appendix

### Changelog
- **2026-10-24** — 신규 작성.
