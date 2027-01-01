# o4wn7s. Remote directories log in as the person, and the network through the PC is one switch of the conversation — Decision Record

> ⚠️ **Partially superseded by ADR [fzkken](fzkken-remote-directories-are-attached-through-a-remote-machine-mcp-server-that-asks-the-maker-with-a-form.md)** (2026-12-22) — §2 (6): remote directories are not part of a setup or a preset; the conversation's maker attaches and detaches them while it goes on, on the chat window or on the card the remote directories server raises when the agent asks for one. The switch's place is not changed by it.

> ⚠️ **Partially superseded** (2026-11-09) — §2 (3)'s "while its link is up": a kept connection outlives the link's socket dropping and ends when the app stops the link. The rest stands.

> ⚠️ **Partially superseded by ADR [wpdbe7](wpdbe7-remote-servers-and-the-network-through-the-pc-leave-the-screen.md)** (2026-12-24) — §2 (6): the switch has no place on the screen — the person's default chat turns it on or off for a session — and the header does not show the app's link. The rest stands.

> Date: 2026-11-08
> Affects: `../spec/remote_dirs.md` · `../spec/fleet_tools.md` · `../spec/ship_relay.md` · `../spec/native_apps.md` · `../spec/mcp_server.md` · `../spec/console_chat.md` · `../spec/ui_glossary.md` · `../spec/web_auth.md` · `../cp_share/deployment.md` · `contracts/src/remote.ts` · `contracts/src/chat.ts` · `server/src/modules/remote-dirs/` · `server/src/modules/pc-net/` · `server/src/modules/mcp/` · `server/src/modules/quvi/` · `sandbox/agent-session/net-proxy.mjs` · `web/src/chat/` · `web/src/mcp/` · `web/src/servers/` · `desktop/` · `.github/workflows/native.yml`

## 0. Summary / TL;DR

Four corrections to ADR [rd7pcn](rd7pcn-remote-directories-and-the-network-through-the-pc-replace-the-via-my-pc-switch.md)
as shipped:

- **A remote directory logs in as the person's own account** on the server — the account and certificate of their own
  terminal — not as an agent account. The gateway's
  rule set judges every command, always: read-only commands run at once, anything else is approved in the app for that
  call. The `write` mode, which skipped it, is gone.
- **Tier-1 is attached the same way.** The issuer's step-up is asked once per connection, and the connection is kept for
  the conversation while the app is linked, so a command does not ask for it.
- **The network through the PC is one switch of the conversation.** On, every connection the conversation makes to an
  address that is not public — the sandbox's own, a registered MCP server's, a quvi link's — goes through the person's
  app; public addresses go direct. No per-MCP flag, no addresses registered per customer domain. The app never opens the
  company VPN, loopback, link-local or the PC's own LAN, and asks the person once per conversation and host:port.
- **Both are part of the conversation's setup**, beside its repositories, MCP servers, memory and skills: chosen before
  the first message, saved in presets. The header keeps only the app's link state.

Decided 2026-11-08, in conversation.

## 1. Context

- The feature exists so a person does not log in to their servers by hand: the agent works there for them. An agent
  account of its own (`qagent`) made it a different login with a different reach, and left
  every box without one — Tier-1 included — out of reach.
- The command rules already judge every command. With them, an agent logging in as the person runs only what the person
  could run, reads at once and everything else after the person's press — the same as Claude Code on the person's own
  machine, with the judgement and the record added. Claude Code already runs on control-plane with the person's rights,
  their credentials and open egress, judged by nothing; this path is narrower than that, so Tier-1 is not kept out on
  the ground that a command's output could leave through the sandbox's egress.
- The network through the PC shipped as addresses a manager registers per customer domain, and an MCP server reached
  through a PC by a flag on the server. Whether a conversation lends the person's PC is the conversation's decision, not
  a property of one MCP server; and what a conversation needs to reach inside a VPN is not always an MCP server — a quvi
  link, a web page or an API is the same need, and none of them could be reached.
- An MCP server reached through a PC failed on its first use: the session gives a new server about five seconds to
  answer its version probe, and opening a channel through the PC can take longer.
- The settings sat in the chat header and appeared only after the first message, so the first turn ran without them.

## 2. Decision

1. **The account is the person's.** A remote directory on an internal box logs in as the person's reach row `user`; on a
   customer `key` domain as the account the app pinned; on a `password` domain with the account the server keeps. The
   reach row's `agent_user` is not read.
2. **The gateway is always on.** There is no mode that runs a command without its verdict. "다시 묻지 않기" stays: one
   exact command, one conversation.
3. **Tier-1 too.** A host the person reaches is a host their conversation may attach. The Tier-1 step-up is asked once per
   connection; the app keeps one connection per conversation and alias while its link is up, and opens a new one (and
   asks again) when it has to.
4. **One switch, every kind of connection.** `ChatSetup.pcNet`. While it is on and the speaker's app is linked, a
   connection the conversation makes to an IP literal in a private, shared or unique-local range, or to a name that does
   not resolve to a public address where the connection starts, goes through the app; the name is then resolved on the
   PC. This covers the sandbox (its local proxy), and the app server's own connections for the conversation: a registered
   MCP server and a quvi link. While it is on and the app is not linked, such a connection is refused with words saying
   so, never sent direct instead.
5. **The PC decides what it opens.** Never the company VPN (100.64.0.0/10 and its IPv6), loopback, link-local, or a subnet
   of the PC's own non-tunnel interfaces. Any other host:port is opened only after the person approves it in the app's
   own window, once per conversation; the approvals are kept on the PC.
6. **Setup, not header.** Remote directories and the switch are in the conversation's setup sheet and its presets, shown
   as chips beside the others; the header shows the app's link state only. The app's picker is a modal of its main window.
7. **The first connection does not race the session's probe.** A turn opens the channels it will need for MCP servers and
   quvi links through the PC before the session starts its servers.
8. **Retired**: the `write` mode, the MCP server's "reached only through a PC" flag, the customer domain's net addresses,
   and the requirement of an agent account for an internal box. Their tables and columns stay one release.

## 3. Alternatives

- **An agent account per box** (rd7pcn as shipped). Rejected: it is a second login the person did not ask for, leaves
  every box without one out of reach, and adds no protection the gateway and the person's own rights do not give.
- **Every command asked on Tier-1.** Rejected: a dialog per command is not usable, and the gateway already decides what
  is asked.
- **Keep a per-MCP flag beside the switch.** Rejected: it makes a conversation's decision a server's property and leaves
  every other kind of connection out.
- **All of a conversation's traffic through the PC.** Rejected: the PC sits on the company VPN and its own LAN, and public
  traffic has no reason to leave from the person's PC. Only addresses that are not public go through it, and the PC
  refuses its own ranges.
- **Turn the switch off when the link ends** (rd7pcn). Not kept: with nothing linked, nothing passes, and the person's
  approvals on the PC still gate every new address; a preset that turns itself off would not be a preset.

## 4. Consequences

- Supersedes rd7pcn §2 (2), (8)–(11) and the `write` mode; supersedes the command gateway's §2 (6), the mode that runs every command unasked; the agent's Tier-1 refusal in the
  fleet-tools decision and the "until the sandbox-egress PR" wording go.
- control-plane's `qagent` is no longer used by q-play (control-plane#173); whether it stays is control-plane's.
- A person's sudo is reachable by the agent — after the person approves that call, as any write.
- The person's app judges every call again (decided 2026-11-08, after control-plane#173): with a copy of q-play's rule set
  that a test holds byte-identical to the server's, it runs a call at once only when q-play listed it `auto` and its own
  copy agrees, trusting only "다시 묻지 않기" given on that PC — so a wrong or compromised app server cannot run a write as
  the person unasked. control-plane's request on the same issue to ask every read on Tier-1 was declined: a read changes
  nothing, what its output could leak is no more than Claude Code already running on control-plane with the person's
  rights, and the remedy for a credential readable there is an account that cannot read it.
- A name that resolves publicly from the sandbox but means another host inside the VPN goes direct; the person reaches it
  by its address or a name that resolves only there.
- A desktop release (control-plane cuts it) carries the app's side; an older app refuses the new channel shape and
  keeps working without it.
