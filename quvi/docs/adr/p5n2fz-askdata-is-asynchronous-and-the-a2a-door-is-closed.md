# p5n2fz. AskData 는 오래 걸려도 호출 하나를 붙잡지 않고, A2A 진입은 걷는다 — Decision Record

> Date: 2026-10-21
> 영향 도메인: mcp_server_forward · nl2sql_runtime · conversation · auth_and_roles · web_quvi · chat_workspace
> 관계: [0173](0173-nl2sql-response-lists-every-sql-and-has-no-representative.md) 결정 9(A2A v1.0 진입)와 버린 접근 (라)("비동기 창구는 A2A task 하나")를 **대체한다**. [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) 가 정한 데이터 표면의 두 길(맡기기·직접 쓰기)과 신원은 그대로이고, 맡기기의 호출 모양만 바꾼다. 이슈 #2247(A2A 의 신원 모델이 MCP 와 갈렸다)은 문이 걷혀 풀리는 대신 사라진다.

## 1. 맥락 / Context

- A2A 진입(`/a2a/nl2sql`)은 "상류 orchestrator 의 nl2sql sub-agent" 요구에 대비해 만들어 두었다(#1496). **호출은 한 번도 없었다.** 같은 능력을 MCP 데이터 표면이 `AskData` 로 이미 내고, 실제 호출자는 MCP 에 있다.
- A2A 진입의 신원은 매 요청 API key + `X-Quvi-User-Id` 위임 인증이다. m8qx2c 가 MCP 에서 그 방식을 버린 뒤 같은 능력의 두 문이 서로 다른 신원 모델을 갖게 됐다(#2247). 호출자가 없는 문의 신원 모델을 맞추는 일은 비용만 든다.
- A2A 가 quvi 에서 하던 고유한 일은 **비동기 시작과 상태 조회** 하나였다(REST 에는 두지 않기로 했다). 그런데 비동기는 서브 에이전트의 성질이 아니라 호출하는 쪽 런타임의 성질이다 — 그리고 `AskData` 는 데이터 agent 가 몇 분 걸릴 수 있는 위임이다. MCP 는 전송이 순수 요청/응답 POST 라 한 호출이 끝까지 붙잡고, client 타임아웃(보통 수십 초)은 설정값이 아니라 구조적 한계다. 타임아웃이 나도 서버는 아무도 받지 않을 답을 끝까지 만들고, 재시도는 처음부터 다시 돈다(`mcp_server_forward.md` §9 의 "장시간 tool 의 호출 수명" 항목이 이미 이 문제를 적고 있었다).
- 즉 A2A 를 걷으려면 먼저 비동기를 MCP 에 둬야 한다 — 걷기만 하면 quvi 에 비동기 창구가 없어진다.

## 2. 결정 / Decision

1. **A2A 진입을 걷는다.** `POST /a2a/nl2sql`·Agent Card(`/.well-known/agent-card.json`)·web_quvi 투명 프록시·그 전용 커넥션 풀·`a2a_server.md` 를 없앤다. 호출자가 없어 사라질 호출이 없다. A2A 규격을 요구하는 고객이 오면 그때 얇은 어댑터를 새로 놓는다(5절).
2. **`AskData` 는 짧게 기다리고 못 끝나면 핸들을 준다.** 데이터 표면의 `AskData` 는 `quvi.mcp-server.ask-wait-seconds`(기본 20초) 안에 끝나면 지금과 같은 답을 주고, 못 끝나면 `status = TASK_STATE_WORKING` 과 `workflowId`·`sessionId`·`message` 를 준다. 일은 기다리는 호출과 무관하게 계속 돈다.
3. **`GetAnswer(workflowId)` 가 같은 만큼씩 기다리며 답을 받는다.** 끝난 답은 `AskData` 가 줬을 모양 그대로(압축한 답, `usableFor` 포함)다. 못 끝났으면 다시 `WORKING` 이다. 끝난 답은 turn 의 종단 기록이 정본이라 몇 번 읽어도 같다 — 이 기록은 A2A task 기록을 그대로 옮긴 것이다(text_store 의 turn 항목, 새 table 없음, 열람자별 두 벌, 민감 컬럼은 at-rest 암호화).
4. **`CancelAnswer(workflowId)` 가 진행 중이거나 되묻는 중인 질문을 거둔다.** 진행 중인 것은 REST 의 stop 과 같이 다음 반복 경계에서 멈춘다. 이미 끝난 답은 거둘 수 없다.
5. **`GetAnswer`·`CancelAnswer` 는 `AskData` 의 Tool Policy 를 따른다.** 별도 정책 이름을 두지 않고, `tools/list` 에서도 `AskData` 와 같이 서고 같이 빠진다. 따로 막히면 맡긴 질문의 답을 못 받는다. 소유자의 `AskData` 로 시작한 turn 만 읽히고, 남의 것·`AskData` 로 시작하지 않은 turn 은 없는 것과 같은 답이다.
6. **chat 의 Orchestrator 는 client 가 끝까지 받는다.** 데이터 도구 처리부가 `WORKING` 을 받으면 `GetAnswer` 로 끝날 때까지 받아 오고(응답 시간 상한 없음, turn 의 취소가 끊는다), 끊기면 `CancelAnswer` 로 거둔다. 두 도구는 모델의 도구 목록에서 뺀다 — chat turn 은 답을 기다리는 자리라 모델이 폴링하지 않는다. 폴링 자체는 밖의 client 와 같은 MCP 호출이라 chat 이 그 결함을 먼저 겪는다.
7. **보고서 표면(`/mcp/report`)의 `AskData` 는 이번에 바꾸지 않는다.** 한 호출로 끝나는 동기 호출 그대로다(5절).
8. **`status` 의 wire 표기는 그대로다.** `TASK_STATE_*` 는 vendor 중립 표준 표기로 남고, `TASK_STATE_WORKING` 은 MCP 데이터 표면이 아직 끝나지 않은 질문에 내는 값이다. REST·WebSocket 응답에는 나타나지 않는다.

### 버린 접근

- **A2A 를 위임 문으로 정식화한다.** 호출자가 없다. 신원 모델을 이중으로 유지해야 하고(#2247), 같은 능력의 약한 문이 실질 표준이 되는 문제를 안는다. 필요가 증명되기 전에는 투자하지 않는다.
- **`AskData` 인자로 `async` 를 모델이 고르게 한다.** 호출자 안의 모델이 기본값을 정하게 되고, 느린 질문에서 동기를 고르면 타임아웃 실패가 그대로 남는다. 짧게 기다리고 못 끝나면 핸들을 주면 빠른 질문은 지금과 같이 한 번에 끝나고 느린 질문만 폴링으로 넘어간다.
- **MCP 규격의 task 요소를 쓴다.** 규격 쪽 비동기 task 는 새롭고 client 지원을 확인하지 못했다. 지금 만드는 길은 어떤 client 에서도 평범한 도구 호출 둘로 동작한다. 규격과 client 가 따라오면 이 도구들을 그 위로 옮기는 것은 별건이다.
- **`ListTasks` 에 해당하는 목록 도구를 둔다.** 잃어버린 핸들을 되찾는 도구는 도구 하나의 상주 비용을 매 대화에 문다(`ui_ux.md` I5). 지금은 `AskData` 가 준 `workflowId` 로만 읽는다(미결).

## 3. 근거 / Why

비동기는 프로토콜이 아니라 호출 모양의 문제다. 제출과 수령으로 쪼개면 호출의 수명이 작업 시간에서 떨어져 타임아웃이라는 실패 모드가 사라지고 진행·취소 통로가 생긴다. A2A 가 quvi 에서 따로 하던 일은 이 쪼갬의 표준 포장이었고, 같은 쪼갬을 MCP 도구로 내면 호출자가 이미 있는 문 하나로 모인다. 그 대가는 폴링이 호출자 몫이 된다는 것이다 — 제어 흐름이 코드가 아니라 도구 설명과 `message` 에 산다. 그래서 `WORKING` 답이 다음 걸음("`GetAnswer` 를 `workflowId` 로 부른다")과 "같은 질문을 다시 하지 말라"를 직접 말하고, `GetAnswer` 도 같은 만큼 기다려 폴링 횟수를 줄인다.

## 4. 함의 / Consequences

- **`mcp_server_forward.md`** — §8.1 에 I-D10(`AskData` 의 비동기), §8.2 의 도구 목록에 `GetAnswer`·`CancelAnswer`, §8c 에 I-O4(Orchestrator 의 폴링). §9 의 "장시간 tool 의 호출 수명" 항목은 운영자 표면(`GetOrigin`·`RunTest`)의 몫으로 좁혀 남는다.
- **`nl2sql_runtime.md`·`conversation.md`·`auth_and_roles.md`·`web_quvi.md`·`nl2sql_api_guide.md`** — A2A 진입 서술을 걷고, REST 에 비동기 시작이 없다는 것과 MCP 의 `AskData`·`GetAnswer` 를 적는다.
- **`a2a_server.md`** 는 삭제한다.
- **code** — `A2aController`·`A2aService`·`A2aProxyController`·전용 WebClient 풀이 없어지고, task 기록(`A2aTaskStore`·`A2aTaskRecorder`)은 `AskDataStore`·`AskDataRecorder` 로 자리를 옮긴다. 저장 항목의 이름이 바뀌지만(`entry=askdata`·`askDataRecord`·`askDataResponse`) A2A 호출이 없었으므로 옮길 기존 값이 없다.
- **`Nl2sqlStatus`** 의 값과 표기는 그대로다. 걷은 것은 진입이지 어휘가 아니다.
- **배포** — web_quvi 의 `app.http.a2a-pool-max-connections` 설정이 없어진다(남겨 둬도 무시된다). `AskData` 의 기다림 상한이 20초라 reverse proxy 의 읽기 타임아웃이 그보다 길어야 한다.

## 5. 의도된 비대칭 / 예외

- **보고서 표면의 `AskData` 는 동기다.** 같은 pipeline 을 부르지만 그 표면의 호출자는 저작 agent 가 데이터를 묻는 짧은 호출을 한다고 보고 있고, 같은 문제가 거기서 관측되면 같은 모양(`WORKING` + `GetAnswer`)으로 옮긴다. 두 표면의 `AskData` 가 갈려 있는 것을 알고 둔 것이다.
- **REST·WebSocket 에는 비동기 시작이 없다.** 오래 걸리는 질문을 맡기는 호출자는 MCP 데이터 표면을 쓴다 — 비동기 창구를 둘 두지 않는다는 0173 의 원칙은 창구가 A2A 에서 MCP 로 옮겨 간 채 유지된다.
- **Orchestrator 는 `GetAnswer` 를 모델에게 보이지 않는다.** 밖의 client 가 모델에게 폴링을 맡기는 것과 갈리는 한 곳이다. chat turn 은 사람이 기다리는 자리라 끝까지 받아 오는 것이 맞고, 그 폴링 코드가 밖의 client 와 같은 MCP 호출을 한다.

## Appendix

### 미결

- A2A 규격을 요구하는 고객(agent 레지스트리 편입 조건 등)이 올 때의 어댑터 — 응답 JSON·종단 기록·`workflowId` 가 그대로라 `AskData`/`GetAnswer` 위의 얇은 층이면 된다. 그때 신원 모델은 호출자의 모양을 보고 새로 정한다.
- 호출자가 `workflowId` 를 잃었을 때 되찾는 길(`sessionId` 로 그 대화의 최근 질문을 읽기 등).
- 실제 `AskData` 소요 시간 분포와 MCP client 들이 `WORKING` 을 어떻게 다루는지 — 기다림 상한(20초)과 `message` 문구를 맞추는 근거. 이 결정은 그 실측 없이 내렸다.
- MCP 규격의 비동기 task 요소와 client 지원이 갖춰지면 이 도구 둘을 그 위로 옮길지.
- `quvi.mcp-server.ask-wait-seconds` 를 배포 설정 문서(`docker-compose.yml` 상단 [MCP]·`config_binding.md`)에 올릴지 — 지금은 기본값만 있다.

### Changelog
- **2026-10-21** — 신규 작성.
