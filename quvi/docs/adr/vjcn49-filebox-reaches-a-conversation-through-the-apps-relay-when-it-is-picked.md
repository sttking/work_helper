# vjcn49. filebox reaches a conversation through the app's relay, when the conversation picks it — Decision Record

> Partly superseded 2026-10-01 by [zb6vj6](zb6vj6-the-app-uploads-a-sandbox-file-to-filebox-by-path.md): §4's "nothing here hands filebox a path" — a picked turn also gets the app's `filebox_upload_file`, which takes a path in the sandbox and posts the file to filebox from the host. The rest stands.

> Date: 2026-10-01
> Affects: `../spec/claude_agent_harness.md`(I19) · `server/src/config/filebox.properties.ts` · `server/src/modules/filebox/FileboxTurnService.ts` · `server/src/controllers/filebox-relay.controller.ts` · `server/src/modules/quvi/QuviRelayService.ts` · `server/src/modules/webchat/chat-setup.ts`·`ChatSetupService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/resources/application-prod.yml`

## 0. Summary / TL;DR

A conversation can put a result into filebox, under a project, and get a batch URL back (#595). The sandbox's Claude
gets filebox's MCP as one more server on its turn, at the app's `/mcp-relay/filebox` with that turn's token — the shape
of the internal quvi relay. The relay forwards to filebox's agent door from the app
host and adds nothing: no credential, no identity. It attaches **only to a conversation whose setup picked it**. The
address is in `application-prod.yml`; a server that has the address but not the grant answers each call with "filebox is
not reachable" instead of failing silently.

## 1. Context

- **filebox serves an MCP** on its agent door (`filebox_projects`, `filebox_upload`, `filebox_retract`,
  `filebox_unretract`), and names the caller from the request's **source address**. control-plane opened that door to
  q-play-sandbox alone (measured on #595 2026-10-01: `tools/list` 200, `restricted/`·`private/` 403).
- **The sandbox cannot reach it.** The wall drops private ranges ([qp0028](qp0028-conversation-sandbox-orchestrator.md)),
  measured as a timeout from `amaaq-sandbox-net`, and turns run strict, so a server registered anywhere else does not
  attach. control-plane refuses to render an exception in the wall at filebox's address (`310d4bc`).
- **q-play-staging is not granted** — it would read production customer files, which is its own decision. The app does
  not know which box it is on: staging may run the prod profile.

## 2. Decision

1. **A relay, `/mcp-relay/filebox`**, on the frame the quvi relays use (the token check, the header lists, the turn as the
   request's lifetime). It forwards to the configured `…/mcp` and adds no header: filebox's identity for the call is
   the box's address, `agent-q-play-sandbox`, and reads are decided by path there.
2. **The token is pinned to filebox.** The turn's filebox token carries `filebox: true`; the relay forwards nothing on a
   token without it, so another server's token for the same turn does not open filebox.
3. **Picked, not default.** The setup panel offers `filebox` beside the internal quvi. A session with no setup carries
   what every conversation carried before ([qp0162](qp0162-a-conversation-picks-what-it-works-with.md)), and filebox was
   never among it — so unlike the other MCP ids, no setup means no filebox (decided 2026-10-01).
4. **The address is the app's configuration**, `qplay.filebox.mcp-url`, set in `application-prod.yml` (decided
   2026-10-01). Blank turns the pick off on that server.
5. **Unreachable is an answer.** When the upstream cannot be reached, a JSON-RPC request gets a JSON-RPC answer naming
   the cause — a tool call an error result the model reads, anything else an error — rather than a bare 502. That is
   what a staging turn sees, after the relay's 10 s connect limit.

## 3. Alternatives

- **Every turn, like the fleet facts.** Uploading is a write that leaves an immutable batch under a shared project; a
  conversation that never meant to use it should not hold it. Rejected.
- **The address in the deployed env file only.** control-plane renders nothing for it (#595), so nobody would set it.
- **Ask for staging's grant.** It reads production customer files; that is a separate decision, not this change's.
- **A box-level MCP registration on q-play-sandbox.** A user-scope entry in a slot directory travels into every sandbox
  that mounts it; control-plane set `filebox_mcp_client: false` for that reason.

## 4. Consequences

- **The uploader is the box**, `agent-q-play-sandbox`, not the person. Recording the person as well needs a filebox change
  first (an on-behalf-of header the relay would set from the token), then a control-plane pin bump.
- **A file travels inside the tool call**, base64 in `filebox_upload`'s arguments (filebox caps it at 48 MB). The model
  writes those bytes out itself, so in practice this suits small results; nothing here hands filebox a path.
- **On staging the pick is offered and every call fails** with the sentence above, after the connect limit.
- **The one thing the wall cannot stop** is the app editing the host's rules at run time (its slots hold `NET_ADMIN` on
  the host network); control-plane's nightly audit reports that, it does not prevent it.
