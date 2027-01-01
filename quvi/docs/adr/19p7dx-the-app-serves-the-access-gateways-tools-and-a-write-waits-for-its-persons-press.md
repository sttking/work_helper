# 19p7dx. The app serves the access gateway's tools itself, and a write waits for its person's press — Decision Record

> Partly superseded 2026-11-17: §2 (1) and (3) for 회사 DB — the person is proved to the gateway by their own Keycloak token, not vouched for by the app with a service key and `actor` through the door. The app calls 회사 DB through mcp-fuse with the token of the speaker's own consent to mcp-fuse, which it keeps sealed; mcp-fuse holds the person's token for the gateway's company-DB resource (`/mcp/registry`), so each person connects that resource there once — the per-person connection this record chose the key to avoid. §2 (3)'s "the app's key, and `actor`" holds for GWS 도구 only. The rest stands.

> Partly superseded 2026-10-22: the registry's writes are no longer among the tools — `qplay_acts` is granted the Google tools only (§2 (13)'s list). The rest stands.

> Date: 2026-10-05
> Affects: `../spec/access_tools.md` · `../spec/mcp_server.md`(I1) · `../cp_share/deployment.md` · `server/src/modules/access-tools/` · `server/src/controllers/access-tools-mcp.controller.ts` · `server/src/config/access-tools.properties.ts` · `server/src/db/schema/access_tool_write.ts` · `server/drizzle/0046_access_tool_write.sql` · `server/src/modules/access-tools/AccessToolWriteRetention.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/webchat/chat-setup.ts`·`ChatSetupService.ts`

## 0. Summary / TL;DR

A conversation can use the access gateway's tools — the speaker's calendar, mail and Drive, and the registry's writes
(#594). The app does **not** use the per-person OAuth grant. It answers an MCP server of its own on the turn,
`access-tools` at `/mcp-relay/access-tools` with the turn's token, and calls the gateway's service door from the host
with its own key and the speaker's email. A read runs. **A write does not run when the model calls it**: the call is
stored and shown on a card, and only the speaker's press on that card makes the app perform it, with the arguments
stored when the card was made; the outcome then enters the conversation. A card is good for 24 hours and a write's row is
kept 30 days. Picked per conversation, behind a switch that is off by default, on a gateway key of its own.

## 1. Context

- **The gateway's MCP sits behind its own authorization server**, and its caller proves a person with a per-person
  grant kept by quvi (`quvi_mcp_user_grant`), bound to quvi's client. #594 asked how an app conversation uses that
  grant, under the quvi relay's rule: the sandbox holds a turn token only, never a person's grant.
- **The grant proves only "this person signed in with Google".** The app's own sign-in proves that before a
  conversation exists ([yf34q8](yf34q8-only-a-verified-daquv-google-account-gets-a-session.md)).
- **The app already reaches the gateway as "this program, for this person"**: `POST /api/v1/github-logins` carries the
  app's write key and the email the app verified.
- **The app already serves tools it answers itself** on the turn token — the preview tool, the infra server, `filebox_upload_file`
  ([zb6vj6](zb6vj6-the-app-uploads-a-sandbox-file-to-filebox-by-path.md)) — and already has a write that only a
  person's press performs: the firewall request card.
- **On the gateway's MCP, confirming a write is the caller's job** (quvi's orchestration), and the tools' own
  descriptions ask the model to confirm in words. A model that says it asked is not a control.
- The decision on #594 (2026-10-05) fixed the shape; this record is how it is built.

## 2. Decision

1. **No per-person grant.** The app neither stores nor presents one. The gateway's MCP surface and its authorization
   server stay as they are, for quvi.
2. **The app serves the tools**: one more server on the turn, answered by the app, on a turn token pinned to it. The
   sandbox holds no gateway address and no credential; the app's key stays on the app server's box.
3. **The backend is the gateway's service door** (`POST /api/v1/act/<tool>`): the app's key, and
   `actor` = the turn token's speaker. The gateway decides everything about that person — the registry gate, Google's
   answer to an impersonated call. The app holds no rule about what a person may do.
4. **The tool list is the gateway's.** The app reads the catalog of what its key is granted (name, description,
   argument schema, read or write) and offers exactly that. It keeps no list of its own; a tool granted on the gateway
   appears, one revoked disappears. A catalog it cannot read is an error, not an empty list.
5. **A read is called and answered. A write is stored and shown.** Any tool the catalog does not call a read is a
   write. Its call makes a row — conversation, speaker, tool, arguments — and a card under the conversation showing
   the tool, whose authority it runs with, and every argument. The call's result tells the model that nothing has run.
6. **Only the speaker's press runs it**, on the web chat's click route, which takes the login session. What runs is
   the row: its arguments, as its speaker. The buttons carry the row's id and nothing else; the press counts only on
   the card the app posted for that row, by the row's speaker, while the conversation is open. Leaving `pending` is
   one conditional update, so two presses cannot both run it. [취소] closes it without running.
7. **A tool with a dry run is previewed for the card.** `drive_trash_file` answers a preview while its `confirm` is
   false; the app asks for that when the model calls, shows it on the card (the file's name, not only its id), and
   sends `confirm: true` on the press. The model never sees that argument.
8. **The outcome enters the conversation** as its next message, marked as the app's notice: run and its result, not
   run and why, cancelled, or unknown. It joins a turn still running or starts one, so the model that asked answers
   the person. The card settles to the same outcome without buttons.
9. **An answer the app could not read is `unknown`** — a timeout, a lost connection, a 5xx. The write may have
   landed, so the card stays closed and nothing is retried, as for the firewall request.
10. **Picked, not default** — the setup panel offers `access-tools` and a turn attaches it only when the conversation
    picked it, as filebox ([vjcn49](vjcn49-filebox-reaches-a-conversation-through-the-apps-relay-when-it-is-picked.md)).
    A session with no setup carries what every conversation carried before
    ([qp0162](qp0162-a-conversation-picks-what-it-works-with.md)), and a person's mail was never among it.
11. **A waiting write expires 24 hours after its card was made** (decided 2026-10-05). The age is part of the
    statement that takes the row to run it, not a check before it, so a press at the limit either runs or expires and
    never both. An expired card is settled **by the press that finds it expired** — the card changes to 만료됨 with a
    line to ask again, and the conversation is told as for a cancel. There is no sweep for it: a sweep leaves a card
    that looks pressable until it next runs, and the press has to answer either way. The waiting card names the time
    it is good until.
12. **A write's row is deleted 30 days after it was made** (decided 2026-10-05), whatever became of it, by a
    daily job on the slot whose scheduler is on — the chat's own retention job is the model. The row holds the call's
    arguments. It runs whether or not the tools are switched on. A row that could still run is never among them: it
    stopped being runnable 29 days earlier.
13. **The app's key for this is a service key of its own, `qplay_acts`** (decided 2026-10-05) — not the read
    key (`q-play`) and not `qplay_github_logins`. It is granted acts and nothing else, so it is issued, rotated and
    revoked without touching the other two:
    `scripts/service_token.py issue qplay_acts --from <the app server's box>/32 --note "…" --acts company_calendar_lookup calendar_list_events calendar_create_event calendar_create_offsite gmail_search gmail_read_message gmail_view_attachment drive_search_files drive_view_file drive_trash_file resolve_user_email asset_update customer_update member_update grade_update`.
14. **Behind a switch, off by default.** `QPLAY_ACCESS_TOOLS_ENABLED` with the key and the address; while it is off the
    pick is not offered, a saved setup naming it is drawn without it, and no turn attaches the server.

### The numbers

| Value | Grade | Ground |
|---|---|---|
| 60 s for one tool call | arbitrary | A call that reads an attachment waits on Google and a model. Not measured |
| 10 s to read the catalog | arbitrary | The GitHub-login report's limit |
| the catalog is reused for 60 s | arbitrary | A turn lists the tools and then calls them; a grant change shows within a minute |
| a waiting write is good for 24 hours | decided 2026-10-05 | Decided on #1113 |
| a write's row is kept 30 days | decided 2026-10-05 | Decided on #1113; it holds arguments |
| the retention job runs at 04:40 | arbitrary | Beside the chat's own at 04:20 |

## 3. Alternatives

- **Present the person's grant through a relay**, as the quvi links do with an API key. The app would have to be a
  second OAuth client, keep a renewal credential per person, and run "MCP 계정 연결" again for everyone — to prove a
  sign-in it already has. Rejected.
- **Relay the gateway's MCP with a credential the app mints.** The gateway's credentials are unrecorded and cannot be
  taken back; the service door's keys are recorded, bound to one host and revocable.
- **Let the model confirm in conversation** (the tools' own wording, quvi's way). The confirmation would be a
  sentence the model reports having heard.
- **Pause the call until the person answers**, as `AskUserQuestion` does ([qp0058](qp0058-ask-user-question-by-deferral.md)).
  That pause lives in the live session's permission host, for one built-in tool; an MCP call held open for a person
  would be bound to the turn's token and its slot. A stored row survives the turn ending and a deploy.
- **Carry the arguments in the card's buttons**, as the firewall card carries its candidates. Those are candidates the
  person then chooses among; here the arguments *are* the write, and whatever the browser sends back would run.
- **Default on.** These tools read a person's mail and write the company's registry; a conversation that never meant
  to use them should not hold them.
- **A tool list written in the app.** Fifteen descriptions and schemas copied from the gateway, to drift.

## 4. Consequences

- **The app can ask the gateway to act as anyone.** Its key names the actor. What the app guarantees is that the
  actor is always the turn token's speaker, and for a write also the person pressing. What bounds a leaked key is the
  gateway's: one host, per-tool grants, a ledger row per call.
- **Every write costs the person one press**, even when they asked for it in the sentence before. That is the point.
- **The model is told to call a write without asking first**, against the tools' own descriptions, which were written
  for quvi. The app appends its note to each write's description and says so in the turn's hint.
- **A card left for a day has to be asked for again**, and a card older than 30 days answers a press with "no longer
  usable" because its row is gone.
- **What was asked, as whom and what became of it is gone from the app after 30 days.** The gateway's ledger keeps
  which key called which tool as whom for a year, without arguments.
- **One more key to issue and place** — `qplay_acts`, bound to the app server's box.
- **The outcome message is a turn**: it spends a run, and it reaches the model as a message in the person's place,
  marked as the app's. A conversation that ended meanwhile gets the card's outcome only.
- **A write whose arguments the gateway refuses is found out on the press**, not when the card is made: the door has
  no way to check a write without running it, except for the one tool with a dry run.
- **control-plane issues `qplay_acts`**; nothing else changes there. The key lives on the app server's box
  (`docs/cp_share/deployment.md`).
