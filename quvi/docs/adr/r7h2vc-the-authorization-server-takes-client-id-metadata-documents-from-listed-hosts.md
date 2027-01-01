# r7h2vc. QUVI 자체 authorization server 는 허용 호스트를 정한 배포에서 Client ID Metadata Document 를 받는다 — Decision Record

> Date: 2026-10-22
> 영향 도메인: mcp_server_forward(§8b I-A2)
> 관계: [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) 의 "CIMD 는 받지 않는다"를 **부분 대체**한다 — DCR 은 그대로이고 CIMD 는 설정으로 더한다. 이슈 #2277.

## 1. 맥락 / Context

m8qx2c 는 client 등록을 DCR 하나로 했다. 이유는 CIMD 가 authorization server 를 client 의 HTTPS 주소로 내보내야 해서 밖으로 나가는 길이 막힌 배포에서 서지 않는다는 것이었다.

그 뒤 MCP 인가 명세가 움직였다. 배포된 명세(2025-11-25)는 authorization server 와 client 가 CIMD 를 **SHOULD** 지원하고 DCR 은 **MAY**(이전 명세 호환용)로 두며, draft 는 DCR 을 deprecated 로 적는다. client 의 등록 우선순위도 사전 등록 → CIMD → DCR 이다. QUVI 자체 authorization server 는 외부 발급자를 설정하지 않은 배포에서 쓰이고(주력 고객은 자기 IdP 를 쓰지만 그렇지 않은 배포가 남는다), 그 배포의 MCP client 는 CIMD 를 먼저 시도한다.

## 2. 결정 / Decision

1. **CIMD 를 받는다. 단 `quvi.oauth.cimd.trusted-hosts` 에 적은 호스트의 문서만 읽고, 비우면 꺼져 있다(기본).** 에어갭 배포는 건드리지 않고 DCR 로 선다. 허용 목록은 정확한 호스트 또는 `*.example.com` 이다.
2. **문서는 좁게 받는다.** client_id 는 path 가 있는 `https://` 주소(userinfo·fragment·dot segment 없음)이고 문서의 `client_id` 가 그 주소와 정확히 같아야 한다. 공개 client 의 문서만 — `client_secret*` 가 있거나 `token_endpoint_auth_method` 가 `none` 이 아니면 거절. `redirect_uris` 는 비어 있지 않고 모두 받을 수 있는 주소여야 한다(최대 10). 크기 상한과 짧은 캐시(5분)를 둔다.
3. **리다이렉트는 따라가지 않고, 조회는 egress transport 를 지난다**(사내 CA·proxy 설정). 허용 호스트 밖의 주소는 가져가지 않는다.
4. **metadata 는 지원할 때만 `client_id_metadata_document_supported: true` 를 알린다.** DCR 의 `registration_endpoint` 는 그대로 둔다.
5. client 로 선 뒤의 경로(동의 화면·code·token·refresh)는 DCR client 와 같다. 동의 화면은 `redirect_uri` 를 그대로 보여 준다.

### 버린 접근

- **아무 HTTPS 주소나 읽는다(open mode).** 인가 서버가 사용자가 정한 URL 을 가져가는 SSRF 가 된다. egress transport 에는 주소 방어(사설·loopback 거절)가 없고, DNS 가 조회와 연결 사이에 바뀌는 문제도 JDK `HttpClient` 로는 막지 못한다. 필요하면 별도 결정으로 사설 주소 방어와 함께 더한다.
- **DCR 을 걷는다.** 에어갭 배포와 CIMD 를 아직 모르는 client 가 서지 못한다.

## 3. 근거 / Why

명세가 가는 방향이고, 허용 호스트 목록은 SSRF 를 열지 않으면서 클라이언트를 아는 만큼만 받는 가장 좁은 시작점이다. 꺼진 채로 배포되므로 기존 배포의 동작이 바뀌지 않는다.

## 4. 함의 / Consequences

- 켜는 배포는 허용할 호스트(예: client 를 호스팅하는 도메인)를 적어야 한다 — 임의의 MCP client 앱을 받으려면 그 앱이 문서를 호스팅하는 호스트를 알아야 한다.
- 동의 화면의 `client_name` 은 문서가 정한 값이다. 호스트를 믿는 것이지 이름을 믿는 것이 아니며, 이름 옆의 `redirect_uri` 가 마지막 단서다.

## 5. 의도된 비대칭 / 예외

- CIMD client 도 DCR client 처럼 공개 client 라 token 요청에서 비밀을 보이지 않는다. 앞단 proxy client(I-A8)만 비밀을 쓴다.

## Appendix

### 미결

- `localhost` 를 `redirect_uris` 에 적은 문서는 같은 PC 의 다른 프로세스가 그 client 를 사칭할 수 있다(CIMD 가 막지 못한다). 동의 화면에 경고를 더할지.
- 문서 캐시를 응답의 HTTP 캐시 헤더에 맞출지(지금은 고정 5분).
- 허용 호스트 없이 열어 두는 open mode — 사설 주소 방어와 함께 별도 결정.
