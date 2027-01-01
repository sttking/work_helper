# s7rp4k. 경리나라 is read with the company's one client, by the people on a list — Decision Record

> Date: 2026-10-31
> Affects: `../spec/permission_lists.md` · `../spec/claude_agent_harness.md`(I19) · `../spec/mcp_server.md`(I1) · `server/src/modules/serp/` (new) · `server/src/controllers/serp-mcp.controller.ts` (new) · `server/src/db/schema/serp_client.ts` (new, migration 0089) · `server/src/db/schema/permission_member.ts` · `server/src/controllers/context.controller.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/webchat/ChatSetupService.ts` · `web/src/mcp/McpTab.tsx` · `web/src/permissions/`

## 0. Summary / TL;DR

A conversation that picks **경리나라** gets one tool, `serp_api`, answered by the app. The app reads 경리나라 data
through the 비즈모두 커넥트 Open API with **the company's one client** (Client ID, Client Secret, the connected
companies). Two new lists on 권한 관리 decide who may do what: a **경리나라 key keeper** enters and replaces the client on
내 컨텍스트 관리, and a **경리나라 reader** may pick it in a conversation. The client never enters the sandbox, the
secret is never shown again, and the tool only reads.

## 1. Context

- **The direction was set on 2026-10-27** (daquv-core/projects#765): the 경리나라 MCP business starts by using the
  경리나라 OpenAPI from q-play, then moves to a read MCP, and finally to an action MCP.
- **The Open API's shape** (portal start guide v1.0, 2026-10-30, beta; 경리나라's OPEN API setup guide, 2026-10-29):
  - A company's administrator turns OPEN API on in 경리나라 and gets **one 사업장 연결코드 per company**, whatever number
    of 경리나라 accounts it has.
  - The developer company (데이터 사용처) registers that code on the portal, subscribes, and gets a **client**. The
    plan and the billing party are chosen there, and the billing party cannot be changed afterwards.
  - The token is OAuth `client_credentials` with Basic `<CLIENT_ID>:<CLIENT_SECRET>`, all four 경리나라 scopes
    (매출·매입·자금·기초정보 조회) and `biz_no`. **One token is one company's**, and it lasts five minutes.
  - Period APIs take at most one year. A 429 is the plan's limit. The secret expires a year after it is issued, and a
    reissue voids the old one at once.
- **No 경리나라 user is in a call**, so the data is the connected company's whole books, the same for whoever reads it.
  Per-account permissions in 경리나라 do not narrow it.
- **The company's 경리나라 accounts are held by the CEO and the business team**, and the person who deploys is
  neither. A key in the box's env would pass through the deployer and need a deploy for every reissue.
- **A registered MCP server holds one fixed header** (`../spec/mcp_server.md` I1), so it cannot renew a five-minute
  token. Flow's frame — an app server with one tool (ADR [3xmrlr](3xmrlr-flow-is-called-with-each-persons-own-key.md))
  — can.

## 2. Decision

1. **The company's one client, kept by the app.** One row holds the Client ID, the sealed Client Secret (the
   same seal as a registered server's client secret), the connected companies (사업자번호, name), who saved it and
   when. It is never in the box's env.
2. **Two permission scopes on 권한 관리, edited by the CTO** (decided 2026-10-31):
   - `SERP_KEEPER` may enter, replace and delete the client.
   - `SERP_READER` may pick 경리나라 in a conversation.
   They are separate lists, as the two reviewer lists are. Both are read at the moment of the act: the save, the
   setup, the turn and every call.
3. **Entered on 내 컨텍스트 관리 › MCP › serp.** The screen shows its form to a keeper. It shows a reader the
   connected companies and who saved the client when, and it shows nothing to someone on neither list. The Client ID
   is shown to a keeper only, and the secret to nobody. An empty secret under the same Client ID keeps the stored one.
4. **The data is the connected companies the keeper entered** (decided 2026-10-31). A call names one by `biz_no`;
   it may leave it out when there is only one. A company not entered is refused before any call.
5. **The plan and the billing party are the portal's**, chosen there by the keeper (decided 2026-10-31). The app
   holds neither.
6. **A server of the app's own**, `serp` at `/mcp-relay/serp`, in Flow's frame: its own turn token, pinned, and
   refused on any other.
   - It has **one tool, `serp_api`**, which takes a path under `/v1/`, a query and `biz_no`.
   - It makes GET calls only, never to the token path, and answers the API's status and body.
   - The app asks for a token per company, keeps it as long as the token answer's `expires_in` says, and asks again
     once on a 401.
7. **Only a conversation that picked it.** In the setup it is listed only to someone on one of the two lists. It is
   not pickable without the reader permission or while no client is saved, and the panel says which. A turn that
   picked it without them carries only a line saying which.

No number is new: the token's life is the API's own answer, and the call takes the app relays' connect timeout and no
deadline.

## 3. Alternatives

- **The client in the box's env** — the deployer would have to hold the secret, and every reissue (yearly, or after a
  leak) would need a deploy. The keeper could not change it themselves.
- **Every web admin as the keeper (공용 컨텍스트 관리)** — the least code, but it cannot be narrowed to the CEO, and
  the client reads the company's books.
- **A client per person** — the portal can issue several, but every one sees the same data (§1). Separate clients
  would separate usage and billing only, and every reader would need a portal account.
- **The reader list as the keeper list** — one list fewer, but a reader would have to be able to change the key.
- **Registering 경리나라 as a registered MCP server** — there is no MCP upstream, and a fixed header cannot carry a
  five-minute token.
- **The access gateway's tools (`ACTS`)** — they would let the company DB's roles decide who reads. But 경리나라 is an
  outside service with one shared client, and a list on 권한 관리 says the same thing in the app that already holds
  the other permissions.

## 4. Consequences

- **Whoever is on the reader list sees the connected companies' whole books.** The list is the only line, so a person
  taken off it is refused at their next call, even in a conversation already open.
- **One key for everyone.** A keeper's change applies at once to every conversation that picked 경리나라. A secret
  that cannot be opened (the sealing key changed) reads as no client until a keeper enters it again.
- **The secret expires a year after it is issued**, and nothing here warns before it does.
- **Reads only.** The action MCP stage is out of this decision.
- **The API paths beyond the guide's two examples** (`/v1/master/companies`, `/v1/sales/tax-invoices`) are in the
  portal's `문서 › API 스펙`, which needs a sign-in. The tool takes any path under `/v1/` and leaves the rest to the
  API's answer.
- **`serp` is one of the app's own server names**, so no registered server can take it.
