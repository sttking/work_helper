# 0158. 데이터 평면은 nl2sql wire 를 MCP 로 낸 것이다 — 신원은 매 호출 헤더, 대화는 quvi 세션 — Decision Record

⚠️ **Partially superseded by ADR [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md)** (2026-10-20) — §2 결정 2·4: 데이터 표면의 신원은 위임 헤더가 아니라 사람이 동의한 OAuth access token 이고, 가상 customer 는 MCP 로 들어오지 않는다. 도구 `Nl2sql` 은 `AskData` 로 바뀌었다.

⚠️ **Partially superseded by ADR [0173](0173-nl2sql-response-lists-every-sql-and-has-no-representative.md)** (2026-09-26) — §2 결정 1·6·8: 도구는 `Nl2sql(question, sessionId?, workflowId?)`·`GetResultPage(workflowId, index, …)` 이고, 되물음은 같은 session 의 다음 호출이 암묵으로 잇지 않고 `workflowId` 인자로 명시해 잇는다. 응답 JSON 은 `structuredContent` + 같은 JSON 의 text block 으로 나간다. `?lro`·`/workflow/{workflowId}/result` 는 없어졌다. 신원·session·인증(결정 2~5, 7, 9, 10)은 유효하다.

> Date: 2026-09-21
> 영향 도메인: mcp_server_forward (§8 dormant 해제 · I3·I5·I5b·I8 의 적용 범위), auth_and_roles (§4 MCP 인증 contract 가 표면별로 갈린다), conversation (세션이 MCP 채널에서도 이어진다)
> 관계: [0048](0048-quvi-as-forward-mcp-server-control-plane.md) 이 관리 평면을 세우며 데이터 평면을 dormant 로 뒀다. [0077](0077-mcp-forward-surfaces-per-path-and-alchemist-exposure.md) 의 표면 축 위에 세 번째 표면이 선다. 이슈 #1496 이 착수 요구다.

## 0. 요약 / TL;DR

세 번째 표면 `/mcp/nl2sql` 에 도구 `Nl2sql(question, sessionId?)` 하나를 둔다. **이 표면은 `/nl2sql` REST wire 를 MCP 로 낸 것**이다 — 인증(api key + 매 호출 `X-Quvi-User-Id`)·권한·Universe·마스킹·대화 세션이 전부 REST 와 같고, 관리 평면의 2-layer·pin·admin floor 는 걸리지 않는다. 신원은 tool 인자로 받지 않는다.

## 1. 맥락 / Context

`mcp_server_forward.md` §8 은 데이터 평면(nl2sql capability tool)을 *"구체 요구 도착 시 착수"* 로 미뤄 두었다. 그 요구가 도착했다(#1496): 상류 orchestrator 가 사람의 발화를 받고, quvi 를 그 밑의 sub-agent 로 불러 "질문 → 답" 을 얻으려 한다. 관리 평면의 두 표면(BOT·ALCHEMIST)은 운영 조작이라 이 용도가 아니다.

§8 이 미결로 남긴 것은 둘이었다.

- **D-데이터.5 실행 auth** — 관리 평면의 D6 은 *"MCP client 는 상류 인증자 없는 직접 client"* 라는 전제에서 2-layer(키 + userId + password)를 물려받았다. 데이터 평면의 호출자는 그 전제가 반대다 — **상류가 이미 신원을 인증한 시스템**이고, 한 client 가 여러 사람을 대신해 부른다.
- **함정 C 대화 상태** — read-only sqlAgent tool 이 `Nl2sqlAgentState` 에 결합돼 있어 "stateless entry path 신설" 이 필요하다고 적혀 있었다. 그리고 후속 발화(*"아까 그 표에서 지역만 빼줘"*)를 누가 푸는가 — quvi 세션인가, 호출자의 재작성인가.

코드를 다시 읽으니 두 미결의 절반은 이미 풀려 있었다.

- `Nl2sqlService.nl2sql(userId, request, options, progressCallback)` 은 config·workflow 행·agent·state 를 자기가 만들고 거두는 **무상태 진입점**이다. RunTest 가 `future.get(hardTimeout)` → `stopWorkflow` 모양으로 쓴다. 함정 C 는 sqlAgent *개별* tool 을 노출할 때의 문제이고, capability 도구 하나에는 해당 없다.
- REST 의 신원 모델은 정확히 "상류가 인증한 시스템이 매 호출 헤더로 발화자를 알려준다" 이다(`auth_and_roles.md` §4 위임 인증). 데이터 평면 호출자가 바로 그 모양이다.
- 세션 소유 검사(`SessionService.getOrCreate`: 남의 `sessionId` 거부)와 waiting workflow 의 암묵 resume 은 이미 있다.

## 2. 결정 / Decision

1. **표면**: `/mcp/nl2sql`, `serverInfo.name = quvi-nl2sql`, `branchScoped = false`. 도구는 REST 의 두 진입에 1:1 대응하는 둘 — `Nl2sql`(`POST /nl2sql?lro=true`)·`GetResultPage`(`GET /workflow/{workflowId}/result`). 카탈로그(schema·context 읽기)는 열지 않는다 — 부르는 agent 가 없는 도구는 상주 비용만 문다(`ui_ux.md` I5).
2. **신원은 REST 와 같다** — api key 는 "이 시스템이 quvi 를 불러도 된다" 는 채널 자격이고, 발화자는 그 시스템이 상류에서 인증한 결과를 **매 `tools/call` 의 `X-Quvi-User-Id`** 로 알려준다. `initialize` 는 키만 본다. 세션(`Mcp-Session-Id`)은 신원을 담지 않는다.
3. **tool 인자에 신원이 없다.** `Nl2sql` 의 inputSchema 에 sender·userId 를 닮은 property 가 0개임을 property 테스트로 잠근다.
4. **미등록 id 의 처리는 REST 와 같다.** 등록된 사용자가 아니면 401, 기본 Universe 가 있는 배포에선 REST 와 똑같이 가상 customer. 이 표면만의 예외는 없다.
5. **권한·Universe·마스킹은 전부 그 id 의 것을 따른다.** role floor 는 customer(= `/nl2sql`). 답은 `forDisplay(role)` 로 낸다 — 다른 출구와 같다(ADR 0157).
6. **대화 상태는 quvi 세션이 쥔다.** `sessionId` 를 주면 HTTP 와 같은 `Session` 을 이어가고(소유 검사 그대로), 없으면 새 세션. MCP 전용 대화 세션은 없다. `input-required` 는 스레드를 잡지 않고 답으로 돌려주며, 같은 `sessionId` 의 다음 호출이 그 답을 이어받는다.
7. **workflowId 는 서버가 발급한다.** 호출자 인코딩(`{sender}|{uuid}` 류)을 받지도 만들지도 않는다.
8. **응답은 REST `/nl2sql`(lro) 과 같은 `Nl2sqlResponse` JSON 이다** — 같은 `forDisplay(role)`·같은 inline 임계와 `resultRef`·같은 ObjectMapper. 결과는 전부 inline 이거나 전부 lazy 이고 잘라서 일부만 내지 않는다(`nl2sql_runtime.md` I5). 큰 결과의 행은 `GetResultPage` 로 받는다. 유일한 추가는 `sessionId`. 서버측 타임아웃은 REST 와 같이 없다.
9. **도구 정의는 seed 가 아니라 코드에 둔다.** 내부 agent 가 부르지 않는 도구라 `quvi_tool` 행·노드 배선이 필요 없다.
10. **스위치는 기존 `quvi.mcp-server.enabled` 하나.** 표면별 knob 을 만들지 않는다(§6 all-or-nothing 유지).

### 버린 접근

**(가) 관리 평면의 2-layer 재사용.** 발화자마다 password 가 필요하다 — 상류 시스템이 전 사용자의 password 를 쥐게 된다. 2-layer 는 "상류 인증자가 없어서" 있는 것이고, 있는 자리에는 맞지 않는다.

**(나) 발화자별 OAuth 토큰(quvi 를 resource server 로).** 호출자가 위조할 수 없다는 장점이 있지만, quvi 에는 inbound JWT 검증기가 없어 net-new 이고, 상류 시스템에도 대리 발급이 새로 필요하다. 그리고 얻는 것이 REST 가 이미 받아들인 전제 — *키를 가진 시스템은 신뢰된 상류* — 를 다시 사는 것이다. REST 가 그 전제로 돌고 있는데 같은 능력의 다른 창구만 더 비싼 모델을 쓸 이유가 없다.

**(다) `initialize` 에 userId 를 pin.** 관리 평면이 pin 하는 이유는 password 로 비싸게 검증한 신원을 다시 안 묻기 위해서다. 1-layer 에는 그 검증이 없어 pin 이 지키는 것이 없고, 연결 하나 = 발화자 하나로 묶여 여러 사람을 대신하는 호출자가 사람마다 연결을 열어야 한다.

**(라) 호출마다 무상태(호출자가 자립 질문으로 재작성).** 재작성이 틀리면 조용히 다른 것을 묻고 quvi 는 그것을 잡을 수단이 없다. 세션은 이미 있고 소유 검사도 있다.

**(마) 신원을 `sessionId` 소유로 대신 세우기.** 세션은 대화 단위이지 권한 단위가 아니다. 둘을 겸하면 "대화 없는 첫 질문" 이 설 자리가 없다.

## 3. 근거 / Why

**결정의 축은 "상류 인증자가 있는가" 하나다.** 관리 평면(2-layer)과 데이터 평면(1-layer)이 다른 것은 표면의 취향이 아니라 호출자의 모양이다. 관리 평면의 client 는 작업자 머신의 frontier agent 라 quvi 가 유일 검증자여야 하고, 데이터 평면의 client 는 발화자를 이미 인증한 시스템이라 quvi 는 그 결과를 받아쓴다. 이 축은 `auth_and_roles.md` 가 REST/MCP 를 가른 축과 같다 — 같은 축 위에서 데이터 평면은 REST 편에 선다.

**"키를 가진 쪽이 어느 id 든 넣을 수 있다" 는 위험이 아니라 전제다.** 위임 인증의 정의가 그것이다. 이 전제를 못 받아들이는 배포는 REST 도 못 쓴다.

**세션은 대화만 담고 신원은 담지 않는다.** 그래서 관리 평면의 I3("MCP 세션 모델에선 userId 가 세션에 pin") 은 이 표면에 적용되지 않는다. 남는 세션은 프로토콜의 `Mcp-Session-Id` 뿐이고, 그것은 초기화 상태와 표면 각인만 든다.

**workflowId 를 서버가 발급해도 proxy 배포의 롤은 선다.** quvi 는 proxy `/sql` body 에 `userId` 를 이미 싣고 있고(`proxy.md` §4 — 실행 주체는 `userId`, `workflowId` 는 감사용), 그 값은 호출자 userId 그대로다(`UniverseConfigService.assemble` 이 `Setting.userId` 에 호출자를 넣는다). `{sender}|{uuid}` 인코딩은 sessionless REST 호출자가 `workflowId` 필드에 실어 보내던 것이지 quvi 의 계약이 아니었다.

**`input-required` 를 답으로 돌려주는 것은 §9 위반이 아니다.** §9 가 막는 것은 *판정이 올 때까지 스레드를 잡는* 도구다. 재질문은 사람이 다음 발화로 답하는 것이고, 그 답은 같은 `sessionId` 의 다음 `Nl2sql` 호출로 온다 — 서버는 아무것도 기다리지 않는다.

## 4. 함의 / Consequences

- **`mcp_server_forward.md`** — §8 이 dormant 에서 정착된 절이 된다. I3·I5·I5b·I8 은 관리 평면 표면(BOT·ALCHEMIST) 한정으로 좁혀지고, NL2SQL 표면의 인증·세션·응답 계약이 새 절에 선다. `McpSurface` 에 인증 모델 축(`upstreamAuthenticated`)이 생긴다 — `branchScoped` 와 다른 축이다.
- **`auth_and_roles.md`** — §4 "MCP 인증 contract" 가 관리 평면 한정이 되고, NL2SQL 표면은 "시스템 호출 (REST)" 갈래에 든다. endpoint 분류에 `/mcp/nl2sql` 가 customer floor 로 붙는다.
- **`conversation.md`** — 세션 모드의 소비자에 MCP 채널이 더해진다. 계약 불변.
- **`ApiKeyAuthenticationStrategy`** — "MCP 매처에 걸리면 손 뗀다"(I8) 가 "관리 평면 표면이면 손 뗀다" 로 좁혀진다. 매처를 표면별로 두 벌 두지 않고, 매처 하나 + 표면 enum 의 축으로 가른다.
- **web_quvi 프록시** — allow-list 에 경로 하나. nginx 무변경.
- **egress** — 고객 데이터의 답이 밖의 model 로 나간다. REST 가 이미 내는 것과 같은 데이터이고, §6 의 all-or-nothing 에 흡수된다.

## 5. 의도된 비대칭 / 예외

- **같은 채널(`/mcp/*`)에 인증 모델이 둘이다.** 관리 평면은 2-layer + pin + admin floor, 데이터 평면은 1-layer + 매 호출 헤더 + customer floor. 가르는 축은 표면이고, 그 표면을 가르는 것은 "상류 인증자가 있는가" 다. 하나로 맞추는 리팩터링은 비대칭을 없애는 것이 아니라 한쪽 호출자를 잘못 모델링하는 것이다.

## Appendix

### Changelog
- **2026-09-21** — 신규 작성. #1496 착수.
- **2026-09-22** — 초판의 발명 셋을 걷어낸다: 도구 이름 `ask_data`(spec 초안의 가칭) → `Nl2sql`; "좁은 고정 응답 모양 + 100행 자르기" → REST 와 같은 `Nl2sqlResponse` JSON + `resultRef`/`GetResultPage`(`nl2sql_runtime.md` I5 위반이었다); MCP 만의 hard timeout·미등록 id 예외 → REST 와 같게. 원칙은 처음부터 "REST wire 를 MCP 로 낸 것" 이었고 그 원칙에서 벗어난 부분이 전부 실수였다.
