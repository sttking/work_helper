# 0048. quvi = 정방향 MCP *서버* (control-plane) — 판단은 밖, 조작은 안 (ADR 0007 client 축의 server 형제) — Decision Record

> Date: 2026-07-16
> 영향 도메인: docs/spec/mcp_server_forward.md (신규 — 이 결정의 invariant/contract 소유), docs/spec/auth_and_roles.md (2-layer 재사용), docs/spec/quvibot.md (BOT 카탈로그가 외부 계약이 됨)
> 개정: **§2 의 세션 모델링(D5-a — "stateful MCP-세션 어댑터")은 ADR [0051](0051-mcp-session-to-explicit-state-handle.md) 이 이어받는다** — 세션 어댑터 자체는 유지하되 **branch 의 정본만 세션 밖(MCP 채널 포인터)으로** 뺀다. D5-a 의 논거("read-set 과 versionId 가 둘 다 `QuviBotAgentState` 에 산다")는 read-set 에 대해서는 지금도 맞고, versionId 쪽만 뒤집혔다 — 판별자는 "세션과 함께 잃었을 때 어느 쪽으로 실패하는가"(read-set=시끄러운 안전 실패 → 세션에 잔류 / branch=침묵하는 오작동 → 세션 밖). 이 ADR 의 나머지 결정군(거버넌스·auth·transport·위치·표면)은 유효하다.
> 관계: ADR [0007](0007-action-seam-mcp-thin-waist.md) 의 **축 형제** — 0007 = quvi 가 MCP *client*(외부 정책-도구를 *호출*, read/action 소비), 이 ADR = quvi 가 MCP *server*(자기 관리 tool 을 *내줌*). control-plane 을 결정화하고 데이터 평면은 spec §8 로 dormant 로 둔다.

## 0. 요약 / TL;DR

air-gap 배포는 quvi 설치처의 *나가는*(egress) 경로를 막지만, 작업자 머신 → quvi 의 *들어오는*(inbound)
경로는 흔히 열려 있다(ssh tunnel·browser proxy). 그 비대칭에서 원칙은 하나로 수렴한다 — **판단하는
뇌(밖의 frontier model)와 조작하는 손(안의 tool 실행)을 분리**하고, 밖의 claude code 등이 quvi 의 관리
tool 을 표준 MCP 로 소비하게 한다. 실동기는 로컬 SLM 이 감당 못 하던 context-heavy 디버깅
tool(`getWorkflowTrace`·`getLog`)을 frontier model 에 해방하는 것. 축은 read/write 가 아니라 **평면** —
**관리(control-plane)** 를 first mover 로 구현하고 **데이터(nl2sql, data-plane)** 는 구체 고객 요구
도착까지 dormant 로 둔다. 이 build 의 무게중심은 mechanics(전부 선례 재사용)가 아니라 **거버넌스 결정:
egress 수용** 이다 — 관리 tool 이 돌려주는 것은 밖의 model 이 보는 순간 air-gap 을 나가지만, *그 노출이 곧
가치*이므로 수용하고, 세분화 knob 없이 서버 전체 enablement 하나로 닫는다.

## 1. 맥락 / Context

quvi 는 MCP 를 네 방향으로 만난다 — (1) MCP *client*(외부 도구 소비, [ADR 0007](0007-action-seam-mcp-thin-waist.md)
소관, 구현됨), (2) 역방향 task-queue(Variant B, `custom_api.md`), (3)(4) **정방향 *서버*** 의 데이터·관리
두 평면. 이 ADR 은 **(4) 정방향 관리 평면** 을 소유한다. 0007 은 *반대 축*(quvi 가 밖의 도구를 부르는
client)이라 이 방향(quvi 가 자기 tool 을 내주는 server)은 어느 ADR 도 소유하지 않았다 — 그 공백을 메운다.

두 관측이 이 방향을 밀었다:

1. **air-gap inbound-only 비대칭 + SLM 한계.** air-gap 이 막는 건 egress 뿐이고 inbound 는 흔히 열려
   있다. 그런데 air-gap 배포의 로컬 LLM 은 작아(SLM), 내장 에이전트 quvibot 이 요구하는 context 를
   감당 못 하는 경우가 많다 — 특히 `getWorkflowTrace`(내부 agent 가 본 prompt·messages·결과 전부)·
   `getLog` 같은 context-heavy 디버깅 tool 은 SLM 에서 사실상 못 쓰던 것이다. inbound 로 들어온 frontier
   model 이 이를 풀어주는 게 실동기다.
2. **quvibot BOT tool 카탈로그가 이미 MCP-ready.** `agent/quvibot/tool/` + seed `tools.yaml`
   `pipelineTypes:[BOT]` 의 관리 tool 은 각각 단일 op + JSON schema + agent-facing 설명을 이미 갖췄다 =
   MCP 카탈로그로 거의 1:1 재노출된다. driver 만 SLM 에서 외부 frontier agent 로 갈아끼우는 그림.

mechanics(인증·transport·세션·스트리밍)는 대부분 선례 있는 표준 작업으로 내려앉았고(단 서버 구현·SDK 는
greenfield), 진짜 판단은 아래 §2 의 거버넌스·표면·auth·위치에 있었다.

## 2. 결정 / Decision

mechanics 의 invariant/contract 상세는 **spec `docs/spec/mcp_server_forward.md` 가 소유**한다. 이 ADR 은
*왜 이 형태이고 무엇을 기각했나* 만 소유한다.

1. **quvi 를 정방향 MCP *서버* 로 세운다 — 관리 평면 먼저, 데이터 평면 dormant.** 내부 실수요(위 §1)가
   실재해 데이터 평면의 미결(고객 요구 비구체)에 걸리지 않고 자립한다. 데이터 평면은 §3·spec §8 로 대기.

2. **egress 를 수용한다 (거버넌스 — 이 build 의 load-bearing 결정).** 관리 tool 출력은 밖의 frontier
   model 이 보는 순간 air-gap 을 나간다(`getWorkflowTrace` = 최대 leak 표면, 고객 데이터 포함 가능;
   `getLog` = 로그 내용). *그 노출이 곧 가치*(SLM 이 못 쓰던 context-heavy tool 해방)이므로 수용한다.
   - **기각: 세분화 egress knob(tool 별 on/off·scoped 응답 강제).** log/trace 를 보는 것이 이 기능의
     *존재 이유* 자체라 "MCP 는 켜되 getLog/getWorkflowTrace 만 끈다"는 핵심 뺀 껍데기다. egress 를 못
     받는 배포처는 서버 전체를 끈다 — off 스위치 = 서버 enablement 하나(`quvi.mcp-server.enabled`,
     default off), all-or-nothing. scoped-redaction 은 실수요 도착 시로 미룬다.

3. **인증 = native TUI 2-layer 재사용("TUI-over-MCP").** MCP client 는 상류 인증자 없는 *직접* client 라
   impersonation-proof 인 2-layer(Channel=api key 서명·만료 / Identity=userId+password)를 물려받는다.
   자격을 `initialize` HTTP 헤더 3개로 실어 기존 `Authenticator.authenticate()` 를 변경 없이 호출(신규
   검증코드 0), 이후는 `Mcp-Session-Id` 가 신원 담지.
   - **기각: OAuth 2.1 강제.** 관리 평면 consumer 는 소수 신뢰 운영자라 air-gap authz-server 신설 +
     위임동의·per-app scope 의 값어치가 안 남는다. (OAuth 는 데이터 평면의 connection-scoped 실행 auth
     에서만 밥값 — §3.)

4. **transport = raw JSON-RPC 2.0 over HTTP POST, SDK 미채택.** MCP 층 SSE 없음(노출 tool 이 전부 단일
   JSON 응답으로 족함). quvi 는 이미 MCP *client*(`HttpMcpToolClient`)를 SDK 없이 순수 JSON-RPC 로
   짜뒀고, 방향만 뒤집으면 서버측도 동일 패턴.
   - **기각: Spring AI MCP SDK 등.** SDK 가 공짜로 주는 건 transport/JSON-RPC 배관인데 이 build 의 실제
     난점(2-layer auth·acting identity·세션→branch·read-set 게이트)은 전부 quvi 고유라 안 덮는다 —
     오히려 SDK 세계관에 고유 로직을 우겨넣는 비용만 든다. air-gap 의존성 보수 정책과도 정합.

5. **위치 = MCP 서버는 quvi, web_quvi/nginx 는 투명 reverse-proxy.** auth·branch service·`VersionWriteGuard`·
   tool 구현이 전부 quvi 에 있고 quvi 는 quvi-net 내부라, inbound 는 web_quvi/nginx 에 terminate 해
   프록시한다. 프록시는 자격·`Mcp-Session-Id` 를 양방향 그대로 전달(재발급 없음).
   - **기각: web_quvi 에 서버를 두고 quvi API 위임.** 관리 조작마다 재위임 + auth 이중화(검증 기계가
     quvi 에만 있어 web_quvi 재구현 불가). quvi 가 유일 검증자여야 한다.

6. **표면 = BOT 카탈로그 전량 노출(write 9 + read 7 + runTest 1 = 17종).** `getWorkflowTrace`·`getLog`
   포함(§2-2 목적). 판단은 '계약 설계'가 아니라 큐레이션 + read-set 세션 결합 처리 + 캡슐화(tool 이름·
   식별 계약이 곧 외부 안정 계약). **관리 write 는 절대 main 에 직접 쓰지 않는다** — 진입점이
   `(userId, dbConnectionId)` 기준 working branch 를 ensure(안전은 `VersionWriteGuard` seam 이 이미 보장).

## 3. 결과 / Consequences

- **secret-at-rest.** 2-layer 는 사람이 그때그때 치는 TUI 와 달리 자동 MCP client 에선 password 가 client
  설정(claude code MCP config)에 저장된다 — impersonation-proof + 정적 config ⟹ 불가피. default 는
  로그인 password 그대로(검증코드 0), 배포처가 "로그인 비번 저장 불가"면 fast-follow knob(전용 MCP
  passcode)로 켠다. `secret_at_rest.md`.
- **데이터 평면 dormant — 잔여 매듭은 자동 해소 안 됨.** 관리 평면 substrate(2-layer auth·세션→branch·
  JSON-RPC transport)는 재사용되나, 데이터 평면 고유 매듭은 이 순서로 저절로 풀리지 않는다 — **함정 C**
  (read-only sqlAgent tool 이 `Nl2sqlAgentState` 에 결합 → stateless entry path 신설), **connection-scoped
  실행 auth**(어느 connection 에 실행 권한이냐 — 관리 평면의 운영자 신원 auth 와 다른 문제, owned-connectionIds
  + OAuth 2.1), envelope·Tools-vs-Resources. 전부 spec §8 에 보존. 구체 고객 요구 도착 시 별도 착수.
- **spec 이 invariant, 이 ADR 이 결정.** 구현이 지켜야 할 invariant/contract 는 `mcp_server_forward.md`,
  "왜·기각 대안"은 여기. seam 은 `McpForwardServerBoundaryTest`(실 컨테이너 HTTP)로 잠근다.
- **enablement.** `/mcp` 서버 컴포넌트는 `@ConditionalOnProperty("quvi.mcp-server.enabled")` default off.
  배포별 `QUVI_MCP_SERVER_ENABLED=true` 로 켠다.
