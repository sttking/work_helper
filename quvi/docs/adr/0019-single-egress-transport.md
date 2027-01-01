# 0019. 단일 egress transport — outbound HTTP 통일 + TLS 신뢰 수렴

> Date: 2026-06-15
> 영향 도메인: outbound HTTP·TLS (quvi egress). [[0018-langqv-dissolution-into-quvi]] 의 후속(흡수가 올라탄 자리). TLS 파편화 트랙 B 를 닫는다.

## 1. 맥락 / Context

langqv 흡수([[0018-langqv-dissolution-into-quvi]]) 직후, quvi 의 outbound HTTP 는 여전히 갈라져 있었다:

- **reactor-netty / WebClient**: `CustomApiService`(SQL Proxy), `HttpMcpToolClient`(MCP), `OAuthTokenClient`(MCP OAuth)
- **java.net.http**: `EngineHttpClient`(quvi↔engine), `LLMHttpClient`(흡수된 langqv, 모든 LLM provider)

핵심 통증은 **고객사 사내 CA·self-signed 엔드포인트의 TLS 검증 skip 이 스택마다 따로 꽂혀야 한다**는 것 — quvi(reactor-netty)와 langqv(java.net.http)가 다른 TLS 스택이라 한쪽 skip 이 다른 쪽에 안 닿고, 플래그도 둘(`CUSTOM_API_INSECURE_TLS` + `LANGQV_INSECURE_TLS`)로 쪼개졌다(트랙 A). 트랙 B 는 이 파편화를 root 에서 없애려면 **outbound 를 하나의 egress transport 로 통일**해 egress 정책(TLS trust·timeout·proxy·관측)을 한 곳에 모아야 한다고 적었고, 그 통일이 올라탈 자리를 langqv 흡수로 지목했다.

## 2. 결정 / Decision

**quvi-side outbound 를 단일 java.net.http 기반 egress transport 로 통일하고, TLS 신뢰를 한 정책 지점으로 수렴한다.**

- **`EgressTls`** (`com.daquv.quvi.client.egress`) — 단일 trust 정책. 검증 skip 여부를 **단일 플래그 `EGRESS_INSECURE_TLS`** 로 결정하고, trust-all `SSLContext` 구현을 *한 벌만* 보유. quvi-side 와 흡수된 langqv 가 모두 이걸 통해 trust 를 구성 → 두 갈래 플래그가 하나로 합쳐진다.
- **`EgressHttpClient`** (`com.daquv.quvi.client.egress`) — quvi-side outbound 의 단일 transport(Spring bean, java.net.http, `EgressTls` 적용). connect timeout 은 client 단위, read timeout 은 호출별.
- **스택 선택 = java.net.http (option A).** 버린 접근 = reactor-netty/WebClient 로 통일(option B). 근거 §3.

이번에 적용(core):
- `CustomApiService`(SQL Proxy) → `EgressHttpClient` 로 이전(WebClient 제거). SQL Proxy 의 TLS skip 이 단일 플래그로.
- langqv `LLMHttpClient.buildClient` → `EgressTls` 사용(자체 trust-all 중복 제거). `VLLMClient.insecureTlsEnabled()` → `EgressTls.insecureEnabled()`(`LANGQV_INSECURE_TLS` → `EGRESS_INSECURE_TLS`). 내부망 provider(vLLM/gateway/vertex-endpoint)만 skip, 클라우드 공인 CA provider 는 계속 검증.

## 3. 근거 / Why

**왜 java.net.http(option A) 인가:**
- **비동기 의미 변화 0.** 통일 대상 quvi-side 소비자(`CustomApiService`/`HttpMcpToolClient`/`OAuthTokenClient`)가 *이미 전부 `WebClient.block()`* — 동기 호출이다(`.block()` 은 reactor-netty event-loop 스레드에서 호출 시 예외라, 동작한다는 사실이 worker 스레드 실행임을 증명). 즉 sync-WebClient → sync-java.net.http 로 의미 동일.
- **이미 java.net.http 가 다수.** `LLMHttpClient`(모든 LLM)·`EngineHttpClient` 가 java.net.http. 통일 비용이 작은 쪽으로 모으는 게 자연스럽다.
- **단일 SSLContext/플래그 수렴**이 java.net.http 한 곳에서 깔끔하다. 그리고 lifecycle 주인(Spring bean)이 생겨 `LLMHttpClient.SHARED_CLIENTS` static-map hack 을 은퇴시킬 경로가 열린다(Phase C).
- **진짜 reactive 가 필요한 유일 경로(LLM SSE 스트리밍)는 이미 java.net.http**(`LLMHttpClient.postStream`)라 그대로 둔다.

**왜 option B(WebClient 로 통일)가 아닌가:** langqv 의 SSE accumulator 3종을 reactive stream 으로 재작성해야 하는데, 그건 [[0018-langqv-dissolution-into-quvi]] 가 "이동만, 재작성 금지"로 보존하기로 한 provider IP 를 건드린다. 이득 없이 위험만 크다.

## 4. 함의 / Consequences

- **트랙 B 닫힘** — 고객-경계 TLS skip 이 단일 `SSLContext` 구현 + 단일 플래그(`EGRESS_INSECURE_TLS`)로 수렴. main/dev 에서 `CUSTOM_API_INSECURE_TLS`(quvi)·`LANGQV_INSECURE_TLS`(langqv) 두 갈래는 `EGRESS_INSECURE_TLS` 하나로 대체된다.
- **`docs/deployment.md`** — egress 검증 skip env `EGRESS_INSECURE_TLS` + hostname 확실 비활성화 JVM 인자 `-Djdk.internal.httpclient.disableHostnameVerification=true`(java.net.http 한계, `EgressTls` javadoc) 정착. (잔여 caveat 가 여기로.)
- **`docs/spec/egress_transport.md`** — egress TLS 신뢰 invariant 의 spec home(신설, 2026-06-18): 단일
  transport/단일 플래그 수렴, insecure-tls 의 의미·범위(내부망 provider 한정), 스택별 hostname 검증 차이.
  `custom_api.md` 는 SQL Proxy 가 `EgressHttpClient` 경유임을 cross-ref 만. (트랙 A 의 닫음 정착처
  — 작성 당시 지목한 custom_api.md 대신 egress 전역 spec 으로, 통일로 TLS 가 custom-api 한정이 아니게 됐으므로.)
- **v3.0 분리** — 배포 버전(`release/v3.0`)은 흡수/통일 대상 아님. v3.0 은 트랙 A 의 두 플래그 그대로. 이 ADR 은 main/dev 한정.
- **MCP/OAuth 이전 완료(inc-2):** `HttpMcpToolClient`·`OAuthTokenClient`·`OAuthDiscoveryService` 가 모두
  `EgressHttpClient` 로 이전됨(MCP 는 status/세션 헤더가 필요해 `postRaw` → raw `HttpResponse`) → **reactor-netty
  WebClient 가 outbound 에서 완전히 제거**. (`GlobalExceptionHandler` 의 `WebClientResponseException` 핸들러는
  이제 dead 지만 무해해 잔류 — 후속 정리 후보.)
- **EngineHttpClient 는 의도적으로 분리 유지(§5)** — quvi↔engine 은 내부 east-west(docker net)라 *egress*(외부/
  고객 향)가 아니고, 202-accept·reachability check 같은 bespoke 요구가 있어 자체 java.net.http 클라이언트로 둔다.
- **`SHARED_CLIENTS` 은퇴 완료(Phase C5):** 정적 맵을 Spring `@Component LlmHttpTransport`(키 `(version,
  connectTimeout, insecureTls)` 풀, `EgressTls` 공유)로 승격 — LLM 모듈의 마지막 비-Spring 정적 잔재 제거.
  `LlmClient` 가 transport 를 보유(`getTransport()`)하고 rebind(`bindForCall`·`GatewayBoundLlmClient.bind`·
  gateway 라우팅 integration 의 bind)가 재사용해 노드 베이스(`AbstractSingleLlmNode`/`AbstractToolCallingNode`) 시그니처
  무변경. 생성 root(`NodeLlmConfigFactory.resolveNodeLlmClient` + `PipelineStepResolver`·`LlmCommand`)만 bean
  주입. **임베딩 서브시스템은 死코드라 제거**(`LlmClient.embed()`·`EmbeddingRequestRouter`·`*EmbeddingRequest`·
  `EmbeddingConfig` 삭제) — 호출처 0였고, 유일 사용처였던 무거운 `google-cloud-vertexai` SDK 의존도 pom 에서
  드롭. (Gemini=`google-genai`, Vertex=`google-auth`+HTTP, 임베딩=레거시 vertexai 라 셋이 갈렸음.)

## 5. 의도된 비대칭

- **LLM SSE 스트리밍(`LLMHttpClient.postStream`)은 자체 java.net.http 스트리밍을 유지**하고 `EgressHttpClient`(blocking send)로 합치지 않는다 — 스트리밍은 blocking helper 와 모양이 달라서다. 둘 다 java.net.http + 동일 `EgressTls` 정책이라 *TLS 는 수렴*하되 *호출 helper 는 분리*된 의도된 비대칭.
- core 단계에서 quvi-side 중 `CustomApiService` 만 먼저 이전하고 MCP/OAuth 는 inc-2 로 뒤에 이전한 것은
  *TLS 수렴 우선*(customer-경계) 의 의도된 단계 분리.
- **`EgressHttpClient`(외부/고객 egress) vs `EngineHttpClient`(내부 east-west)는 의도된 분리다** — 둘 다
  java.net.http 지만, egress 는 고객사 TLS 정책(`EgressTls`)을 지는 외부 향이고 engine 은 신뢰된 내부 모듈
  호출(TLS skip 무관, 202/reachability bespoke)이라 한 bean 으로 합치지 않는다. "single egress transport"의
  *egress* 는 외부 향만 가리킨다.

## Appendix

### Changelog
- **2026-06-15** — 신규 작성. 스택 선택 java.net.http(option A) 확정 + core 적용(EgressTls/EgressHttpClient, CustomApiService 이전, langqv 수렴). 트랙 B 의 닫음 출처. 잔여(MCP/OAuth/engine bean 이전, SHARED_CLIENTS 은퇴)는 본문 §4.
- **2026-06-18** — §4 spec 정착처를 `custom_api.md` → 신설 `docs/spec/egress_transport.md` 로 변경(TLS 가 통일로 egress 전역 관심사가 됐으므로). 트랙 A·B 함께 닫힘(spec `egress_transport` 로 정착). Status 헤더를 `실행 진행 중` → `실행 완료` 로 정정 — inc-2(MCP/OAuth)·Phase C5(`SHARED_CLIENTS` 은퇴)가 §4 본문엔 완료로 기록됐으나 헤더가 stale 했던 것을 코드 대조 후 동기화(engine 은 §5 의도적 분리라 잔여 아님).
- **2026-10-28** — 플래그의 *입구*를 yml 하나로 통일. `EgressTls` 가 `System.getenv` 로 `EGRESS_INSECURE_TLS` 를 직접 읽던 것을 `app.egress.insecure-tls: ${EGRESS_INSECURE_TLS:false}` (yml, L2) 로 옮기고 `EgressTlsConfig` 가 기동 시 한 번 `EgressTls` 에 싣는다. 이유: env 를 줄 수 없는 WAR 배포에서 v3.0 의 SQL Proxy(yml)와 LLM(env)이 서로 다른 입구를 읽어 한쪽만 풀렸다(PR #2516). env 이름은 그대로라 compose·`.env` 는 무변경. `entrypoint.sh` 의 env 판독만 JVM 기동 전 결정이라 남는다. 잠금: `EgressTlsSingleEntryTest`(yml 값 바인딩)·`script/check_env_entry.py`(repo 체크아웃에서 도는 PR check, 프로덕션 코드의 `System.getenv` = 0, compose 가 넘기는 env 는 전부 yml `${ENV}` 선언).
