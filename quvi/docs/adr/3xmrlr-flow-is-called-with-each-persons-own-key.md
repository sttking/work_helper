# 3xmrlr. Flow is called with each person's own key — Decision Record

> Date: 2026-10-19
> Affects: `../spec/claude_agent_harness.md`(I19) · `../spec/mcp_server.md`(I1) · `server/src/modules/flow/` (new) · `server/src/controllers/flow-mcp.controller.ts` (new) · `server/src/controllers/context.controller.ts` · `server/src/db/schema/flow_key.ts` (new, migration 0064) · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/webchat/ChatSetupService.ts` · `web/src/flow/` (new)

## 0. Summary / TL;DR

A person enters the Flow (flow.team) API key they issued themselves on 내 컨텍스트 관리. A conversation that picks
**Flow** gets one tool, `flow_api`, answered by the app: the app calls `https://api.flow.team` with that person's key, so
what they may see and write is Flow's answer for them. The key never enters the sandbox and is never shown again.
Reads and writes both go through; a conversation that did not pick Flow does not carry it.

## 1. Context

- **Flow has two kinds of API key** (#932). The institution's administrator key reaches everything the institution
  has, with no parameter to act as a user. The personal key, which each user issues on Flow's "내 API 키" page, follows
  that user's own permissions: a project they are not in is not visible, and a refusal is an explicit error rather than
  empty data (Flow's documentation v2.2.0, read 2026-10-18).
- **Personal keys are issued in our institution** — two people issued one each on 2026-10-19 (#932). Flow's developer
  portal lists the issuing of personal keys as a policy an administrator turns on and off.
- **Flow's MCP server accepts only OAuth.** Tested on 2026-10-19 (#932) with a personal key that answered
  `/user/projects/participants` with 200: `https://flow.team/ai/mcp` answered 401 `MISSING_BEARER_TOKEN` to the key in
  `x-flow-api-key`, and 401 `OAUTH_TOKEN_INVALID` to the key as `Authorization: Bearer`. An OAuth access token lasts an
  hour.
- **A registered MCP server holds one fixed header** ([6tq0mz](6tq0mz-what-was-in-the-repository-is-context-data-registered-mcp-and-skills-from-a-conversation.md),
  `../spec/mcp_server.md` I1) — no OAuth sign-in, and nothing that renews a token.
- **The sandbox takes per-turn credentials only as `GH_*` and `GIT_*` env** (`sandbox/agent-session/turn-options.mjs`);
  anything else a turn adds reaches it through the turn's MCP configuration.

## 2. Decision

1. **Each person's own key, never one shared key.** Who sees what is Flow's decision for that person; the app adds no
   permission rule and takes none away. Writes go out in that person's name.
2. **Entered on 내 컨텍스트 관리**, one key per person, replaced by entering another and removable. The screen learns only
   whether a key is saved and when.
3. **A server of the app's own**, `flow` at `/mcp-relay/flow`, in the frame of `youtube` and `access-tools`: its own
   turn token, pinned, refused on any other. The app reads the key at call time and puts it in `x-flow-api-key`.
4. **One tool, `flow_api`** — `method` (GET, POST, PUT, PATCH, DELETE; default GET), `path` (an absolute path on
   `https://api.flow.team`), `query` and `body`. The answer is Flow's status and body as they came. A path that would
   leave that host is refused before any call.
5. **Reads and writes both** (decided 2026-10-19). That the model writes only what the person asked is the system
   prompt's rule, as for GitHub.
6. **Only a conversation that picked it** (decided 2026-10-19). It is an MCP choice in the setup, pickable once a key is
   saved; a turn that picked it while no key is saved carries no server, only a line saying where to put one.

No number is new: the call takes the app relays' connect timeout and no deadline.

## 3. Alternatives

- **The institution's administrator key, with the app narrowing it to the speaker** — the app could find the speaker's
  Flow user by email and pass only the projects they are in, but not Flow's rules inside a project (a post's own
  visibility, private posts, encrypted comments), which the API does not give out; and every write would carry the
  key's owner as its author. The deciding of who sees what would move from Flow into the app.
- **Collecting Flow posts into the internal DB and reading them through the internal quvi** (#932, 2026-10-01) — the same
  move of the decision into the app, through the DB's policies, and no path for writes.
- **Each person registering Flow's MCP as a personal registered server** — Flow's MCP refuses the personal key (§1), and
  a registration cannot sign in with OAuth or hold a token that expires within the hour.
- **A REST relay the sandbox calls with `curl`**, as gh and git use the GitHub relay — needs a per-turn env name beyond
  `GH_*`/`GIT_*`, so a change to the sandbox image; the tool reaches the model through the MCP configuration a turn
  already renews.
- **Reads only** — the personal key's writes are the person's own; GitHub's are open on the same terms.

## 4. Consequences

- **Each person issues their own key**; without one Flow cannot be picked. If Flow's administrator turns personal keys
  off, every saved key stops working at once.
- **A write is real and in the person's name**, held back only by the system prompt's rule, as GitHub's writes are.
- **Attachments come back as names and sizes only.** A post's `attachUrl` is a flow.team web download address, and a
  personal key gets an empty HTML page there (#932, 2026-10-19).
- **No chat history.** Flow's personal API lists chat rooms and sends messages; it does not read them.
- **The key is kept as a registered server's key is** — in the app's database, never in the sandbox, never given back.
- **`flow` is one of the app's own server names**, so no registered server can take it.
