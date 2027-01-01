# rd7pcn. Remote directories and the network through the PC replace the 내 PC 경유 switch — Decision Record

> ⚠️ **Partially superseded by ADR [fzkken](fzkken-remote-directories-are-attached-through-a-remote-machine-mcp-server-that-asks-the-maker-with-a-form.md)** (2026-12-22) — §2 (1)'s doors: besides the chat and the app's picker, a remote directory is attached when the agent asks through the remote directories server's tool and the maker confirms the server and directory on the card; the rest stands.

> ⚠️ **Partially superseded by ADR [o4wn7s](o4wn7s-remote-directories-log-in-as-the-person-and-the-network-through-the-pc-is-one-switch-of-the-conversation.md)** (2026-11-08) — §2 (2) and the `write` mode: there is no mode that runs a command unasked, and q-play's rules judge every one; §2 (1)'s conditions for a fleet box — an agent account and tier 2 or more — and its place in the chat header: a remote directory logs in as the person's own account, on a box of any tier (Tier-1 after the issuer's step-up, once per connection the app keeps for the conversation), and both settings are parts of the conversation's setup; §2 (8)–(10): the network through the PC is one switch of the conversation for every connection to an address that is not public — the sandbox's, a registered MCP server's, a quvi link's — with no addresses registered per domain and no per-MCP flag, the PC refusing the company VPN, loopback, link-local and its own LAN and asking once per conversation and host:port, and the link ending does not turn it off; §2 (11)'s [지금 모두 중지] turns the network off and closes the kept connections, with no `write` to turn back. The 내 PC 경유 and personal fleet switches stay retired; the sandbox's `ssh` and `scp`, the approval window, 물어봤어야 해요 and the waits stand.

> Date: 2026-11-08
> Affects: `../spec/ship_relay.md` · `../spec/fleet_tools.md` · `../spec/native_apps.md` · `../spec/mcp_server.md` · `../spec/console_chat.md` · `../spec/ui_glossary.md` · `../cp_share/deployment.md` · `server/src/modules/remote-dirs/` · `server/src/modules/pc-net/` · `server/src/modules/ship-relay/` · `server/src/modules/fleet-tools/` · `sandbox/` · `web/src/chat/` · `web/src/servers/` · `desktop/` · `contracts/src/remote.ts`

## 0. Summary / TL;DR

The person's desktop app, on a PC with the customer's or the company's VPN, was meant to do two different things for a
conversation's agent, and one switch (내 PC 경유, ADR
[w8pc3r](w8pc3r-via-my-pc-a-conversations-switch-lets-its-agent-reach-through-the-persons-app.md)) did both. They are
now two settings in the conversation:

- **원격 디렉토리** — servers the agent works on, each a server and a directory on it under an alias. In the sandbox the
  agent types `ssh <alias> '<command>'` and `scp`, as if it had logged in; the app server and the person's app do the
  authentication and the route. The sandbox gets no network path: each command is a tool call.
- **PC 경유 네트워크** — connections from the sandbox to listed customer addresses (an API, an MCP server, a web page
  only the VPN reaches) go through the person's app. Everything else leaves the sandbox as before.

Every command is judged by q-play's rule set:
read-only commands run at once, the rest is approved or refused in the app's own window, one call at a time. Both work
only while the speaker's app is linked.

Decided 2026-11-08, in conversation.

## 1. Context

- 내 PC 경유 lent the person's PC to one conversation for everything at once: every customer domain the person reaches
  whose agent switch is on, every fleet box and every MCP server marked as reached through a PC. The conversation could
  not say which server it works on, and the agent had to name a domain and a path on every call.
- The agent's tools were MCP calls that answered "nothing has run, the result comes as a message". A session of work on
  a server is many calls, and every result arrived as a new turn.
- Reaching a service inside a customer's VPN — an API, or a quvi whose MCP is served there — is not running a command on
  a server. It needs a network path to one address, not a shell; and a conversation may need it with no server attached.
- The ship relay's tool-call model and ADR w8pc3r refused any network path from the sandbox into a customer network: a sandbox with a raw path
  could send anything anywhere there. The registered-MCP relay was the one exception, one address per server.

## 2. Decision

**Remote directories**

1. A conversation keeps, per speaker, a list of remote directories: an alias, a host (a customer domain or a fleet box,
   by control-plane's name), a directory and a mode. They are added and removed from the chat header, or from the desktop
   app's own picker, which lists the host's directories through the app; the console page never lists a customer's
   directory itself (`ship_relay.md` I12). A host can be attached only while the person may use it: reach, and for a
   customer domain its agent switch; for a fleet box an agent account and tier 2 or more.
2. **Mode.** `read` (the default): commands judged read-only run at once, the rest is asked. `write`: every command runs
   at once — offered only where the agent logs in with an account of its own. When the speaker's app
   link ends, every `write` turns back to `read`.
3. **In the sandbox**, `ssh <alias> '<command>'`, `ssh <alias>` with the command on stdin, and `scp <alias>:<path> <local>`
   / `scp <local> <alias>:<path>` are q-play's own commands. They call the app server with the turn's token, and wait for
   the outcome: the command's output and exit status come back as the command's own. A command starts in the directory;
   `scp` stays inside it. A file comes into the sandbox up to 20 MB, and goes out up to 20 MB (decided 2026-11-08 — the
   same as a chat attachment).
4. The waits stay those of a relay call: 10 minutes for a decision, 30 for a result. If the sandbox's command
   gives up before the outcome, the outcome is told to the conversation as before.
5. The agent's MCP tools `ssh_exec`, `sftp_list`, `sftp_read`, `sftp_write` and `fleet_exec` retire. `ship_prepare`,
   `ship_send`, `ship_job_status` and `fleet_hosts` stay.

**The approval**

6. A call that is asked opens the app's own approval window: where (alias, host, directory, account), the whole command
   with the parts that made it asked marked, and each reason with its source (q-play's rules, or the server's "항상
   승인받기"). The person approves or refuses; a refusal may carry words, which come back to the agent as the command's
   outcome. "Do not ask again for this exact command in this conversation" remembers that one string, never a pattern.
   No default key and no "approve all".
7. There is no separate feedback on the verdict: an approval or a refusal of an asked call is the record. A call that ran
   at once has no decision, so it carries one action, **물어봤어야 해요**, in the app's tray and in the conversation.

**The network through the PC**

8. A manager registers, per customer domain, the addresses only the VPN reaches (a name, a host, a port). An address in
   the company's VPN or a private range of the PC's own network is refused.
9. A conversation keeps, per speaker, a switch and the picked addresses among those of the domains the person may use.
   On, the sandbox's proxy sends a connection to a picked `host:port` to the app server, which opens a channel through
   the speaker's app link to that address; the app opens it only to an address the person confirmed once on that PC, and
   relays bytes. Any other connection leaves the sandbox directly. TLS is between the sandbox and the address: the PC and
   the app server see bytes they cannot read. The switch turns off when the speaker's app link ends.
10. An MCP server registered as reached through a PC is reached that way whenever it is picked in the conversation and
    the speaker's app is linked; it needs no switch of its own.

**Retired**

11. The 내 PC 경유 switch and its routes. The person's own fleet switch — a person attaches a box or does not; the CTO's
    switches per person and per box stay. The app's [지금 모두 중지] stops what runs, turns the network off and turns
    every `write` back to `read`.

## 3. Alternatives

- **Keep one switch** for servers and networks. Rejected: a conversation that needs one API inside a customer's VPN would
  lend its agent every server the person reaches, and one that works on one server would open every network.
- **A real ssh, or a tunnel, from the sandbox to the server.** Rejected: it gives the sandbox a network path to the
  server and puts a credential where the agent runs. A shim that sends each command as a tool call keeps the judgement,
  the record and the account on our side.
- **Route all of the sandbox's traffic through the PC.** Rejected: the PC sits on the company VPN, on its own local
  network and on every customer VPN it has; the sandbox would inherit the person's whole network position. Only picked
  addresses go through it.
- **The app server speaks each protocol for the sandbox** (an HTTP tool, a DB tool, as the registered-MCP relay does).
  Rejected for the general case: every protocol is new work, TLS ends on the server, and a private certificate or an
  authorization server inside the VPN breaks it. A byte channel to a picked address serves any client unchanged.
- **List a customer's directories in the console page for the picker.** Rejected: the page must not run anything on a
  customer server; the app draws its own picker.
- **A separate feedback control on every verdict.** Rejected: the decision already says whether asking was right; only a
  call that ran at once lacks one.

## 4. Consequences

- Supersedes ADR w8pc3r but its §2 (7)–(8) MCP channel, which §2 (10) keeps; partly supersedes the rule that the app opens no network path (the
  sandbox gets a byte path to picked customer addresses through the person's app) and the person's fleet switch
  (`fleet_exec`).
- The rule "never give a sandbox a path into a customer network" becomes "only to an address a manager registered, the
  person picked in the conversation and confirmed on their PC, through their app while it is linked".
- The sandbox's proxy reaches the app server over a WebSocket path of its own; the edge must pass it as it passes
  `/native/relay` (`../cp_share/deployment.md`).
- An API's key, if it needs one, is in the sandbox, as for any API the agent calls directly. A service whose key must
  stay out of the sandbox is registered as an MCP server instead.
- A link lives on one slot. Each slot keeps a shared record of its links, so a command that lands on the other slot is
  made while the speaker's app is linked on either; a connection that lands on the other slot is answered that the app
  is not linked there, as for the MCP channel.
- The desktop changes ship only with a desktop release, which control-plane cuts. Until then an older app,
  which does not say it runs remote calls, is listed none — a command waits and expires — and refuses a network
  channel, which names no domain it pinned.
