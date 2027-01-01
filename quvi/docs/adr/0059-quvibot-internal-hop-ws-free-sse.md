# 0059. QuviBot 내부 홉(web_quvi↔quvi) WS-free 확장 — SSE+POST transport (배포 고정)

> Date: 2026-07-13
> 영향 도메인: web_transport(내부 홉 transport 변종), quvibot(§9 세션 채널 확장), quvi(신규 SSE transport
> controller + 3번째 Transport impl), web_quvi(upstream 커넥터 transport 추상화).
> 관계: **ADR 0043 확장/부분 번복** — 0043 §2/§3 이 명시적으로 유지한 "내부 web_quvi↔quvi 는 항상 WS"
> 전제를, 내부 홉도 WS 를 못 쓰는 배포에 한해 되살린 quvi 변경으로 뒤집는다.

## 1. 맥락 / Context

ADR 0043 은 QuviBot 웹 콘솔의 **바깥 홉(브라우저↔web_quvi)**만 SSE+POST 로 갈아끼우고, **내부 홉
(web_quvi↔quvi)은 "신뢰된 docker net 이라 WS 그대로"**로 두었다(0043 §3). 이 전제는 quvi 와 web_quvi 가
같은 호스트의 docker bridge(quvi-net)로 직접 통신하는 번들 배포에서 성립한다.

그러나 **quvi 가 독립 WAS 로 뜨고 web_quvi→quvi 호출이 고객사 WAS/리버스프록시 라우팅을 경유하는
배포**(뱅크 on-prem 등 — 내부 서비스 간 호출도 고객 인프라를 지나는 폐쇄망)에선, 고객사 앞단이 막는
HTTP Upgrade 가 **내부 홉에도 적용**된다. 이 경우 0043 의 SSE 배포로도 QuviBot 이 뜨지 않는다:
web_quvi 의 `QuviBotUpstreamConnector.connect()` 가 여전히 `ws://quvi:.../ws/quvi-bot` 로 WS 를 여는
순간 Upgrade 가 거부되어 실패한다.

문제: **WS 를 물리적으로 못 쓰는 배포에서 전 구간(브라우저 → quvi agent)이 WS-free 여야 한다.** nl2sql·
custom-report 는 HTTP 경로가 이미 있어 무관하지만, QuviBot 은 바깥 홉을 SSE 로 바꿔도 내부 홉이 WS 로
남아 여전히 막힌다.

## 2. 결정 / Decision

**transport 선택을 내부 홉까지 확장한다 — `app.quvibot.transport=sse` 는 이제 바깥·내부 두 홉 모두 SSE 를
의미한다.** quvi 와 wire protocol·agent 는 그대로 두되, quvi 에 **WS 와 병렬로 SSE transport 진입로**를 추가한다.

- **transport 선택 = 기존 `QUVIBOT_TRANSPORT` env(= `app.quvibot.transport`) 재사용.** 신규 knob 없음.
  quvi·web_quvi 가 같은 docker-compose·`.env` 를 공유하므로 quvi 서비스 블록에도 같은 env 를 전달해
  **한 값이 두 서비스를 동시에** 구동한다. 기본 `ws` — 기존 배포 무영향.

- **quvi 신규 = `tui/wire/SseHttpTransport`(3번째 `Transport` 구현) + `QuviBotSseTransportController`
  (`/sse/quvi-bot`).** `Transport` seam(`Session` 은 이 인터페이스만 의존 — transport 교체 시 Session 코드
  변경 0)이 이미 있어, **`Session`/`AgentExecutor`/`Renderer`/`Spinner`/`ProgressForwarder` 무변경**.
  SSE(server→client) + POST(client→server), `connId` 로 상관 — `QuviBotWebSocketHandler` shell 의 미러.

- **web_quvi = `QuviBotUpstream` 추상**으로 upstream 을 transport 무관화. `WsUpstream`(현행 WS) /
  `SseUpstream`(quvi `/sse/quvi-bot` 에 SSE GET + POST). 커넥터가 `app.quvibot.transport` 로 택일.

- **버린 접근:**
  - **`sse` 와 `sse-full` 두 값으로 분리**(바깥만 vs 양쪽) — 내부 홉만 WS 로 남기는 (sse-browser,
    ws-internal) 조합을 별도 config 로 두는 안. 조합·테스트 매트릭스만 늘고, 실 배포에서 "바깥 SSE 인데
    내부는 WS 로 지켜야 하는" 요구가 확인되지 않아 채택 안 함. `sse` = 전 구간 SSE 로 단일화.
  - **WS-over-HTTP 터널**(quvi WS 핸들러 무변경) — quvi `/ws/quvi-bot` 도달 자체가 HTTP Upgrade 를
    요구하는데 그게 막힌 상황이라 터널로 우회 불가.

## 3. 근거 / Why

- **왜 이제 quvi 변경이 정당한가 — 0043 의 전제가 이 배포에서 깨진다.** 0043 은 "내부 홉은 신뢰된
  docker net" 이라 WS 를 유지했다. 그 전제가 성립하지 않는(내부 홉도 고객 WAS 를 타는) 배포에서는,
  "quvi 무변경" 을 지키면 QuviBot 이 아예 불가능하다. 그래서 이 배포에 한해 quvi 에 SSE 진입로를 연다.

- **비용이 작다 — `Transport` seam 덕분.** quvi agent REPL 은 `send/receive/isOpen/close/awaitDrain`
  다섯 메서드의 `Transport` 뒤에 완전히 격리돼 있다(WS 결합은 `WebSocketTransport` 안에만). 따라서
  `SseHttpTransport` 하나 + 컨트롤러 shell 로 끝난다. 인터랙티브 up-channel(picker/confirm/text-input)은
  이미 blocking queue(`receive()` ↔ POST `enqueue`) 라 POST 구동에 그대로 맞는다.

- **인증 무변경.** 내부 홉은 기존대로 web_quvi 가 `Bearer <internal-key>` + `X-Quvi-User-Id`(+
  `X-Quvi-Target-Session`)로 붙는다. quvi 는 표준 Security 필터의 `ApiKeyAuthenticationStrategy` 가
  이를 검증 — WS handshake interceptor 와 등가. `/sse/quvi-bot/**` 은 `anyRequest().authenticated()` 로
  이미 보호되어 SecurityConfig 신규 규칙 불요.

## 4. 귀결 / Consequences

- **기존 `sse` 배포의 내부 홉이 WS→SSE 로 이관된다** — 의도된 동작(sse = 전 구간 WS-free). 내부 WS 를
  유지하려면 `ws` 를 쓴다.
- **frame invariant 재정합**(`web_transport.md` §4/§5):
  - **I4(발신측 절단) 생존** — `capJsonToFrame` 을 `SseHttpTransport.send` 에 유지(WS 와 동일 목표한도).
  - **I1(모든 홉 동일 버퍼 knob)·I2(char 측정)는 SSE 홉에 무의미** — SSE 엔 1009("message too big") 절벽도
    수신 버퍼도 없다. 유효 상한을 "가장 작은 홉의 WS 버퍼"로 보던 서사는 내부 홉이 SSE 면 성립하지 않는다.
- **SSE 실패 모드 = 프록시 버퍼링** — 내부 홉에 프록시가 있으면 `X-Accel-Buffering:no` 상당 처리 필요
  (quvi SSE 응답에 헤더 세팅). 상세는 `nginx.md` 영역.
- **끊김 감지** — SSE 엔 신뢰할 close 가 없어 heartbeat 를 liveness 로 겸한다(양 홉 대칭). quvi 컨트롤러의
  주기 probe 실패 → 내부 Session 종료 → orphan agent 취소. `quvibot.md` I4 channel-agnostic 은 그대로 성립.

## 5. 관련 문서

- 바깥 홉 SSE 결정(선행): `0043-quvibot-browser-transport-sse-fallback.md`
- frame/절단 서사: `0017-websocket-frame-limit-and-sender-truncation.md`
- transport 비대칭·invariant: `../spec/web_transport.md` §5
