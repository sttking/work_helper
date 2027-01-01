# w8pc3r. 내 PC 경유: a conversation's switch lets its agent reach through the person's own app — Decision Record

> ⚠️ **Superseded by ADR [rd7pcn](rd7pcn-remote-directories-and-the-network-through-the-pc-replace-the-via-my-pc-switch.md)** (2026-11-08), except §2 (7)–(8) — the switch, its routes and its live signal retire. A conversation keeps 원격 디렉토리 (servers it works on, each command judged by q-play's rules) and PC 경유 네트워크 (connections to picked customer addresses through the person's app) instead, both only while the speaker's app is linked. The MCP channel of §2 (7)–(8) stands: a server reached through a PC is reached that way whenever it is picked in the conversation and the speaker's app is linked on the slot.

> ⚠️ **Partially superseded** (2026-11-08) — §2 (6): with the switch on, only a call q-play's built-in rules find a read-only command runs unasked; any other is asked of the person in the app for that call. The switch, its life with the link and the MCP path stand.

> Date: 2026-11-07
> Affects: `../spec/ship_relay.md` (I7, I16–I19) · `../spec/fleet_tools.md` · `../spec/native_apps.md` · `../spec/mcp_server.md` · `../spec/console_chat.md` · `server/src/modules/pc-route/` · `server/src/controllers/pc-route.controller.ts`·`ship-relay-mcp.controller.ts`·`fleet-mcp.controller.ts`·`relay.controller.ts`·`console-events.controller.ts`·`context.controller.ts`·`quvi-link-console.controller.ts` · `server/src/modules/ssh/RelayLink.ts`·`NativeRelayGateway.ts` · `server/src/modules/mcp/` · `server/src/modules/quvi/QuviRelayService.ts` · `server/src/modules/ship-relay/ShipRelayService.ts` · `server/src/db/schema/pc_route.ts`·`relay_call.ts`·`mcp_server.ts` · `contracts/src/pcRoute.ts`·`ssh.ts` · `web/src/chat/` · `web/src/mcp/` · `web/src/shell/live.ts` · `desktop/`

## 0. Summary / TL;DR

Each conversation has, per speaker, a switch **내 PC 경유** ("via my PC"). While it is on, that conversation's agent
reaches — through the speaker's own desktop app and that PC's VPN — what is declared centrally: customer servers (the
ship relay's tools), internal boxes (the fleet tools) and MCP servers registered as "reached only through a PC". While
it is off, every one of those calls is refused from that conversation, with words that say how to turn it on.

- **Off by default.** Only the conversation's own person turns it on for themselves, and only while their desktop app's
  relay link is up.
- **It replaces the per-call approval while on.** A relay call made with the switch on is marked `auto`, and the app
  runs it without asking, in a running list with [지금 모두 중지].
- **It turns itself off when the link ends** — the app quit, the PC slept, the network dropped, a deploy — and the
  console page is told. Turning it on again is the person's act.
- **It decides reachability only.** Who reaches a customer server or a box stays control-plane's declaration, a
  domain's agent switch stays the domain's, and an MCP server's key or OAuth is unchanged.
- **The connection is the app server's, never the sandbox's**: sandbox → app server → the person's PC → the declared
  address. For an MCP server, TLS is end to end between the app server and the MCP server, and the app opens a channel
  only to the host:port the person confirmed once for that server.

Decided 2026-11-07, in conversation.

## 1. Context

- The ship relay and the fleet tools
  already let a conversation's agent act through the speaker's desktop app. The first asks a person per call; the second
  asks nobody, gated by kill switches.
- A session of work on a customer server is many calls. Approving each in a dialog trains a person to press 승인 without
  reading. What a person can really decide is "this conversation may use my PC now", not "this `ls` may run".
- Some MCP servers a team needs are inside a customer's VPN. The app server cannot reach them; the person's PC, on that
  VPN, can. The registered-MCP relay (ADR [6tq0mz](6tq0mz-what-was-in-the-repository-is-context-data-registered-mcp-and-skills-from-a-conversation.md))
  already keeps the key out of the sandbox.
- A conversation keeps running while its person is away. Whatever reaches into a customer network through a PC should
  stop when the person is no longer at it.

## 2. Decision

1. **A switch per conversation and person.** One row (conversation, person, device) is on; no row is off. The default
   is off. The switch is read and written by the chat header (`GET`/`POST /webchat/sessions/:id/pc-route`), only for
   the person's own open conversation.
2. **Only while the app is linked.** Turning it on needs a relay link of the person's open on the slot; the newest
   link's device is recorded. With no link, with no conversation yet, or with nothing to reach, it cannot be turned on,
   and the header says why.
3. **What it reaches**, shown in the header: the conversation's picked MCP servers registered as reached only through a
   PC that the person may see, the customer domains control-plane declares the person to reach whose agent switch is on,
   and the person's fleet boxes. Nothing in the list is a grant; each call still asks its own gates.
4. **Off by itself.** When the device's link ends, every switch on through it is turned off and the console is told
   (`pc-route` signal). A device linking again clears what it left on, so a link that ended without a close (a slot that
   died) leaves nothing on behind it. The app's tray [지금 모두 중지] turns off every switch of the person
   (`POST /native/pc-route/off`).
5. **Gates.** With the switch off, `ssh_exec`, `sftp_list`/`read`/`write`, `ship_send` and `fleet_exec` make no call,
   and a call to an MCP server reached through a PC is answered and not sent. `ship_prepare` and `ship_job_status`, which
   touch only the app server, and `fleet_hosts`, which reads, stay as they were. The domain's agent switch, the reach and
   the fleet switches are asked as before.
6. **The switch stands in for the per-call approval.** A relay call made while the switch is on is stored `auto`. `GET
   /relay/pending` lists it `auto: true` while its conversation's switch is still on; the app runs it without asking and
   shows it in its running list, and decides it with `approve: true` and its device as any call. A call made with the
   switch on and listed after it went off is asked as before. A fleet call is taken up only while its conversation's
   switch is on; taken up after, it is closed as not run.
7. **MCP over the PC.** A registered MCP server has a flag, reached only through a PC. Such a server is always given to
   the sandbox through the app's relay, key or none. The relay then opens a channel through the speaker's link (`open`
   with `mcp: {id, name}` and no domain) to the server's address host and port (443 / 80 when it names none), and speaks
   HTTP over it — for `https`, TLS made on the app server with the address's host as the name the certificate must carry.
   The relay's header rule, the key or the person's OAuth token, the streaming answer and the cut when the turn's token
   is revoked are the same as for any registered server. The channel closes with the request.
8. **The app opens an MCP channel only to the host:port it pinned for that server**, which the person confirmed once in
   the app's own window, and only straight from the PC.

## 3. Alternatives

- **Keep a per-call approval and add the MCP path.** Rejected: many approvals per session make the approval a reflex,
  and an MCP call cannot wait minutes for a dialog.
- **A switch per person, not per conversation.** Rejected: one conversation working on a customer must not lend the PC
  to every other conversation of the same person, some of which may be reading untrusted text.
- **Give the sandbox a network path to the PC (a tunnel or a SOCKS port).** Rejected: a sandbox with a raw path into a
  customer network could send anything there. Through the app server only an MCP request to the one registered address
  passes, under the relay's header rule, with the key added outside the sandbox.
- **Let the PC terminate TLS and forward plaintext.** Rejected: the PC would see the key and every answer. With TLS end
  to end the PC relays bytes it cannot read, and cannot stand in for the server without its certificate.
- **Keep the switch on across a reconnect.** Rejected: a link that ended may mean the person left, and the switch must
  not outlive them. Turning it on again is one click.
- **New authentication for MCP servers reached through a PC.** Rejected: the server is the same registered row with the
  same key or OAuth; the flag decides only how it is reached.

## 4. Consequences

- A person who leaves the app open with the switch on lets that conversation act through their PC unasked, within the
  gates. The running list and [지금 모두 중지] are the brake; the switch's limit is the link's life.
- A deploy turns every switch off (the relay socket closes, `native_apps.md`), and people turn them on again.
- The switch is per slot's link: a call made on a slot that does not hold the device's link sends no MCP request (it
  says the app is not linked here), while relay calls, which the app reads from the database, are unaffected.
- An MCP server reached through a PC is refused in every conversation whose switch is off — including scheduled turns
  with nobody at the PC.
- OAuth for such a server is negotiated by the app server directly, as for any registered server: discovery, consent and
  token exchange work only where the authorization server is reachable from the app server. A server whose authorization
  server is itself only inside the customer's VPN is not served by this decision.
- TLS verification uses the app server's trust store: a server inside a customer's VPN with a certificate from a private
  authority fails to connect, and nothing here adds a trust exception.
- The `ship` relay calls of a domain whose person never turns the switch on can no longer be made by the agent at all —
  the per-call approval path is not offered without the switch.
