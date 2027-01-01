# 0043. QuviBot 브라우저-facing transport — WS-적대 배포용 SSE+POST 대체 채널 (배포 고정)

> Date: 2026-07-07
> 영향 도메인: web_transport(브라우저-facing transport 변종), quvibot(§5 reattach 채널 확장), web_quvi(신규 SSE bridge controller). 내부 홉(web_quvi↔quvi) 무영향.

## 1. 맥락 / Context

QuviBot 웹 콘솔은 브라우저 ↔ web_quvi ↔ quvi 의 멀티홉 WebSocket 으로 동작한다
(`web_transport.md` §2, `quvibot.md` §1). 바깥 홉(브라우저↔web_quvi)은 고객사 앞단 웹서버/
리버스 프록시를 지나는데, **일부 고객사는 HTTP Upgrade(WebSocket)를 결단코 허용하지 않는다.**
전용 WS 포트를 L4 passthrough 로 여는 우회(이미 `app.websocket.public-base-url` knob 존재)
조차 "포트를 못 연다"로 거부되는 배포가 실재한다.

nl2sql·custom-report 는 HTTP 경로가 이미 있어 무관하지만, **QuviBot 은 WS 전용**이었다. QuviBot 은
long-running interactive REPL agent 라 mid-turn 으로 서버가 picker/confirm/text-input 을 *되묻고*
클라이언트가 cancel/switch-mode 를 *올려보내는* 진짜 양방향 채널이다(`ClientToServer` sealed 8종
= Auth/Input/PickerResult/ConfirmResponse/TextInputResult/Cancel/Disconnect/SwitchMode). 단방향
push 로는 이 왕복이 안 실린다.

문제: **WS 를 물리적으로 못 쓰는 배포에서도 QuviBot 이 동작해야 한다.** 단, 이는 소수 배포의
제약이고 대다수 고객은 WS 를 허용하므로, 전면 SSE 전환이 아니라 **배포별로 transport 를 고르는**
구조여야 한다.

## 2. 결정 / Decision

**QuviBot 의 브라우저-facing 홉을 배포 고정 설정으로 WS 또는 SSE+POST 중 하나로 고른다.**
내부 홉(web_quvi↔quvi)과 quvi 의 wire protocol·agent 는 건드리지 않는다.

- **transport 선택 = `app.quvibot.transport: ws|sse` (application.yml, 배포 고정).**
  기본 `ws` — 기존 배포 전부 무영향. WS-적대 고객만 `sse`. **fallback/auto-detect 아니다** —
  배포자가 서빙 시 한 번 고르는 값이지 런타임 negotiation 이 아니다. 환경변수 없이 yaml 값만으로
  전환 가능(`public-base-url` 과 동일 배선 — 템플릿 data-attribute → quvibot.js).

- **SSE+POST 양방향 shape (SSE 단독으론 불가):**
  - server→client: SSE 스트림(`text/event-stream`) — progress·picker_open·confirm_request·
    text_input_open·history_replay·session_info·최종 agent_response 등 `ServerToClient` 24종.
  - client→server: 별도 POST — Input·PickerResult·ConfirmResponse·TextInputResult·Cancel·
    Disconnect·SwitchMode. **`connId` 로 SSE 스트림과 상관**(POST 가 어느 스트림의 up-channel 인지).
  - connId 부트스트랩: SSE GET 이 열리면 서버가 connId 를 발급해 첫 이벤트로 내려주고, 그 다음부터
    클라이언트가 그 connId 로 POST 한다. 복원 replay 는 connId 이전에도 SSE 로 흘러내리므로 무관.

- **seam 위치 = web_quvi 브라우저-facing 어댑터 한 곳.** quvi 는 여전히 web_quvi 로부터 WS
  클라이언트를 받는다(0 변경). web_quvi 에 기존 `QuviBotProxyHandler`(browser-WS ⟷ 내부-WS)
  **옆에** SSE/POST ⟷ 내부-WS bridge 를 신규로 둔다. 내부 WS 클라이언트 셋업·인증 헤더
  (Bearer + X-Quvi-User-Id + X-Quvi-Target-Session)·attachment off-WS 스테이징 로직은 공유.

- **버린 접근:**
  - **전면 SSE 전환** — 대다수 배포가 WS 를 허용하고 WS 가 단일 소켓으로 더 단순하다. 소수 제약을
    위해 전부를 열등한 transport 로 내리는 건 부등호가 안 맞는다.
  - **전용 L4 포트만으로 해결**(`public-base-url`) — 이 고객은 포트도 안 열어준다. 그 knob 은
    유효한 별개 우회로 남고, 본 결정은 "포트조차 못 여는" 더 강한 제약을 위한 것.
  - **런타임 WS→SSE auto-fallback** — "이 답답한 고객만" 이라 배포 시점에 이미 아는 사실을
    매 접속 negotiation 으로 재발견할 이유가 없다. 배포 고정이 단순하고 관측 가능.

## 3. 근거 / Why

- **왜 quvi·wire 무변경이 성립하나 — WS-적대 홉이 바깥 홉 하나뿐.** Upgrade 를 막는 건 고객 앞단
  웹서버(브라우저↔web_quvi 구간)다. 내부 web_quvi↔quvi 는 신뢰된 docker net 이라 WS 그대로.
  따라서 SSE↔WS 변환을 web_quvi 한 곳에 가두면 quvi 는 여전히 WS 클라이언트(web_quvi)를 볼 뿐
  이라 `QuviBotWebSocketHandler`·`Session`·`Transport`·wire DTO 가 불변이다. `quvibot.md` I4
  (channel-agnostic agent — agent 는 자기 channel 을 모른다)도 자동 보존 — SSE 어휘가 agent 까지
  새면 I4 위반이지만, 변환이 web_quvi 어댑터에 갇혀 agent 는 아무것도 모른다.

- **왜 새 DTO 가 0 인가 — 추상화가 두 겹으로 유리.** (1) quvi wire 는 이미 완전 타입화된 sealed
  프로토콜이라 양방향 프레임(picker/confirm/text-input/cancel/switch)과 복원 프레임(history_replay/
  session_info/scope_info/branch_info)이 전부 존재 → SSE 가 이걸 재사용만 하고 안 건드린다.
  (2) web_quvi proxy 는 payload 를 DTO 로 파싱하지 않는 **opaque 투명 파이프**다(quvi→browser
  relay 는 verbatim, browser→quvi 는 `type==input` 일 때 attachment 만 peek). proxy 가 메시지를
  타입 분기했다면 SSE bridge 가 그 분기를 복제해야 했겠지만, 투명 파이프라서 "opaque text 를 SSE
  event 로 / POST body 를 내부 WS 로" 펌프만 하면 된다. 즉 **메시지 모델링 = 0, transport 배관만 신규.**

- **왜 SSE 에서 frame 안전(1MB/절단)이 유지되나.** `web_transport.md` I1/I2/I4 의 frame 상한과
  발신측 절단은 **내부 web_quvi↔quvi WS 홉에서 여전히 강제된다**(그 홉이 WS 로 남으므로). SSE 는
  1009("message too big") 절벽이 없는 대신 프록시 버퍼링이 실패 모드지만, 데이터를 WS 에 안 싣는
  I3 원칙(lazy fetch)이 payload 를 애초에 작게 유지하므로 SSE 프레이밍에도 그대로 이롭다.

- **왜 reattach/resume 이 SSE 에서 어렵지 않나.** 복원의 실체는 transport 가 아니라 quvi text_store
  에 영속된 상태다(`quvibot.md` §5 — QUVIBOT_SESSION 본문/카탈로그, node 경계 체크포인트 I9).
  transport 가 할 일은 (a) 접속 시 target sessionId 전달 — SSE GET 의 헤더/쿼리로 동일, (b) 복원
  history push — SSE 의 본질이 server→client push 라 `history_replay`/`session_info` 가 그대로
  흘러내린다. connection-owned 모델(§5)도 1:1 보존 — browser connId ⟷ web_quvi 내부 WS 1개 ⟷
  quvi connection 1개(WS 접속마다 내부 WS 하나 여는 현 구조의 거울). 그래서 reattach 는 base SSE
  배관(connId/heartbeat) 위에 "connId 발급 후에야 up-action" 순서 하나만 얹을 뿐이다.

## 4. 함의 / Consequences

- **`web_transport.md`** — 브라우저-facing transport 가 WS 단일에서 "WS 또는 SSE+POST 배포별
  택일"로 넓어진다. §5 에 의도된 비대칭(두 transport, 동일 wire payload, 프레이밍만 상이;
  frame 상한은 내부 WS 홉이 관장; SSE 의 실패 모드는 1009 대신 프록시 버퍼링)을 정착. 제목의
  "실시간 WS 채널"은 WS 를 기본형으로 유지하되 SSE 변종을 명시.

- **`quvibot.md` §5** — "reattach 복원은 현재 WS 진입(`/ws/quvi-bot`) 한정" 비대칭을 **WS·SSE 공통**
  으로 갱신. connection-owned 서술의 "reattach(WS 접속)"도 "WS 또는 SSE 접속"으로 일반화. reattach/
  resume 로직·영속 모델은 무변경(transport-independent).

- **web_quvi (구현)** — 신규 SSE bridge controller(`SseEmitter` @GetMapping + POST @PostMapping,
  `connId → 내부 WS` 맵). `QuviBotProxyHandler` 의 내부 WS 셋업·`resolveAttachments` 공유 추출.
  기존 WS proxy 는 무변경(기본 경로). 인증은 SSE 가 표준 Spring Security 요청이라 handshake
  interceptor 없이 session cookie + `@RequestParam session` 으로 단순화.

- **quvibot.js (구현)** — WS 와 동일 인터페이스(connect/send/onmessage) 뒤에 SSE(down)+POST(up)
  구현 추가, config data-attribute 로 택일. `dispatch(type)` 메시지 핸들러는 transport-무관이라
  그대로 재사용.

- **끊김 감지의 재구현(구현 유의점)** — WS 는 close 이벤트(`afterConnectionClosed`)로 내부 WS 를
  닫고 orphan agent 취소가 걸렸다(2026-06-11 회귀 가드). SSE 엔 신뢰할 close 가 없어 **heartbeat +
  클라 `POST /disconnect` + 서버측 reaper timeout** 으로 대체해야 한다. reaper 가 agent 를 죽여도
  history 는 node 경계 체크포인트(I9)로 영속돼 재접속 복원에 영향 없음(reaper ⊥ reattach).

- **`docs/deployment.md`** — `app.quvibot.transport` 배포 knob(기본 `ws`, WS-적대 배포만 `sse`).
  SSE 배포 시 앞단 프록시에서 해당 location 의 `proxy_buffering off`(또는 앱 `X-Accel-Buffering: no`)
  필요 — SSE 는 완결되지 않는 스트림이라 기본 버퍼링(on)에 걸리면 이벤트가 뭉텅이로 지연된다.

- **quvi = 0 변경** — 내부 홉 WS 유지. wire DTO·`Session`·`Transport`·agent 불변.

## 5. 의도된 비대칭 / 예외

- **브라우저-facing 홉만 transport 가 갈리고 내부 홉은 항상 WS.** "single socket 이 두 방향"인 WS 와
  "SSE(down)+POST(up) 두 채널"인 SSE 가 바깥 홉에서 공존하지만, 그 비대칭은 web_quvi 어댑터에서
  흡수돼 내부 홉·quvi·agent 는 단일 WS 세계로 남는다. transport 다양성의 비용을 한 어댑터에 가둔다.

- **`public-base-url`(전용 WS 포트) 과 `app.quvibot.transport: sse` 는 별개 우회로 공존.** 포트를
  열 수 있는 WS-적대 배포는 전용 포트(WS 유지)가, 포트조차 못 여는 배포는 SSE 가 답이다. 둘은
  배타가 아니라 제약 강도에 따른 선택지 — 강한 제약(SSE)이 약한 제약(전용 포트)을 대체하지 않는다.

- **nl2sql·custom-report 는 SSE 대상 아님.** 둘은 이미 HTTP 경로가 있고 브라우저 WS 는 chat 스트리밍
  토글의 선택지일 뿐이라, WS-적대 배포에서 WS 를 끄면 기존 HTTP 경로로 흐른다. 본 결정은 WS 전용
  이던 QuviBot 에만 새 대체 채널을 준다.

## Appendix

### Changelog
- **2026-07-07** — 신규 작성. QuviBot 브라우저-facing transport 를 WS 단일 → `app.quvibot.transport`
  배포 고정 택일(ws|sse)로 결정. SSE+POST 양방향 shape(connId 상관), seam=web_quvi 어댑터,
  quvi·wire·agent 무변경. reattach/resume 는 transport-independent 라 SSE 에도 포함. 구현 미착수.
