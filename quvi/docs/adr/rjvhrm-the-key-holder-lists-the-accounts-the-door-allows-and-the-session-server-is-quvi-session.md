# rjvhrm. The key holder lists the accounts the door allows, and the session server is `quvi-session` — Decision Record

> Date: 2026-11-28
> Decision: The app answers one more tool on the server that issues quvi sessions, `quvi_ui_accounts(link)`, which lists exactly the accounts the link's door would let the UI check key enter — user id, mode, Universe and role names — so an agent chooses an account by purpose instead of guessing. The server is renamed `quvi-ui` → `quvi-session`; the tools keep their names, and `ui-browser` is unchanged.
> Rejected: an admin-session user list (the agent takes an admin session and reads the Users screen) — it needs a privileged account to find out which accounts exist, and the screen it reads is not the list of accounts the door allows · listing all accounts of the quvi — the door lets in only the allowed ones, so the list would offer accounts that are refused, and it would expose accounts nobody chose to open · keeping the name `quvi-ui` — the server only issues sessions and lists accounts, and the name reads like a tool that drives the screen, which is `ui-browser`'s job.
> Affects: [`../spec/quvi_link.md`](../spec/quvi_link.md) (I37–I39) · `ui_browser` · `server/src/modules/quvi/QuviUiSessionService.ts` · `server/src/modules/quvi/QuviUiSessionTurnService.ts` · `server/src/controllers/quvi-ui-session-mcp.controller.ts` · `server/src/modules/mcp/McpServerService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `sandbox/agent-session/` · `sandbox/ui-browser/`

## 0. Summary / TL;DR

Decided 2026-11-28. [ADR 6z758r](6z758r-anyones-agent-takes-a-quvi-browser-session-as-any-account-with-a-key-only-the-app-holds.md)
gave every person's agent a session on a quvi as any account, and a browser tool to use it. Both ask the agent for `user`, and nothing told it which accounts the door allows. Two changes, in one
record because they land together:

- **A listing tool.** quvi lists, at `GET <baseUrl>/ui-probe-accounts` with the same `X-UI-Probe-Token`, exactly the accounts
  the door would let that key enter — each with its mode (`READ_ONLY`: a session that only views, `FULL`: the account's own
  roles with writes), its Universe and its role names. The app calls it with the sealed key, directly, redirect not followed,
  under the door's 10-second limit, and answers the agent a sentence and `{link, baseUrl, count, accounts}`. The tool is
  attached exactly when the session tool is, to the same links. Which accounts appear is quvi's: an Access Admin turns
  UI 점검 on per account on its Users screen.
- **The server is `quvi-session`.** It issues sessions and lists the allowed accounts; the screen is driven by `ui-browser`.
  The model now sees `mcp__quvi-session__quvi_ui_session` and `mcp__quvi-session__quvi_ui_accounts`. The relay path is
  `/mcp-relay/quvi-session`. The earlier name and path keep working where something deployed may still use them (§2.4).

## 1. Context

- **The agent had to guess the account.** `quvi_ui_session` and `ui_open` take a quvi user id, and each account has its own
  Universe (DB Sources), roles and LLM setup, so the account matters to what a test can reach. The only advice the tool
  descriptions had was to take an admin session first and read the Users screen for the list.
- **quvi now bounds what the door lets in.** The accounts the key may enter are the ones an Access Admin has allowed on quvi's
  side, each in a mode that quvi enforces (a read-only session is refused every write and the chat and QuviBot channels; an
  admin account is never `FULL`). quvi lists them at `/ui-probe-accounts`. A wrong or missing key, a quvi without the key and a
  quvi without the endpoint yet all answer 404.
- **The listing is what the door allows, not what exists.** That is the difference from reading the Users screen: the agent is
  shown the accounts it can actually enter, and no others.
- **The name `quvi-ui` misled.** The server has two tools and neither drives a screen. A model choosing among `quvi-ui` and
  `ui-browser` had to be told which was which; the hint line and the descriptions did that work the name should have done.

## 2. Decision

1. **The listing tool, `quvi_ui_accounts(link)`.** It is answered by the app on the same server as `quvi_ui_session`, offered
   on the turns that carry that one, with the same link names as its choice. The app opens the link's sealed key for one
   request, sends `GET <baseUrl>/ui-probe-accounts` with the key in `X-UI-Probe-Token` and nowhere else, does not follow a
   redirect, and gives up after the door's 10 seconds. The key rules of ADR 6z758r §2 (2) apply unchanged.
2. **What the agent is told.** A short Korean sentence and `{link, baseUrl, count, accounts}`, each account only `user`, `mode`,
   `universeId`, `universeName` and `roles` as quvi gave them; a row that is not that shape is dropped, and nothing else a
   row carries is passed on. A 404 is said as "this quvi gives no account list (the key does not match, or it is not deployed
   yet)", an empty list as "no allowed accounts — an Access Admin has to turn UI 점검 on on the Users screen", and a
   timeout, a network error or any other status each in its own plain sentence.
3. **One log line per call** — person, conversation, link, outcome and count — never the key.
4. **The rename.** The server is `quvi-session` (path `/mcp-relay/quvi-session`, MCP name `qplay-quvi-session`). Tool names
   are unchanged and `ui-browser` is not renamed. Compatibility, chosen from what is deployed:
   - **Both names are reserved** against a registered server (`quvi-session` and the earlier `quvi-ui`).
   - **The app answers the earlier path too.** The turn token's lifetime is a turn, and a deploy lets a running turn finish on
     the old slot while the sandbox's calls reach the new one (`deploy_runtime.md` I7): a sandbox whose relay file was written
     from the earlier entry keeps calling `/mcp-relay/quvi-ui`. The same handlers serve both paths, the MCP route and the
     browser's `/session` route; nothing else was added.
   - **The sandbox daemon finds the server by either name**, the new one first, and copies its address as it stands into the
     relay file. A sandbox on the new image under an app that has not been deployed yet therefore still gives the browser its
     relay.
   - **Not covered:** a sandbox still on the earlier image under the new app. That daemon looks only for `quvi-ui`, which the
     new app does not attach, so the browser finds no relay until the sandbox starts on the new image. Attaching the server
     under both names would cover it and would give the model two copies of the same tools; it was not done.
5. **The descriptions.** `quvi_ui_session` and `ui_open` tell the agent to call `quvi_ui_accounts` first, say what the two
   modes are, and keep the warning that the quvi is a server people share. The advice to take an admin session and read the
   Users list is removed.

## 3. Alternatives

- **An admin-session user list.** The agent takes a session as an admin account and reads the Users screen. Needs a
  privileged account to exist and be allowed, takes a full session for a lookup, and shows accounts the door will refuse.
  Dropped.
- **Listing all accounts of the quvi.** The door lets in only the allowed ones; the list would offer accounts that are refused
  and would put every account's Universe and roles in front of every person's agent, not only those someone chose to open.
  Dropped.
- **Putting the listing on the browser server.** `ui-browser` holds no token of its own and asks the app only for a session;
  a listing is a lookup, and it belongs where the key's other uses are. Dropped.
- **Keeping the old name for safety.** A rename costs a compatibility shim and a sandbox image tag; the name was a source of
  confusion in every prompt that mentioned both servers. Done, with the shims of §2.4.

## 4. Consequences

- **User ids, Universe names and role names of the allowed accounts reach every person's agent.** Decided 2026-11-27: anyone
  may take a session, so anyone's agent may see which accounts exist for it. The set is bounded by an Access Admin on quvi's
  side, and no account that is not allowed is listed.
- **Until quvi serves the endpoint, the tool answers the 404 sentence.** A quvi that is not yet deployed with it, or whose key
  does not match, is indistinguishable and is said so; the session tool works as before.
- **A listing is as large as quvi makes it.** The app bounds the time (the door's 10 seconds) and not the size of the answer; an
  account list is short by construction, and a bound would be a number nobody has decided.
- **The model's tool names change.** `mcp__quvi-ui__quvi_ui_session` becomes `mcp__quvi-session__quvi_ui_session`. A
  conversation that had the old name in its history sees the new one from its next turn; nothing stored refers to the old
  name.
- **The sandbox image tag changes** with this change, because the tag covers the whole `sandbox/` tree.
