# 0051. MCP 정방향의 branch 소유 — 채널 포인터 + 사람용 prompt — Decision Record

⚠️ **Partially superseded by ADR [r6ad5s](r6ad5s-quvibot-opens-its-own-named-branch-and-reads-pull-requests.md)** (2026-11-08) — §2-1's "TUI 에서도 quvibot agent 는 branch 를 모른다" no longer holds on the console, and §2 「기각한 것」's rejection of "자동 fork 를 거부하고 `createBranch` 를 강제" is reversed there: a console conversation on main is protected and the agent opens a named Branch. Everything about the MCP forward surface — its channel pointer, the human `branch` prompt, the fork at its first write and no Branch tool for the outside agent — stays in force.

> Date: 2026-07-20
> 영향 도메인: docs/spec/mcp_server_forward.md (§4 I2·I4·I9 + §5 개정 완료), docs/spec/quvibot.md (§5 MCP 문단 — 개정 불요), docs/spec/auth_and_roles.md (2-layer 의 매-요청 형태 — sessionless 채택 시의 미결)
> 관계: ADR [0048](0048-quvi-as-forward-mcp-server-control-plane.md) **§2-D5(세션 모델링)를 개정한다.** 0048 은 control-plane 전체(거버넌스·auth·transport·위치·표면)를 소유하고 D5 는 그 일부이므로, 0048 을 `대체됨` 으로 내리지 않고 D5 항목만 이 ADR 이 이어받는다.

> **§2-6(read-set 은 세션과 함께 죽게 둔다)은 [e7tgq4](e7tgq4-read-before-edit-evidence-travels-in-the-call-as-an-etag.md)
> 가 대체했다(2026-10-09)** — read-set 자체가 없어지고 증거는 호출이 싣는 etag 가 됐다. 나머지 결정은 유효하다.

> **초판(같은 날, 제안 상태)은 "branch 를 tool 인자로 올린다"(explicit state handle)를 결정으로 적었다.
> 그 안은 기각됐다** — 인자화는 agent 가 계속 branch 를 알아야 하는 형태인데, branch 는 애초에 *사람이
> 다루는 축* 이기 때문이다(§2-1). 세션 소멸 축은 인자가 아니라 **채널 포인터**로 닫는다. 기각 경위는
> §2 "기각한 것" 과 Changelog 참조. 파일명은 안정 링크 유지를 위해 그대로 둔다.

## 1. 맥락 / Context

### 고친 버그와 그 해법

2026-07-20, MCP 정방향 세션의 target branch 가 `mostRecentSessionId`(운영자의 *가장 최근 updatedAt*
TUI 세션)라는 암묵적 전역 슬롯에 매달려 있던 것을 **세션 pin** 으로 교체했다(spec I2). 고쳐진 것은 실재하는
두 오염 경로다:

- **TUI → MCP**: read tool 이 매 호출 `resolveActiveBranchForUser` 를 다시 타서, 운영자가 TUI 에서
  `/branch`·`/clear`·`/resume` 하면 **같은 MCP 세션 안에서 read 가 본 branch 와 write 가 쓰는 branch 가
  어긋났다**. `getModel` read-set 게이트를 A 로 통과시키고 edit 은 B 에 떨어지는 wrong-target edit.
- **MCP → TUI**: fork 결과를 `mostRecentSessionId` 세션에 영속해, MCP 가 만든 branch 가 운영자의 TUI
  active branch 를 말없이 끌어갔다(connection-owned 위반).

MCP 엔 status bar 도 `/branch` picker 도 없어 이 이동은 오류가 아니라 **관측 불가능한 오염** 이다.

### 그런데 pin 이라는 추상 자체가 문제다

두 관측이 방향 전환을 밀었다.

1. **pin 이 못 막는 경로가 남는다 (이쪽이 1차 근거).** MCP 세션이 끊기면 — 유휴 TTL, claude code 재시작,
   quvi 재기동 — 재-`initialize` 가 main 에 pin 하고 다음 write 가 main 에서 새 branch 를 fork 한다.
   **이전 작업이 안 담긴 branch 로 조용히 갈라지는데 사용자에게도 agent 에게도 아무 신호가 없다.**
   pin 은 세션 경계 자체가 관측 불가능하므로 이 경로를 원리적으로 막지 못한다. 즉 이번 수정은 오염의
   *한 축*(운영자의 branch 전환)만 닫고 다른 축(세션 소멸)은 열어둔 채다.
2. **MCP 가 세션 추상을 프로토콜에서 걷어내는 방향으로 간다.** SEP-2567(Sessionless MCP via Explicit
   State Handles)이 세션 개념과 `Mcp-Session-Id` 헤더를 제거하고, 상태 있는 서버는 `create_*()` 가 핸들을
   반환하고 이후 tool 이 그것을 **평범한 인자**로 받는 형태로 옮기라 한다. SEP-2575 는 `initialize`/
   `notifications/initialized` 핸드셰이크까지 제거한다. 세션을 걷어낸 이유가 우리가 부딪힌 문제와 같은
   계열이다 — 세션의 *의미* 가 클라이언트 간에 수렴하지 못했다(tool 호출마다 새 세션을 만드는 클라이언트,
   프로세스 수명 단위인 클라이언트, resume 을 아예 안 하는 클라이언트가 공존).

### 시한 문제가 아니라는 점

**2026-07-28 에 quvi 는 깨지지 않는다.** 세션 제거는 그 버전에서 일어나고 버전 협상이 혼합 배포를
처리한다. quvi 는 `McpForward.PROTOCOL_VERSION = "2025-06-18"` 을 광고하므로 `Mcp-Session-Id` 도
`initialize` 도 계속 유효하다. 실제 비용은 **구 버전에 머무는 데서 누적** 된다 — SEP 가 deprecation
window 없는 clean break 를 택했고, 클라이언트가 두 모드를 동시 지원하면 list 캐싱 이득을 못 얻어 구
버전 지원을 오래 끌 유인이 약하다. quvi 는 이미 current(`2025-11-25`)보다 두 버전 뒤처져 있다.

## 2. 결정 / Decision

**branch 의 정본을 세션에서 떼어 MCP 채널이 소유하게 하고, 사람의 개입 창구는 tool 이 아니라 prompt 로
둔다.** 두 축이 하나씩 대응한다 — *세션 소멸* 축은 채널 포인터가, *사람의 명시 전환* 축은 prompt 가.

1. **branch 는 agent 가 몰라야 하는 축이다 — 이것이 이 ADR 의 조직 원리다.** TUI 에서도 quvibot agent 는
   branch 를 모른다. 운영자가 status bar 로 보고 `/branch` 로 다루며, agent 는 그냥 편집한다
   (quvibot.md I2 "branch 관리 도구를 QuviBot tool surface 에 두지 않는다"). MCP 로 오면서 밖의 agent 는
   quvibot 의 *agent* 자리에 서지 *운영자* 자리에 서지 않는다. 따라서 branch 관리를 tool 로 주는 것은
   **역할 경계를 넘는 것**이고, 초판의 `getBranch`/`useBranch` 도 "branch 를 인자로" 안도 모두 이 선을
   넘는다. 결정은 그 선을 지키는 쪽이다.

2. **재접속 연속성은 MCP 채널 포인터가 소유한다** — `BranchContextService#resolveMcpBranch` /
   `rememberMcpBranch` / `forgetMcpBranch`, 키는 `(userId, dbConnectionId)`.
   `initialize` 는 이 포인터를 읽어 pin 하고, fork·명시 전환은 pin 과 포인터를 함께 옮긴다.
   저장은 `QUVIBOT_SESSION` text_store 를 재사용하되 **세션 인덱스에 등재되지 않는 합성 키**
   (`mcp:<userId>:<dbConnectionId>`)를 쓴다 — 인덱스는 `saveMessages` 만 채우므로 이 키는
   `mostRecentSessionId` 에 잡히지 않고, 따라서 TUI 의 `/resume` 목록·active branch 와 완전히 분리된다.
   그 결과 세션이 죽어도(유휴 TTL·client 재시작·서버 재기동) 재접속이 직전 branch 를 이어받는다.

3. **`initialize` 의 운영자 TUI branch 자동 상속을 제거한다.** 초판은 `resolveActiveBranchForUser` 로
   운영자의 *가장 최근 updatedAt* TUI 세션 branch 를 상속했다. 그 슬롯은 운영자가 지정한 적 없으므로
   착지점이 비결정적이고, MCP 가 남의 활성 branch 에 말없이 쓰게 된다. TUI branch 로의 인계는 이제
   사람이 `/mcp__quvi-bot__branch <name>` 으로 명시할 때만 일어난다.

4. **사람의 창구는 MCP `prompts` 다 — `branch` 하나.** `prompts/list` 가 `branch`(선택 인자 `target`)를
   광고하고 client 가 이를 슬래시 커맨드로 노출한다(Claude Code: `/mcp__<server>__<prompt>`). 즉 TUI 의
   `/branch` 가 채널을 건너 그대로 재현된다. MCP prompts 는 **사람이 호출하는** primitive 이므로 agent 는
   부를 수 없고, 그래서 §2-1 의 역할 경계가 채널을 건너서도 보존된다. agent tool 카탈로그는 BOT 17종으로
   복귀한다(컨텍스트 오염 0).
   `target`: 없음=조회, `new`=fork 후 전환, `main`=main 읽기(+포인터 해제), 그 외=그 이름으로 전환.
   전환은 상태 변경이지만 사람이 명시 호출한 시점에만 일어나므로 prompt 에서 수행하는 것이 제자리다.

5. **`resume` prompt 는 두지 않는다.** TUI `/resume` 은 *대화* 와 *branch* 두 상태를 함께 복원하는데,
   MCP 는 대화를 소유하지 않는다(대화는 client 것이고 quvi 는 저장조차 않는다). 복원할 것이 branch 뿐이라
   `branch` 와 같아진다. 대화 재개는 client 의 몫(`claude --resume`)이다.

6. **read-set 은 세션과 함께 죽게 둔다 — branch 와 실패 방향이 정반대다.** 판별자는 "잃었을 때 어느
   쪽으로 실패하는가":
   - **branch 를 잃으면** main 에서 새로 fork 돼 **조용히 틀린 대상에 쓴다** = 침묵하는 오작동
     ⟹ 정본을 세션 밖(채널 포인터)에 둔다.
   - **read-set 을 잃으면** read-before-edit 게이트가 `getModel` 재조회를 강요한다 = 시끄러운 안전 실패
     ⟹ 세션에 둔 채로 안전하다.
   branch 를 옮길 때는 read-set 을 clear 한다 — "이 branch 의 현재 값을 읽었다" 는 증거는 branch 를
   가로질러 유효하지 않다.

7. **stale pin 에 fallback 하지 않고 유용한 에러로 끊는다 — 초판 판단을 그대로 승계한다.**
   `StalePinException` 의 거동(다른 branch 로 넘어가지 않고 `isError`, 메시지에 복구 경로 명시)은 보존하되,
   복구 경로 문구를 `useBranch` 호출에서 **사람이 칠 `/mcp__quvi-bot__branch`** 로 바꾼다.

8. **`BranchNameGenerator.PREFIX_MCP` 는 사람용 라벨로 유지한다.** 운영자의 `/branch` picker 에서 fork
   출처가 보여야 인계가 명시 선택으로만 일어난다. 모델이 해석할 계약이 아니다.

### 기각한 것

- **branch 를 tool 인자로 올린다(explicit state handle) — 이 ADR 초판의 결정.** 세션 소멸 축은 확실히
  닫지만, 그 대가로 agent 가 매 호출 branch 를 알고 날라야 한다 = §2-1 의 역할 경계를 넘는다. 그리고
  채널 포인터가 같은 축을 **agent 를 개입시키지 않고** 닫으므로 그 대가를 치를 이유가 없다. 표준
  정합성(SEP-2567)이라는 이점이 남지만, 그건 프로토콜이 sessionless 로 갈 때 다시 판단할 문제이지
  지금 역할 경계를 무너뜨리며 선취할 것이 아니다(§4 미결).
- **모든 tool 결과에 현재 branch 를 동봉(초판 §2-4, compaction 완화책).** 인자 방식을 기각하면 고아가
  될 핸들 자체가 없다. 17개 tool × 매 호출에 배너를 실어 agent 컨텍스트를 상시 오염시키는 비용만 남는다.
- **`getBranch`/`useBranch` tool 존치.** §2-1. 더해 `quvi_tool` seed 밖이라 admin 화면에서 안 보이고
  기동 name-contract 대조도 못 받는, 거버넌스 사각지대였다.
- **자동 fork 를 거부하고 `createBranch` 를 강제.** 명시성은 얻지만 agent 에게 branch 를 알리는 건
  마찬가지이고, 세션당 왕복이 하나 는다. 포인터가 있으면 애초에 재-fork 가 안 일어난다.
- **"가장 최근 `mcp-` branch 로 자동 복귀" 휴리스틱.** 이름으로 추측하는 것은 `mostRecentSessionId` 를
  다른 자리에서 반복하는 것이다. 포인터는 채널이 *명시적으로 기록한* 값이라 다르다.
- **세션 TTL 연장.** 잊는 쪽이 서버가 아니라 client 다 — client 재시작이면 TTL 과 무관하게 새
  `initialize` 가 온다. 빈도만 줄이는 완화책이라 축을 닫지 못한다.

- **세션 모델 유지 + pin 보강만.** §1-1 의 재접속 경로를 원리적으로 못 막는다. 세션 경계가 관측 불가능한
  한 "세션에 *만* 붙은 상태" 는 언제나 소리 없이 사라질 수 있다.
- **branch 를 opaque token 으로 재발급.** 불필요한 간접층이고, 운영자 picker 에서 출처가 안 보이게 되는
  실질 손실이 있다(§2-8).
- **read-set 을 세션 밖으로 승격.** 안전 실패 쪽이라 값어치가 없다(§2-6).

## 3. 근거 / Why

### 부등호가 뒤집힌 지점

ADR 0048 §2-D5 가 "stateful MCP-세션 어댑터" 를 고른 이유는 **read-before-edit read-set 과
versionId 가 둘 다 `QuviBotAgentState` 에 살기** 때문이었다 — stateless 는 매 호출이 read-set 을 기억
못 해 게이트를 못 넘는다는 것. 이 논거는 **read-set 에 대해서는 지금도 맞다.** 뒤집힌 건 versionId 쪽이다:
versionId 를 세션에 두면 세션 소멸이 곧 조용한 target 변경이 되는데, 그 실패 모드가 read-set 의 실패
모드와 정반대(침묵 vs 시끄러움)라는 것이 이번에 드러났다. 그래서 **둘을 같은 그릇에 담았던 것이 오류** 였고,
결정은 "세션이냐 stateless 냐" 가 아니라 **축별로 갈라놓는 것** 으로 정정된다(§2-6).

### 세션이 죽는 것은 프로토콜의 의도다 — 맞서면 안 된다

MCP transport 스펙(`2025-06-18`, §Session Management)이 명시한다:

> 3. The server **MAY** terminate the session at any time, after which it **MUST** respond to requests
>    containing that session ID with HTTP 404 Not Found.
> 4. When a client receives HTTP 404 in response to a request containing an `Mcp-Session-Id`, it
>    **MUST** start a new session by sending a new `InitializeRequest` without a session ID attached.

즉 프로토콜이 주는 것은 **언제든 사라질 수 있는 상관관계 식별자**이고, 거기 매달린 상태가 살아남는다는
보증은 어디에도 없다. 그러니 "세션을 더 오래 살리자"(TTL 연장, 세션 영속화)는 프로토콜과 싸우는 방향이고,
게다가 **잊는 쪽이 서버가 아니라 client** 라 효과도 없다 — client 재시작이면 서버가 아무리 기억해도 새
`initialize` 가 온다.

따라서 올바른 형태는 "세션 소멸을 다루는" 것이 아니라 **세션에 잃으면 안 되는 것을 두지 않는 것**이다.
그 판별이 §2-6 이고, branch 를 세션 밖으로 뺀 결과 세션의 죽음이 비-사건이 된다.

### 근거의 검증 상태

초판은 SEP 원문을 대조하지 못한 채(작성 환경에서 `gh`·WebSearch·WebFetch 차단) 작성돼 Status 를 `제안`
으로 묶었다. 이후 대조 결과:

- **[SEP-2567](https://modelcontextprotocol.io/seps/2567-sessionless-mcp) 은 실재한다** — Standards Track,
  Status Final, Created 2026-03-11. 다만 그 "Final" 은 **SEP 문서의 상태이지 스펙 릴리스 상태가 아니다.**
  이를 담은 프로토콜 버전 `2026-07-28` 은 RC(락 2026-05-21)이고, 현재 released 는 `2025-11-25` 다.
  초판이 인용한 "세션 제거" 방향 자체는 사실이나, **시한으로 읽어선 안 된다.**
- 위 transport 인용은 현행 released 스펙에서 직접 확인했다.
- 그리고 **이 결정의 1차 근거는 SEP 가 아니라 §1-1(재접속 경로) + 위 transport 조항** 이다. 둘 다
  현행 스펙과 코드만으로 성립한다. SEP 는 같은 방향을 가리키는 방증일 뿐이고, 실제로 **SEP 의 처방
  (branch=인자)은 기각했다**(§2 기각 목록).

## 4. 함의 / Consequences

- **`mcp_server_forward.md` 개정 완료** — I2(개시 출처를 채널 포인터로 + 재접속 연속성 항 추가)·
  I4(세션에 두는 것/빼는 것을 실패 방향으로 가름)·I9(tool→prompt)·§5(`capabilities.prompts` 광고,
  `prompts/list`·`prompts/get` 계약, `tools/list` 는 BOT 17종). §Open questions 의 "전환 예고" 는
  "세션 소멸 축은 닫혔다" 로 대체.
- **`quvibot.md`** — §5 "MCP 정방향 세션도 자기 branch 를 소유한다" 는 그대로 참이고 오히려 강해진다
  (소유자가 세션이 아니라 채널이므로 세션을 넘어 지속). 개정 불요.
- **코드**: `BranchContextService`(+`resolveMcpBranch`/`rememberMcpBranch`/`forgetMcpBranch`),
  `McpForwardPromptService`(신규), `McpForwardController`(prompts 배선 + pin 출처 교체),
  `McpForwardToolService`(세션 tool 제거, fork 시 포인터 기록), `McpSession`/`QuviBotAgentState`(주석).
- **테스트**: `McpForwardBranchPromptTest`(신규 8) + `McpSessionBranchPinTest`(6, branch tool 케이스 제거
  + 포인터 기록 케이스 추가) + `BranchContextServiceTest`(+3: 포인터 복원/stale/인덱스 미오염) +
  `McpForwardServerBoundaryTest`(14, prompts 3케이스 추가).
- **남은 미결 — sessionless 프로토콜 채택 시에만 발생한다.** 아래는 지금 결정할 수 없고 할 필요도 없다:
  - **매-요청 auth 재설계 (실질 난점)** — SEP-2575 로 `initialize` 가 사라지면 I5 의 2-layer(password 를
    `initialize` 한 번에만 싣고 이후 `Mcp-Session-Id` 가 신원 담지)가 성립하지 않는다. 선택지는
    (a) 매-요청 2-layer 반복, (b) 첫 요청에서 단명 토큰 발급 후 재사용 — 단 (b)가 *세션의 재발명* 이
    아닌지 답해야 한다. **어느 쪽도 아직 "소유된 결정" 이 아니므로**(`docs/adr/AGENTS.md`: ADR 엔 결정한
    것만 적는다) spec 의 open-question 으로 남긴다.
  - **프로토콜 버전 전략** — `2025-06-18` 잔류 기간, current(`2025-11-25`)로의 중간 이동 여부, sessionless
    버전 채택 시점. 서버·client 상수가 `McpForward.java`/`HttpMcpToolClient.java` 두 곳에 갈려 있어
    동시 갱신이 강제되지 않는 점도 함께.
  - **`tools/list` 연결-불변성** — 현행은 BOT 카탈로그 조립 실패 시 빈 카탈로그로 degrade 해, per-user
    사유로 목록이 달라진다. degrade 제거 vs 500 승격 중 택해야 한다. (이번 변경으로 **악화되지는
    않았다** — 오히려 조립 실패해도 항상 붙던 tool 2종이 사라져 표면이 단순해졌다.)

## 5. 의도된 비대칭 / 예외

- **branch pin 을 세션에서 걷어내지 않는다 — 정본이 아니라 *사본* 으로 남긴다.** 매 tool 호출마다
  포인터를 다시 읽지 않고 세션 pin 을 본다. 세션 수명 안에서는 pin 이 곧 포인터이고(둘을 함께 갱신),
  DB 왕복을 줄이며, 무엇보다 **세션 중 운영자가 TUI 에서 branch 를 바꿔도 안 따라가는** 성질이 pin 에서
  나온다. 즉 pin 은 캐시이자 격리막이다. 정본이 밖에 있으므로 세션이 죽어도 잃을 것이 없다.
- **`main` 을 명시 선택하면 포인터를 *해제* 한다(갱신이 아니라).** main 은 직접 write 되지 않으므로
  (I1) 포인터로 들고 있을 대상이 아니고, 해제해야 다음 write 가 새 branch 를 fork 한다. 전환 계열 중
  유일하게 `forgetMcpBranch` 를 부르는 경로다.
- **`quviContext` 는 초판에서 이미 제거됐고 되돌리지 않는다.** MCP client 는 `initialize` result 를
  모델에게 보여주지 않으므로 읽히지 않는 필드였다. "내가 어디에 쓰는가" 를 알려야 한다는 요구는
  실재하지만, 그 창구는 사람이 치는 `branch` prompt 다 — 애초에 사람이 알아야 하는 정보이기 때문이다.

## Appendix

### Changelog
- **2026-07-20 (2차, 채택·구현)** — 초판의 "branch=tool 인자" 를 **기각**하고 **채널 포인터 + 사람용
  `branch` prompt** 로 확정. 조직 원리를 "핸들이냐 세션이냐" 에서 **"branch 는 agent 가 아니라 사람이
  다루는 축"**(§2-1)으로 바꾼 것이 핵심 — 그 결과 `getBranch`/`useBranch` tool 제거, 모든 결과에 branch
  동봉(초판 §2-4) 폐기, `initialize` 의 운영자 TUI branch 자동 상속 제거가 함께 따라왔다. SEP 원문 대조
  완료(Status Final 은 SEP 문서 상태이지 스펙 릴리스 상태가 아님을 명시) + transport §Session Management
  1차 인용 추가. spec 개정·구현·테스트 착지로 Status `채택 · 구현됨`.
- **2026-07-20 (초판, 제안)** — PR #927(세션 pin)의 방향 재검토 리뷰를 받아 세션→explicit handle 전환을
  결정. branch=인자 / read-set=서버 보관의 비대칭, stale 시 fallback 금지 승계, compaction 완화(결과에
  branch 동봉)를 소유. auth 재설계와 프로토콜 버전 전략은 미결로 spec open-question 에 남김.
  SEP 원문 미검증으로 Status `제안`.
