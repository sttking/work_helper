# m8qx2c. MCP 의 신원은 사람이 동의한 token 이고, chat 의 Orchestrator 는 데이터 표면의 client 다 — Decision Record

⚠️ **Partially superseded by ADR [d5wk9v](d5wk9v-orchestrator-is-a-client-of-the-data-and-report-surfaces.md)** (2026-10-22) — 결정 12: Orchestrator 는 데이터 표면 하나가 아니라 데이터·보고서 두 표면의 client 다. 보고서 표면은 `AskData` 를 갖지 않는다.

⚠️ **Partially superseded by ADR [h8c4rz](h8c4rz-user-surfaces-take-an-external-issuers-access-token.md)** (2026-10-21) — 버린 접근 "고객사 IdP 가 낸 token 을 직접 받기": 사용자 표면은 설정으로 신뢰하는 외부 발급자의 access token 도 받는다. 신원이 사람이 로그인해 client 에 내준 access token 이라는 결정과 QUVI 자체 인가 서버는 그대로 유효하다.

> Date: 2026-10-20
> 영향 도메인: mcp_server_forward · auth_and_roles · ui_ux · display_masking · custom_report · nl2sql_runtime · pipeline · chat_workspace · agent_custom_context · conversation
> 관계: [0158](0158-data-plane-is-the-nl2sql-wire-over-mcp.md) 결정 2·4(위임 헤더 신원·가상 customer)와 [sy6j5m](sy6j5m-mcp-surface-auth-follows-who-uses-it.md) 결정 1·3(사용자 표면의 위임 인증·신원 없는 session)을 **대체한다**. [8ip7y9](8ip7y9-orchestrator-calls-agents-in-turn-and-keeps-results-in-one-turn.md) 결정 1·4(NL2SQL 의 optional node·turn 안의 조회 단계)와 버린 접근 "AskData 마다 별도 workflow" 를 **뒤집는다**. [e7etyh](e7etyh-orchestrator-stays-an-nl2sql-node-and-takes-the-answer-writers-custom-context.md) 결정 1(NL2SQL 의 node 로 남긴다)을 **대체하고** 결정 2(답 작성 node 의 custom context)는 이어받는다. 이슈 #2219.

## 1. 맥락 / Context

밖의 orchestrator(Claude · ChatGPT · 고객사 자체)가 QUVI 를 데이터 층으로 붙여 쓰려 한다. 그런데 QUVI 안의 Orchestrator 는 밖과 다른 길로 데이터를 얻었다 — NL2SQL turn 안에서 조회 단계를 직접 돌렸다. 같은 질문이 chat 화면과 밖의 agent 에서 다른 경로를 타서, 우리가 매일 보는 경로가 고객의 orchestrator 가 타는 경로가 아니었다(`a2a_server.md` — 한 기능에 문이 둘이면 약한 쪽이 실질 표준이 된다).

밖의 frontier orchestrator 는 schema 를 읽고 SQL 을 직접 쓴다. 자연어로 sub-agent 에 넘기면 orchestrator 가 가진 맥락이 말로 다시 풀리며 손실된다. 데이터 표면에는 질문하기·행 넘겨보기 둘뿐이었다.

신원도 갈렸다. 데이터 표면은 api key + 매 호출 `X-Quvi-User-Id` 로 "사람을 이미 인증한 상류 시스템" 을 믿었다(0158). key 를 쥔 쪽은 어느 id 든 넣을 수 있다. 사람이 직접 동의하지 않은 채 그 사람의 이름으로 데이터를 읽는 길이다.

## 2. 결정 / Decision

### 신원

1. **MCP 의 신원은 사람이 직접 동의해 client 에 내준 OAuth access token 이다.** 위임 헤더는 받지 않는다. 익명·가상 사용자는 MCP 로 들어오지 않는다(동의는 등록된 사용자만 한다).
2. **QUVI 가 authorization server 다.** 사람을 확인하는 일은 web_quvi 의 로그인이 한다 — 비밀번호든 IdP 든. token 발급기는 QUVI 하나다.
   - 발견: protected resource metadata(RFC 9728, 표면마다)·authorization server metadata(RFC 8414). 401 의 `WWW-Authenticate` 가 그 문서를 가리킨다.
   - client 등록: Dynamic Client Registration. client id 는 저장하지 않고 서명해 담는다. Client ID Metadata Document 는 받지 않는다 — authorization server 가 client 의 HTTPS 주소를 읽으러 나가야 해서 에어갭 배포에서 서지 않는다. *(부분 대체: [r7h2vc](r7h2vc-the-authorization-server-takes-client-id-metadata-documents-from-listed-hosts.md) — 허용 호스트를 정한 배포는 받는다.)*
   - authorization code + PKCE(S256)·refresh 회전(이미 쓰인 refresh 가 다시 오면 그 권한을 거둔다)·`iss` 응답(RFC 9207).
   - 권한(사람 × client)은 text_store 에 둔다. 사람을 지우면 함께 지운다.
3. **API key 는 요청이 아니라 배포 단위로 잰다.** 표준 MCP client 는 `Authorization` 에 token 하나만 싣는다. 배포에 유효한 API key 가 없으면 token 을 내지도 받지도 않는다 — 공급자 경계(`auth_and_roles.md` I3)의 취지는 그대로다.
4. **token 은 동의할 때의 권한 속성을 든다.** MCP 호출은 그 사람의 로그인을 거치지 않으므로 접근 규칙이 읽을 값을 token 이 서명 안에 싣고 온다. client 가 보낸 속성 헤더는 버린다.
5. **운영자 표면(BOT·ALCHEMIST)은 종전의 2-layer 도 받는다.** 사용자 표면(NL2SQL·REPORT)은 token 만 받는다. 어느 표면이든 신원은 session 에 pin 되고 매 호출 다시 확인한다 — 한 MCP session 은 한 사람의 것이다.

### 무엇을 누구에게 내나

6. **제품이 표면마다 후보를 정하고, MCP Gateway 의 Tool Policy 가 사람별로 고른다.** `tools/list` 도 그 사람의 정책으로 거른다.
7. **Tool Policy 는 표면 × tool 이다.** `quvi-nl2sql:ExecuteSql` 처럼 표면 이름을 단 정책이 있으면 그것으로, 없으면 tool 이름의 정책으로 잰다. 표면 정책이 없는 배포는 종전과 같고, 표면 정책을 두면 밖의 agent 가 직접 쓰는 SQL 과 quvi 안의 agent 가 쓰는 SQL 을 따로 정할 수 있다.
8. **데이터 표면은 두 길을 함께 낸다.** 맡기기 — `AskData`(옛 `Nl2sql`, 압축한 답 + agent 가 쓴 SQL + 그 번호를 받는 도구 `usableFor`). 직접 쓰기 — 질의 agent 자리의 도구(`GetTableSchema`·`ExecuteSql`·`RetrieveCodeMapping`·분석 주제 읽기)와 `ListTables`. 어느 길을 쓸지는 client 가 고른다.
9. **밖으로는 가린 값만 낸다.** 원본을 내보내는 길은 두지 않는다.
10. **custom context 는 MCP 표준 자리로 낸다.** memory 는 `instructions` 끝에, skill 은 Skills 확장(SEP-2640)의 `skill://` 자원으로. 우회 도구를 두지 않는다.
11. **QuviBot 의 제품 skill 은 배포가 plugin 꾸러미로 낸다** — `marketplace.json` 과 zip(인증 없음). GitHub·인터넷에 닿지 않는 고객사도 MCP 가 닿는 곳이면 이 주소에 닿는다.

### Orchestrator

12. **chat 의 Orchestrator 는 NL2SQL pipeline 의 node 가 아니다.** 데이터 표면의 MCP client 다 — 밖의 orchestrator 가 타는 그 길로, 항상 실제 MCP(loopback HTTP)로 부른다. 자기 PipelineType(`ORCHESTRATOR`)을 갖고, 설정은 그 type 의 ORCHESTRATOR node 에서 읽는다 — 루프 node 와 `CONTEXT_COMPACT` 를 가진다.
13. **Orchestrator 의 token 은 동의 없이 낸다.** 그 사람은 이미 로그인해 chat 을 쓰고 있고 client 는 quvi 자신이다. 권한 행도 refresh 도 없고 15분 산다.
14. **익명 배포에서는 Orchestrator 를 끈다.** 등록되지 않은 사용자의 chat turn 은 Orchestrator 없이 돈다. MCP 서버가 꺼진 배포도 같다.
15. **Orchestrator 가 맡긴 질문은 그 답 자신의 Workflow 로 돈다.** chat 대화마다 데이터 대화(session) 하나에 잇고, 답의 표는 그 답의 좌표(`workflowId`·`index`)로 chat 답에 실린다. MCP 로 연 session 은 chat 목록에 서지 않는다.
16. **`ExecuteSql` 응답은 columns + 위치 배열 rows 다**(ADR 0039). 거부는 결과 행 자리가 아니라 `rejected` 한 칸에 온다. 이어 읽기는 `resultIndex` + `offset` 그대로이고, 밖에서는 그 번호를 MCP session 이 매긴다.
17. **보고서 dataset 은 SQL 도 직접 받는다.** 직접 쓰기가 raw SQL 을 받으므로 dataset 만 막을 이유가 없다 — 호출자 신원으로 같은 관문을 지난다.

### 버린 접근

- **유저별 API key.** API key 는 사람이 아니라 공급자 경계의 자격이다. 사람마다의 인증은 token 이 맡는다.
- **in-process adapter 로 Orchestrator 를 붙이기.** 싸지만 바깥에서만 생기는 문제(직렬화·인증·session)가 우리 화면에서 드러나지 않는다.
- **custom context 를 읽는 전용 도구(`GetCustomContext`).** 표준 자리가 있다. 확장을 아직 못 읽는 client 는 그 client 가 따라올 일이다.
- **고객사 IdP 가 낸 token 을 직접 받기.** 검증 경로가 둘이 된다. 고객사가 요구하면 그때 더한다.

## 3. 근거 / Why

축은 하나다 — **바깥이 겪을 일을 우리가 먼저 겪는다.** Orchestrator 가 밖과 같은 문으로 데이터를 얻으면 그 문의 결함이 매일 chat 에서 드러난다. 그 문의 신원이 "key 를 쥔 쪽의 주장" 이면 밖에 내줄 수 없다 — 그래서 신원을 사람의 동의로 옮겼다.

turn 귀속은 이 축 위에서 QUVI 의 문제가 아니게 된다. MCP 호출 하나가 Workflow 하나이고, 행·내려받기·보고서 출처는 그 좌표로 짚힌다. 8ip7y9 가 "AskData 마다 별도 workflow" 를 버린 이유(한 답의 표 좌표가 어긋난다)는 표마다 자기 좌표를 들게 하면 사라진다.

## 4. 함의 / Consequences

- **`mcp_server_forward.md`** — 표면의 인증 축이 "상류 인증자가 있는가" 에서 "누가 쓰는 표면인가(userSurface)" 로. §8 이 데이터 표면의 두 길·도구 목록을, 새 절이 authorization server·custom context·plugin 꾸러미를 맡는다.
- **`auth_and_roles.md`** — I3 의 표에서 MCP 칸이 token 으로, API key 는 배포 단위 관문으로. I13 에 표면 정책.
- **`ui_ux.md`** — I4 에 "agent 자리를 여는 표면은 내부 구조가 아니라 능력이다".
- **`display_masking.md`** — MCP 는 사람에게 나가는 자리다(I2a). 원본 길 없음.
- **`custom_report.md`·§8a** — dataset 이 SQL 을 받는다.
- **`nl2sql_runtime.md`·`pipeline.md`·`chat_workspace.md`** — Orchestrator 의 자리·표마다의 좌표.
- **기존 MCP client** — 데이터·보고서 표면에 위임 헤더로 붙던 client 는 OAuth 로 옮겨야 한다. `Nl2sql` 도구는 `AskData` 로 바로 바뀐다.
- **ORCHESTRATOR 의 seed 도구 셋(AskData·MakeReport·PredictOutcome)은 seed 에서 걷힌다** — 데이터 표면이 같은 이름으로 낸다.

## 5. 의도된 비대칭 / 예외

- **운영자 표면만 2-layer 를 계속 받는다.** 이미 작업자 머신에 설정된 client 를 한꺼번에 끊지 않기 위해서다. 사용자 표면에는 그런 client 를 둘 이유가 없다 — 사람마다 동의를 받는다.
- **Orchestrator 의 token 만 동의 없이 선다.** 그 client 가 quvi 자신이고 사람이 이미 로그인해 있다. 밖의 client 는 예외 없이 동의를 받는다.
- **쓰인 authorization code 는 instance 마다 기억한다.** instance 가 여럿이면 다른 instance 에서 한 번 더 쓰일 수 있지만, 그때도 PKCE verifier 를 쥔 client 만 쓸 수 있다.

## Appendix

### 미결

- 사람이 자기가 내준 권한을 보고 거두는 화면.
- MCP Gateway 화면에서 표면 정책을 묶어 보이는 방식(지금은 이름 목록에 `quvi-nl2sql:` 따위가 함께 선다).

### Changelog
- **2026-10-20** — 신규 작성.
