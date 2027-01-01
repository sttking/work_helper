# q7m3xk. 앞단 proxy 는 두 번째 resource 이고, 사람은 introspection 으로만 안다 — Decision Record

> Date: 2026-10-21
> 영향 도메인: mcp_server_forward(§8b) · mcp_fuse · config_binding · secret_at_rest
> 관계: [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) 가 정한 authorization server 에 **더한다** — 신원은 여전히 사람이 동의한 token 이고, 등록은 여전히 Dynamic Client Registration 이다(결정 3 은 그 옆의 한 예외다). 이슈 #2243.

## 1. 맥락 / Context

비즈니스 솔루션이 MCP 로 전환할 때 솔루션의 실행 MCP 옆에 QUVI 데이터 표면을 붙이려는 요구가 있고, 그 둘을 오케스트레이터에 하나로 보이게 하는 별도 서버(mcp-fuse, `mcp_fuse.md`)가 나온다. 이 서버는 표준 resource server 다 — 호출자의 token 은 **그 서버 자신을 audience 로 한 것**이어야 하고, 받은 token 은 introspection(RFC 7662)으로 확인해 사람을 정한 뒤 더 쓰지 않는다. 뒷단 backend 는 그 서버가 사람마다 따로 받은 token 으로 부른다(passthrough 없음).

로그인 대상이 QUVI 의 authorization server 이면 QUVI 에 없는 것이 둘이다. (1) `isKnownResource` 는 QUVI 자신의 주소(배포·표면)만 받아 그 밖의 `resource` 는 `invalid_target` 이다. (2) token 이 불투명 서명 값이라 introspection 말고는 확인 수단이 없는데 그 끝점이 없다. 그리고 introspection 을 부를 client 에게는 비밀이 있어야 하는데, QUVI 의 client 는 비밀 없는 공개 client(DCR)뿐이다.

이 서버는 오픈소스로 나가 고객사 환경마다 다르게 배포된다. 그래서 QUVI 가 어떤 배포 도구나 비밀 배달 흐름을 안다고 가정하지 않는다.

## 2. 결정 / Decision

1. **앞단 proxy 의 주소를 resource 로 받는다.** `quvi.oauth.front-resource.{url, name, client-id, client-secret-hash}` — 환경변수 넷이고 배포당 하나다. 비우면 꺼져 있고 지금과 같다. 인가 요청·code 교환·refresh 가 이 주소의 `resource` 를 받고 token 의 audience 는 그 값이 된다. 동의 화면은 "이 권한은 <name> 에 내줍니다" 로 누구에게 내주는 token 인지 보인다.
2. **그 audience 의 token 은 QUVI 의 어떤 MCP 표면에서도 통과하지 않는다.** `verifyAccess(token, surface)` 가 표면마다 `acceptsResource` 를 재므로 지켜지고, 회귀 테스트로 모든 표면에 대해 잠근다. 이 주소가 QUVI 자신의 주소(배포·표면·BOT 옛 별칭)와 같으면 그 token 이 표면에 서 버리므로 **켜지지 않는다**(경고).
3. **그 proxy 의 client 를 설정으로 미리 등록한다.** 비밀이 있는 client 하나다 — DCR 로 비밀을 발급하려면 저장소가 필요해 "client id 는 저장하지 않는다"(m8qx2c)와 부딪힌다. 이 client 의 redirect_uri 는 `<url>/connect/identify` 하나로 고정이고, **자기 resource 의 token 만** 받을 수 있다(QUVI 표면을 직접 요청하면 `invalid_target`). token 끝점에서 비밀을 보여야 하고(`client_secret_post`·`client_secret_basic`), 보이지 않으면 `invalid_client` 다. 나머지 client 는 지금처럼 비밀이 없다.
4. **비밀은 SHA-256 으로 받는다.** 설정에는 비밀 원문이 아니라 그 해시(16진수 64자)를 두고, 들어온 비밀을 같은 해시로 만들어 상수 시간으로 견준다. 무작위로 만든 비밀이라 느린 해시는 막을 공격이 없고, 복구가 필요 없는 일치 확인 비밀은 암호화가 아니라 단방향 해시로 다루기로 이미 정했다(`secret_at_rest.md`, 발급 API key). 원문을 해시 자리에 넣은 것 같은 모양 오류는 인증이 조용히 실패하는 대신 기동 로그의 경고와 함께 꺼진다.
5. **token 확인 끝점 `POST /oauth/introspect`(RFC 7662).** client 인증이 필수이고 그 proxy 의 client 만 통과한다. **자기 resource 를 audience 로 한 access token 만** `active: true` 로 답하고(`sub`·`iss`·`aud`·`exp`), 남의 audience 의 token·QUVI 표면의 token·모르는 값은 `active: false` 다 — 사람을 알아내는 조회 창구가 되지 않는다. 권한이 거둬졌거나 사람이 지워졌으면 `verifyAccess` 의 401 조건과 같게 `active: false` 다. 권한 속성은 싣지 않는다. 켜지 않은 배포에서는 누가 와도 인증이 실패하고 metadata 에도 광고하지 않는다. web_quvi 의 투명 프록시가 이 끝점과 `client_secret_basic` 의 `Authorization` 을 잇는다.

### 버린 접근

- **추가 resource 를 목록으로 받는다.** 환경변수 하나로 목록 항목을 표현할 수 없고, 비밀이 있는 client 가 resource 와 한 몸이라 따로 두면 어긋난다.
- **DCR 로 비밀을 발급해 저장한다.** 저장소가 새로 필요하고 m8qx2c 의 "client id 는 저장하지 않는다" 와 부딪힌다.
- **비밀을 파일 경로나 원문으로 받는다.** 특정 배달 흐름을 가정한 선택이다. QUVI 는 비밀을 환경변수로 받아 왔고(`QUVI_AT_REST_KEY`), 원문을 두면 설정이 새는 순간 비밀이 샌다.
- **그 audience 의 token 을 QUVI 표면에도 통하게 한다.** 앞단 proxy 의 token 이 QUVI 를 직접 여는 열쇠가 되어 passthrough 금지를 뒤로 돌아 깬다.
- **느린 해시(PBKDF2)로 받는다.** 사람이 정하는 비밀이 아니라 무작위 비밀이라 얻는 것이 없다. 비밀은 임의로 만들라고 문서에 적는다.

## 3. 근거 / Why

QUVI 는 앞단 proxy 가 무엇인지 모른다(`mcp_fuse.md` I8) — 주소와 client 와 비밀이라는 세 값이 전부이고, 그것을 resource server 로 받는 일은 표준(RFC 8707·7662)이 이미 정한 모양이다. 그 audience 를 QUVI 표면과 갈라 두는 것이 이 결정의 불변식이다. 한 사람의 동의가 한 resource 로 갇혀야 QUVI 의 token 과 앞단의 token 이 서로의 열쇠가 되지 않는다.

## 4. 함의 / Consequences

- **`mcp_server_forward.md`** §8b — I-A8(앞단 resource)·I-A9(introspection). I-A2 의 "DCR 하나" 에 미리 등록한 client 하나가 더해진다.
- **`mcp_fuse.md`** — audience 와 token 확인 수단의 열린 질문이 이 결정으로 풀린다.
- **배포** — `docker-compose.yml` [MCP] 절과 `.env.example` 에 환경변수 넷. 비밀 생성·해시 방법을 적었다.
- **web_quvi** — `/oauth/introspect` 가 투명 프록시 경로 목록에 든다(보안 설정의 CSRF·인증 예외가 같은 목록을 쓴다).

## 5. 의도된 비대칭 / 예외

- **비밀이 있는 client 는 이 하나뿐이고 나머지는 공개 client 다.** AS 가 두 종류를 안다.
- **배포당 앞단 proxy 하나다.** 환경변수로 평평하게 두기 위한 것이다.
- **공개 client 도 이 resource 를 요청할 수 있다.** RFC 8707 이 막지 않고 동의 화면이 이름을 보이며, 그 token 은 그 proxy 만 확인할 수 있다.

## Appendix

### 미결

- 배포에 앞단 proxy 가 여럿 필요해지면 설정 모양(목록 또는 번호 붙인 키).
- 비밀을 바꿀 때 옛 해시와 새 해시를 함께 받는 전환 기간.
- 실제 mcp-fuse 와 붙여 본 확인은 하지 않았다. introspection 응답 모양과 client 인증 방식(`post`/`basic` 둘 다 받는다)은 규격과 mcp-fuse 계약 문서만 대조했다.

### Changelog
- **2026-10-21** — 신규 작성.
