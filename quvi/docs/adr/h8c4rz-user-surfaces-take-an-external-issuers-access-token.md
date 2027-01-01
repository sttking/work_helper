# h8c4rz. 사용자 표면은 신뢰하는 외부 발급자의 access token 을 받는다 — Decision Record

⚠️ **Partially superseded by ADR [m2v6qd](m2v6qd-external-token-claims-set-roles-through-the-idp-role-mapping.md)** (2026-10-21) — 결정 4(1차는 사용자 표면에서만 받는다)와 결정 6(속성): 운영자 표면도 받고, `attribute-claims` 를 고른 배포는 매 호출 그 속성으로 IdP 역할 매핑과 범위 배정을 돌린다.

⚠️ **Partially superseded by ADR [a50gad](a50gad-every-non-protocol-claim-is-a-request-attribute.md)** (2026-10-24) — 결정 6 의 "고른 claim 만, 비우면 속성이 없다": 프로토콜 claim 을 뺀 전부가 속성이고 고르는 설정은 없다.

⚠️ **Partially superseded by ADR [rfgnfe](rfgnfe-external-issuer-signature-algorithms-are-an-allow-list-bound-to-the-key.md)** (2026-11-26) — §2 결정 2 의 "알고리즘은 `RS256` 하나로 고정"과 Appendix 미결의 알고리즘 항목: 배포가 허용 목록(`RS256`·`ES256`·`EdDSA`, 기본 `RS256`)을 고르고 키의 종류가 알고리즘을 정한다. 헤더가 알고리즘을 고르지 못한다는 것, 결정 2 의 나머지(시간·typ·kid·2048 비트)는 유효하다.

> Date: 2026-10-21
> 영향 도메인: mcp_server_forward(§8·§8b) · auth_and_roles · config_binding
> 관계: [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) 의 버린 접근 "고객사 IdP 가 낸 token 을 직접 받기"를 **되돌린다** — 그 ADR 이 "고객사가 요구하면 그때 더한다"고 적어 둔 그때다. 신원은 여전히 사람이 동의한 token 의 모양(사람이 로그인해 client 에 내준 access token)이고, QUVI 자체 인가 서버는 IdP 없는 배포를 위해 그대로 남는다. [q7m3xk](q7m3xk-a-front-proxy-is-a-second-resource-and-learns-who-by-introspection.md)(앞단 proxy 를 QUVI 의 인가 서버 아래 두는 안)는 IdP 가 있는 배포에서는 쓰이지 않는다. 이슈 #2269.

## 1. 맥락 / Context

QUVI 의 고객은 자기 사용자를 이미 IdP 에 두고 있다. MCP 로 전환하는 솔루션사에게 인증은 가장 큰 고민이고, QUVI 가 따로 로그인·동의·사용자 동기화를 요구하면 고객 개발팀이 QUVI 하나를 위해 인증을 새로 설계해야 한다(#2269). 그림은 이렇다 — 신원의 주인은 고객 IdP 이고, 그 앞에서 MCP client 에게 인가 서버의 얼굴을 보이는 표준 서버(Keycloak 등)가 있고, QUVI 와 고객의 action MCP 는 둘 다 그 발급자의 token 을 받는 **resource server** 다.

QUVI 자체 인가 서버는 이 그림에서 문제가 둘이다. (1) 속성이 동의 시점에 token 에 고정돼(I-A4) 고객 IdP 에서 바뀌어도 재동의 전까지 옛 값이다. (2) 고객의 action MCP 가 QUVI 가 낸 불투명 token 을 검증할 수 없다.

control-plane 이 Keycloak 을 올렸고(`adr/x7kc2m`), action MCP 쪽(q-play gateway, q-play#1331)은 외부 발급자 token 을 설정으로 받는다. QUVI 도 같은 realm 의 token 을 **같은 규칙으로** 받아야 realm 하나로 두 resource server 를 맞춘다.

## 2. 결정 / Decision

1. **설정으로 신뢰하는 외부 발급자 하나를 둔다.** `quvi.oauth.trusted-issuer.url`(비우면 꺼져 있고 지금과 같다)·`jwks-url`(비우면 `<url>/.well-known/openid-configuration` 의 `jwks_uri` — 그 metadata 의 `issuer` 가 설정과 같을 때만)·`user-claim`·`provision`·`attribute-claims`. 환경변수 `QUVI_OAUTH_TRUSTED_ISSUER_*`.
2. **검증은 좁다.** 알고리즘은 `RS256` 하나로 고정이다 — 헤더가 고르지 못하므로 `none`·`HS256` 혼동이 구조상 없다. `iss`·`aud`·`exp`·`iat` 필수(시계 오차 60초). access token 이 아닌 것은 거절한다 — **헤더 `typ=at+jwt`(RFC 9068) 이거나 claim `typ=Bearer`(Keycloak) 일 때만 받는다**(둘 다 없으면 ID token 일 수 있어 거절, claim `typ` 이 있는데 `Bearer` 가 아니면 ID·refresh·offline 이라 헤더와 무관하게 거절). 헤더 `typ` 은 `JWT`·`at+jwt` 만 받는다. 키는 `kid` 로 고르고 2048 비트 미만의 RSA 키는 쓰지 않는다.
3. **audience 는 표면마다 그 표면의 주소다**(`<QUVI_PUBLIC_BASE_URL>/mcp/nl2sql` 처럼). 배포 주소나 다른 표면의 주소는 받지 않는다 — `/mcp/nl2sql` 용 token 이 `/mcp/report` 를 열지 못한다.
4. **1차에서는 사용자 표면(NL2SQL·REPORT)에서만 받는다.** 운영자 표면(BOT·ALCHEMIST)은 외부 token 을 받지 않는다 — 운영 역할을 IdP claim 으로 줄지는 정하지 않았다(I8: IdP 매핑은 System Admin·Access Admin 을 주지 못한다).
5. **사람은 claim 하나로 정한다**(`user-claim`, 기본 `email`). `email` 이면 `email_verified=true` 를 요구한다 — Keycloak 의 `sub` 는 UUID 라 사내 사용자 키로 쓸 수 없고 `sub` 를 쓰는 고객은 설정으로 고른다. **I-D3(등록된 사용자만)을 이 경로에서도 지킨다**: claim 값에 맞는 사용자가 QUVI 에 없으면 거절하고, `provision=true` 인 배포에서만 처음 쓰는 순간 만든다(`ensureFederatedUser` — 비밀번호 없이, 있는 행은 건드리지 않는다).
6. **권한 속성은 매 호출 token claim 에서 읽는다**(`attribute-claims` 로 고른 claim → Request Attribute). 동의 시점에 고정되던 I-A4 가 이 경로에는 걸리지 않는다. 비우면 속성이 없고, 속성에 기대는 접근 규칙은 그때 거부된다(엔진 GRANT 가 최종 집행이라 새지 않는다).
7. **QUVI 자체 token(`qvo.`)과 공존한다.** chat 의 Orchestrator 가 쓰는 first-party token 은 그대로이고, 인증 전략이 형식(`qvo.` 접두어 대 JWT)으로 구분한다. 외부 발급자를 설정하지 않은 배포는 JWT 를 건드리지 않는다.
8. **protected resource metadata 는 사용자 표면에서 외부 발급자만 광고한다**(`authorization_servers`). 둘을 함께 광고하면 어떤 client 는 QUVI 자신을 골라 옛 로그인 경로로 간다. 운영자 표면은 지금처럼 QUVI 자신이다.
10. **protected resource metadata 는 요청할 scope 를 알린다**(`scopes_supported`). 이름은 표면의 `serverName`(`quvi-nl2sql`·`quvi-report`·`quvi`·`quvi-alchemist`)이고, realm 에 같은 이름의 client scope 를 두어 그 표면의 주소를 audience 로 싣는다. `scope` 로 audience 를 가르는 발급자(Keycloak)에서 client(mcp-fuse 등)는 이 값을 보고 요청한다(mcp-fuse backend 가이드: "list that scope in your protected resource metadata as `scopes_supported`"). 설정은 없다 — 이름은 규칙이다. 옛 별칭 `/mcp` 의 metadata 도 같은 길이다(외부 발급자를 설정한 배포에서 이 경로만 QUVI 자신을 가리키던 누락을 고쳤다).
9. **키 조회는 fail-closed 다.** JWKS 는 QUVI 의 egress transport(사내 CA·proxy 설정)로 읽고 10분 캐시한다. 모르는 `kid` 가 와도 30초 안에는 다시 읽지 않는다(아무 token 이나 보내 발급자를 두드리지 못하게). 키를 읽지 못해 캐시가 만료되면 모두 거절한다.

### 버린 접근

- **QUVI 가 계속 유일한 인가 서버다.** 고객 IdP 와의 연결이 로그인 시점의 pull 뿐이라 속성이 고정되고 비활성화가 전파되지 않으며, 고객 action MCP 가 QUVI token 을 검증할 수 없다.
- **발급자와 audience 를 단일 값으로 둔다.** 표면마다 audience 가 다르지 않으면 한 표면의 token 이 다른 표면을 연다.
- **운영자 표면도 함께 연다.** 운영 역할을 IdP claim 으로 주는 규칙이 정해지지 않았다.
- **JWT 를 직접 풀지 않고 라이브러리를 더한다.** RS256 하나의 검증은 JDK 만으로 충분하고, 알고리즘 선택 경로 자체가 없는 편이 혼동 공격에 안전하다.

## 3. 근거 / Why

QUVI 를 인가 서버에서 resource server 로 옮기면 신원·속성·수명의 주인이 고객 IdP 로 돌아가 "고객이 할 일이 OIDC 발급자 하나"가 된다. 좁은 검증(알고리즘 고정, audience 표면별, access token 만)은 새로 여는 인증 경로가 가질 수 있는 가장 흔한 사고 — 알고리즘 혼동, 다른 표면의 token 재사용, ID token 을 access token 으로 받는 것 — 를 구조로 막는다.

## 4. 함의 / Consequences

- **realm(발급자)이 지켜야 할 것**: QUVI 의 표면 주소를 `aud` 에 싣는다(Keycloak 이면 표면마다 client scope 와 audience mapper, `scope` 기반), `typ=Bearer`, `iat`·`exp`, `user-claim`(기본 `email` 과 `email_verified`), 속성으로 쓸 claim, JWKS 가 QUVI 에서 닿을 것. q-play 의 `gateway/docs/cp_share/mcp-authorization.md` 가 정리한 realm 쪽 요구(Google 만 IdP, `trustEmail`, 사용자가 자기 `email` 을 못 고치게)를 따른다.
- **`mcp_server_forward.md`** §8b 에 I-A10, I-D1 에 외부 발급자 token 이 신원이 될 수 있음을 적는다. m8qx2c 의 해당 버린 접근에 부분 대체 표시를 단다.
- **배포**: `docker-compose.yml` [MCP] 절·`.env.example` 에 환경변수 다섯. 비우면 지금과 같다.
- **앞단 proxy(q7m3xk)**: IdP 가 있는 배포에서는 mcp-fuse 가 그 발급자에 introspect 하므로 QUVI 의 introspection 은 쓰이지 않는다.

## 5. 의도된 비대칭 / 예외

- **외부 token 은 사용자 표면에서만 받는다.** 운영자 표면은 QUVI 자체 token 이나 종전 2-layer 만 받는다.
- **발급자는 배포당 하나다.** 환경변수로 평평하게 두기 위한 것이고, 관리자·고객이 서로 다른 발급자이면 지금은 표현하지 못한다(#2269 의 발급자별 상한).
- **외부 token 의 사람은 QUVI 에 행이 있어야 한다**(또는 `provision`). "로컬 사용자 없음"이 아니다 — 소유자 키와 역할·Universe 배정을 위한 행은 남는다.

## Appendix

### 미결

- **사용자 키**: `userId` 로 쓸 claim 을 고르게 해 이관이 필요 없는 고객을 살렸지만, `sub` 가 `userId` 와 다른 고객의 기존 상태(세션·branch·memory)를 옮기는 계획은 없다.
- **운영자 표면**: 운영 역할을 IdP claim 으로 줄지, 줄 때 어떤 상한을 둘지.
- **발급자별 상한**: 발급자를 둘 이상 두고 발급자마다 허용 표면·역할 상한을 거는 설정(관리자 IdP 와 고객 IdP 가 갈리는 고객).
- **비활성화 전파**: 짧은 token 수명으로 늦게 반영될 뿐이다. 백채널 로그아웃·SCIM 은 정하지 않았다.
- **속성 공급**: 속성을 Keycloak 사용자 속성으로 동기화해 claim 에 싣는 안(b)을 전제로 했다. 그 동기화 작업은 이 ADR 의 범위 밖이다.
- **알고리즘**: `RS256` 만 받는다. `ES256` 등이 필요한 발급자가 있으면 그때 더한다.
- 실제 Keycloak realm 과 붙여 본 확인은 하지 않았다 — 테스트는 Keycloak 모양의 token(UUID `sub`, `typ=Bearer`, `azp`, 목록 `aud`)을 직접 만들어 쓴다.

### Changelog
- **2026-10-21** — 신규 작성.
- **2026-10-21** — 결정 10: protected resource metadata 에 `scopes_supported`(표면의 `serverName`)를 싣는다. 옛 별칭 `/mcp` 의 metadata 가 외부 발급자를 가리키지 않던 누락을 고친다.
- **2026-10-21** — access token 표지를 q-play gateway(q-play#1331)와 맞춘다: `typ` claim 이 없는 token 도 통과하던 것을, 헤더 `at+jwt` 또는 claim `Bearer` 가 있을 때만 받도록.
