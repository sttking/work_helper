# 0062. socket TUI client 은퇴 — 운영자 채널을 브라우저 콘솔 + MCP 둘로 — Decision Record

> Date: 2026-07-27
> 영향 도메인: tui (I2·I5·§4·§5 개정 — 채널 정의 자체가 바뀜), auth_and_roles (§4 "TUI 채널" → MCP 채널로 이관), mcp_server_forward (참조 — 2-layer 자격의 유일 계승자가 됨), deployment / system(SERVER_SPEC_BASE) (배포 artifact·이미지 빌드 축소)
> 관계: **ADR [0008](0008-daqode-poc-inspiration-absorption.md) Phase B 부분 대체** (native client 의 PTY UX 결정) · ADR [0043](0043-quvibot-browser-transport-sse-fallback.md)·[0059](0059-quvibot-internal-hop-ws-free-sse.md) 가 브라우저·내부 홉을 HTTP 계열로 정리한 흐름의 종점 · ADR [0048](0048-quvi-as-forward-mcp-server-control-plane.md)·[0051](0051-mcp-session-to-explicit-state-handle.md) 이 세운 MCP 축의 귀결

## 0. 요약 / TL;DR

운영자 채널이 셋(socket TUI / 브라우저 QuviBot 콘솔 / MCP)인데 **server 는 한 벌이고 client 만 두 벌**이다.
브라우저 콘솔이 native client 의 UX 를 이미 전량 재구현했고(슬래시 자동완성·picker·confirm·파일 첨부·
Shift+Tab mode 전환), MCP 가 agent 축을 가져갔다. 남은 socket 축만 배포 형상이 다르다 — GraalVM
native-image 스테이지·바인드마운트 소켓·`docker exec` attach. **쓰이지 않는 채널 하나가 배포 복잡도를
독점하고 있다 — YAGNI.** socket TUI client 축을 제거하고 운영자 채널을 **브라우저(사람 축) + MCP(agent 축)**
둘로 고정한다. **설정·context 편집의 운영 창구는 손대지 않는다** — 슬래시가 브라우저 콘솔로 그대로
승계되므로(§2-3), `tui.md` §5 의 "Setting 의 channel 이관"은 번복 없이 유효하다. 이관된 곳이 터미널에서
브라우저 콘솔로 바뀔 뿐이다.

## 1. 맥락 / Context

`tui.md` I5 는 TUI server 를 quvi JVM 에 in-process embed 하고 client 를 quvi 이미지 안의 GraalVM
native 바이너리로 두었다. 근거는 **"추가 배포 artifact 0"** — air-gap 고객사 VM 에 Java 가 없을 수
있으니 외부 artifact 를 만들 수 없다는 제약이었다. 이 제약은 지금도 참이다. 바뀐 것은 *그 제약을
만족하는 채널의 개수*다.

1. **브라우저 콘솔이 client 를 통째로 재구현했다.** `SlashCommandRouter`·`AgentExecutor`·`Session`·
   `wire/*` 는 서버에서 공유되고, client 표면만 두 벌이다 — `tui/client/SlashCompleter`↔
   `quvibot-autocomplete.js`, `ConfirmPrompter`↔`quvibot-confirm.js`, `ListPicker`↔`quvibot-picker.js`,
   `FileCompleter`↔`quvibot-file-attach.js`, `Renderer`↔`quvibot-renderer.js`. mode 전환(Shift+Tab,
   `switch_mode` wire 메시지)까지 양쪽에 있다. **커버리지 차이가 0 이다.**

2. **MCP 가 agent 축을 가져갔다.** ADR 0048 은 BOT tool 카탈로그 17종을 1:1 재노출하고 2-layer 인증을
   그대로 물려받았다("TUI-over-MCP", `mcp_server_forward.md` I5). 실동기부터가 *로컬 SLM 이 감당 못 하던
   context-heavy tool 을 밖의 frontier model 에 해방* 이었으므로, native client 안에서 도는 내장 agent 는
   같은 일의 열등한 판본이 됐다.

3. **socket 축만 배포 형상이 다르다.** 나머지 두 채널은 HTTP 계열이라 ADR 0043·0059 가 "폐쇄망 전 구간
   WS-free"까지 이미 풀어놨다. 반면 socket 축은 `Dockerfile` 의 **GraalVM `native-image` 빌드 스테이지**,
   `docker-compose.yml` 의 `${TUI_HOST_DIR}` **바인드마운트**, `entrypoint.sh` 의 소켓 디렉토리 준비,
   `tui-attach.sh` + `install.sh` 의 호스트 바이너리 배포까지 **자기만의 진입·빌드·배포 경로**를 따로
   끌고 다닌다. on-premise 설치 절차에서 이 축이 복잡도를 독점한다.

4. **실사용이 web_quvi 경유로 수렴했다.** web_quvi 를 통하지 않고 native client 로 들어갈 실무 사유가
   사실상 없다. 남은 것은 "있으니까 유지"뿐이다.

## 2. 결정 / Decision

1. **socket TUI client 축을 제거한다.** 운영자 채널은 **브라우저 QuviBot 콘솔(사람 축)** + **MCP(agent 축)**
   둘로 고정한다.
   제거 대상: `tui/client/` 전량 · `tui/server/Server` · `tui/wire/SocketTransport` ·
   `QuviApplication` 의 `tui-client` entry 분기 · `quvi/tui-attach.sh` · `install.sh` 의 attach 경로 ·
   `Dockerfile` 의 native-image 스테이지와 `quvi-tui` 바이너리 · `docker-compose.yml` 의 `TUI_HOST_DIR`
   마운트 · `entrypoint.sh` 의 소켓 디렉토리 준비.

2. **채널 코어는 남긴다 — 삭제가 아니라 소비자 축소다.** `tui/{server,wire,command}` 는 브라우저
   WS/SSE 와 MCP 가 공유하는 공용 채널 코어다(`QuviBotWebSocketHandler`·`QuviBotSseTransportController`·
   `McpForwardController` 가 각각 `Session`/`AgentExecutor`/`SlashCommandRouter`/`Authenticator` 를 쓴다).
   패키지 이름이 더는 채널명이 아니게 되므로 리네임은 **별도 기계적 작업으로 분리**한다(§6).

3. **슬래시 명령은 유지한다.** 사라지는 것은 채널이지 op 가 아니다. `tui.md` I6 의 5 카테고리와
   inclusion criteria 는 그대로 브라우저 콘솔의 규약으로 승계된다.

4. **`tui.md` §5 의 "Setting 의 channel 이관" 은 번복하지 않는다 — 관리 화면을 복원하지 않는다.**
   DB connection / LLM / Agent 설정과 context(prompt·tool·response format)·code mapping 의 canonical
   channel 은 **슬래시 그대로**다. 결정 3 이 슬래시를 채널 코어에 남기므로 `/db`·`/llm`·`/agent`·
   `/pipeline`·`/context`·`/code-mapping`·`/test` 는 브라우저 콘솔에서 그대로 동작한다 — 운영 창구는
   터미널에서 콘솔로 *옮겨질* 뿐 소멸하지 않는다.
   - **기각: `release/v3.0` 의 관리 화면 5종을 dev 로 이식.** 결정 3 과 중복이다. 슬래시가 살아 있는데
     같은 op 의 화면을 다시 만들면 **한 op 에 창구가 둘**이 되고, 이관 결정(`tui.md` §5)이 없애려던
     이중 창구가 그대로 부활한다. dev 가 그 화면들을 지운 것은 이관의 *결과*이지 socket 채널에 대한
     의존이 아니었다 — 채널이 바뀐다고 되돌릴 이유가 없다.
   - **기각: admin op 를 MCP tool 로 노출.** `mcp_server_forward.md` I9 — *branch 는 사람이 다루는 축이라
     tool 로 주지 않는다* — 의 직접 적용. 설정·자격·연결도 같은 부류다. 사람 축을 밖의 agent 에게
     떠넘기는 방향이라 기각.

5. **2-layer 인증(Channel=API key 서명·만료 / Identity=userId+password)의 유일한 소비자는 MCP 가 된다.**
   브라우저 콘솔은 web_quvi 세션 쿠키 → internal key 재발급 경로를 쓴다(`QuviBotUpstreamConnector`).
   `auth_and_roles.md` 의 "TUI 채널" 정의를 MCP 채널 정의로 이관한다. **인증 모델 자체는 변경 없다** —
   보유자만 바뀐다.

## 3. 근거 / Why

**부등호를 뒤집은 것은 I5 의 근거가 아니라 채널의 개수다.** I5 는 "채널을 하나 더 만들면 배포 artifact 가
는다"를 피하려 in-process embed + 이미지 내장 바이너리를 골랐다. 그 뒤 ADR 0043(브라우저 SSE)·0059(내부 홉
SSE)·0048(MCP)이 **추가 artifact 0 인 채널을 둘 더** 만들었다. 그 결과 *같은 invariant("추가 배포
artifact 0")가 이제 정반대를 가리킨다* — artifact 와 빌드 스테이지를 늘리고 있는 쪽이 socket 축 하나다.

**이중 유지 비용은 서버가 아니라 client 표면에 있다.** 서버 로직은 이미 공유라 비용이 없다. 비용은 같은
UX(자동완성·picker·confirm·첨부·mode)를 JLine 과 JS 로 **두 번 만들고 두 번 고치는** 데서 나온다. 채널
하나를 줄이면 그 이중화가 통째로 사라진다.

**PTY 논거는 여전히 참이지만 수요가 없다.** I5 가 별도 프로세스를 정당화한 근거 — kernel PTY ioctl(raw
mode, picker, tab completion, 한글 IME)을 user-space 로 대체 불가 — 는 기술적으로 지금도 맞다. 뒤집힌
것은 *그 UX 를 요구하는 사용자가 있는가*다. 브라우저가 같은 일을 하고, 실사용은 web_quvi 로 수렴했다.
**틀린 설계라서가 아니라 쓰이지 않아서 걷는다 — YAGNI.**

**커버리지 손실이 0 임을 확인하고 내린 결정이다.** 브라우저 콘솔은 같은 `SlashCommandRouter` 를 쓰므로
슬래시가 전량 동작하고, mode 전환도 있다. MCP 를 못 켜는(egress 거부) 배포에서도 브라우저 콘솔이 내장
agent 를 그대로 돌리므로 운영 창구가 0 이 되지 않는다 — 이 사실이 §2-1 을 안전하게 만든다.

**§2-4 가 아무것도 되돌리지 않는 이유.** 원래 이관 근거는 *"정확 입력 + 저변화 설정은 picker/text-input
이 web form 보다 즉시성·cognitive load 에서 우수하다"* 였다. 이 비교는 **터미널 대 web form 이 아니라
슬래시 UX 대 web form** 의 비교이고, 슬래시 UX 는 브라우저 콘솔이 전량 재구현해 갖고 있다(§1) — 비교의
어느 항도 사라지지 않으므로 결론도 그대로다. 채널이 죽는 것과 op 가 죽는 것을 혼동하지 말 것: 이 ADR 이
제거하는 것은 *진입 transport* 하나이지 운영 창구가 아니다.

## 4. 함의 / Consequences

- **`tui.md`** — 채널 정의 자체가 바뀐다. I2(attach 시점 2-layer 인증)는 MCP 로 이관, I5(in-process
  embed + native client)는 폐기하고 "운영자 채널은 HTTP 계열만, 추가 배포 artifact 0"으로 재정착,
  §4 의 진입·인증 contract 는 브라우저 진입으로 교체, §5 의 "Setting 의 channel 이관"·"Test 설정
  3-tier" 항목은 반전. I6(슬래시 inclusion criteria)·I7(mode)·I1(client multiplicity)·I3·I4 는 **불변** —
  채널이 바뀌어도 op 분류와 로직 owner 는 그대로다. 파일명은 유지한다(§5).

- **`auth_and_roles.md`** — §3/§4 의 "TUI 채널 = Unix socket 진입" 정의를 MCP 채널로 이관. 2-layer 의
  invariant·검증 순서·trust boundary 분리 논거는 변경 없이 계승. 브라우저 콘솔은 web session 축.

- **`web_quvi.md`** — **변경 없음.** I4(shared admin write 는 quvi 위임)도, admin 화면 구성도 그대로다.
  web_quvi 가 얻는 것은 화면이 아니라 *유일한 사람-축 진입점이라는 지위*뿐이다.

- **`mcp_server_forward.md`** — 계약 변경 없음. I5 의 "native TUI 2-layer 를 물려받는다"가 *물려받은
  유일한 곳* 이 되므로 문구의 준거를 이 ADR 로 옮긴다.

- **`deployment.md` / `system/SERVER_SPEC_BASE.md`** — 이미지 빌드에서 GraalVM native-image 스테이지가
  빠지고, compose 의 소켓 바인드마운트·`TUI_HOST_DIR` 환경변수·`install.sh` 호스트 바이너리 배포 경로가
  사라진다. 설치 절차가 "컨테이너 기동 + 브라우저 접속"으로 단축된다.

- **`quvibot.md`** — agent 본체·도구·mode 는 무영향(channel-agnostic). 진입 채널 목록에서 TUI 가 빠진다.

- **`trace.md`** — `QUVI_BOT` workflowId 발급 주체에서 "TUI 진입자"가 빠지고 HTTP/SSE 진입자만 남는다.

- **워크스페이스 `CLAUDE.md`** — (2) 표의 *"admin 운영 화면 5종 = v3.0 전용 / dev 는 TUI 슬래시로 운영
  [미검증: 이관처]"* 의 **이관처가 확정된다**: 브라우저 콘솔의 슬래시다. 화면 유무의 라인 차이는
  그대로 유지된다.

## 5. 의도된 비대칭 / 예외

- **`tui/` 패키지명이 남는다.** 소켓 채널이 사라져도 `tui/{server,wire,command}` 는 브라우저·MCP 의
  공용 코어로 존속한다. 이름이 곧 거짓말이 되지만, 리네임은 36파일 + 7개 소비자의 import 를 건드리는
  순수 기계적 변경이라 이 결정과 **분리**한다(§6). 그때까지 "`tui` 패키지 = 운영자 채널 코어"로 읽는다.

- **`spec/tui.md` 파일명도 유지한다.** `web_quvi.md` I4·`auth_and_roles.md`·`quvibot.md`·`trace.md`·
  `web_integration.md` I12 가 이 경로를 참조한다. 파일명 변경은 리네임 작업과 함께 처리한다.

## 6. Open questions

- ~~**`tui/` → `quvibot/channel` 리네임 시점.**~~ → **후속으로 분리 (2026-07-27)**. 구현 PR 이 이미
  삭제 18파일이라, 순수 리네임을 얹으면 리뷰에서 *무엇이 사라졌는지*가 *무엇이
  이름만 바뀌었는지*에 묻힌다. 다만 **부분적으로는 이미 일어났다** — `SlashRegistry` 가
  `tui/client` → `tui/command` 로 옮겨졌다(client 패키지 삭제의 전제였고, 소비자가 원래 서버측이라
  소유 패키지가 틀려 있던 것). 남은 건 `tui` 라는 *이름* 뿐이며, 그 사이 `spec/tui.md` 헤더와
  본 ADR §5 가 "파일·패키지 이름은 상호참조 안정성 때문에 유지"임을 명시한다.
- **`/hot-fix`·`/origin-conn` 등 저빈도 슬래시의 브라우저 동작 검증.** 같은 router 를 타므로 원리상
  동작하나, picker/confirm UX 가 JS 쪽에서 동등한지 명령별 확인 필요.
- **다중 운영자 동시 접속 정책** — 기존 `tui.md` Open question("한 컨테이너에 두 운영자 attach")이
  브라우저 채널에서는 다른 형태(세션별 branch pin)로 재등장한다. `mcp_server_forward.md` I2 의 세션 pin
  모델과 정합을 맞출지 미결.

## Appendix

### Changelog

- **2026-07-27** — 신규 작성. socket TUI client 축 제거 결정. 채널 코어(`tui/{server,wire,command}`)
  존속·슬래시 유지·`tui.md` §5 setting 이관 반전·2-layer 자격의 MCP 단독 계승을 함께 확정.
- **2026-07-27 (같은 날)** — 구현 완료. 결정 시점에 몰랐던 사실 둘이 구현 중 드러나 여기 기록한다:
  1. **`SlashRegistry` 가 `tui/client` 패키지에 있었다.** 이름과 달리 슬래시 카탈로그의 source of
     truth 이고 소비자는 서버측 둘(`SlashCommandRouter` 라우팅 · `Session.sendSlashCommands` 카탈로그
     송신)이라, client 패키지를 그냥 지우면 **브라우저 콘솔의 슬래시 자동완성이 함께 죽는** 구조였다.
     `tui/command` 로 선이동해 client 패키지를 고립시킨 뒤 삭제했다 — 이 시점에 `tui.client` 를 참조하는
     코드 의존이 `QuviApplication` 한 줄로 줄어드는 것이 §3 "client 는 이미 중복 구현" 논거의 실측 확인이다.
  2. **짝 플래그 `Spec.terminalOnly` 는 `/exit` 하나만 보유하고 있었다.** 서버 라우트가 없어 터미널
     로컬 가로채기에만 의존하던 명령을 web autocomplete 에서 빼려던 장치다. 진입이 HTTP 계열
     하나로 수렴하면서 플래그와 `/exit` 를 함께 제거했다 — **슬래시 카탈로그에 채널별 분기가 0이 됐다**.
     ⚠️ **다만 그 플래그가 `/exit` 노출을 다 막고 있지는 않았다.** `SlashCommandRouter.printHelp()`
     가 `/exit` 를 **하드코딩**해 출력하는데 여기엔 registry 필터가 닿지 않아, 브라우저 콘솔에서
     `/help` 를 치면 실행 불가능한 명령이 계속 안내되고 있었다(이 라인도 해당 — 최초 제거 작업이
     registry 만 보고 이 자리를 놓쳤고 후속으로 삭제). 세션 종료는 슬래시가 아니라 wire
     `Disconnect`(브라우저 `page_leave`)가 담당하며 그대로 유지된다.
  3. **결정 4 가 처음엔 "화면 5종 이식"이었고, 그게 틀렸다.** 결정 3(슬래시 유지)과 중복이라
     한 op 에 창구가 둘이 되는데, 초안은 그걸 "운영 창구 소멸 방지"로 잘못 정당화했다 — 슬래시가
     브라우저 콘솔에서 그대로 도는 이상 소멸하는 창구는 없다. 이식은 실제로 한 번 수행됐다가
     **전량 되돌렸고**, 결정 4 는 "번복하지 않는다 / 화면을 만들지 않는다"로 교체됐다.
     교훈: *채널이 죽는 것*과 *op 가 죽는 것*을 구분할 것.
