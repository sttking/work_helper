# m3tl8q. Each MCP server shows its tools, is read again on demand, and a tool can be turned off — Decision Record

> ⚠️ **Partially superseded by ADR [a1sr86](a1sr86-a-quvis-mcp-is-registered-like-any-other-mcp.md)** (2026-12-07) — (2) and the tool turned off on a quvi link: there is no quvi link — a quvi's servers are registered servers, drawn and turned off by their own names as any server is.

> Date: 2026-11-24
> Affects: `../spec/console_chat.md` (I40, I45) · `../spec/quvi_link.md` (I16) · `../spec/claude_agent_harness.md` (the agent session) · `sandbox/agent-session/` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/webchat/` · `web/src/chat/setup.tsx` · `web/src/chat/composer.tsx`

## 0. Summary / TL;DR

A conversation's MCP servers were drawn as "connected" or "failed" and nothing else. A server that connected and gave no
tools read as connected, and a quvi link's two servers were not drawn at all. Now every server a conversation attaches,
quvi links included, is drawn with its tool count as last read; one that gave none is a warning. The setup's MCP section
lists each server's tools, and each tool can be turned off for the conversation. A [다시 읽기] reconnects the servers
now instead of waiting for the next turn. The agent is told which servers failed or gave no tools. This follows what
Claude Code's `/mcp`, Claude's connectors, ChatGPT's connectors and Cursor's MCP settings all have.

## 1. Context

- On 2026-11-24 a conversation attached a test server's QuviBot MCP. After a Branch the connection was pinned to was
  merged, the server answered `tools/list` with an empty list and HTTP 200 (quvi#7743). The person and the agent both
  read it as a lost connection or a 401. Nothing on the screen said "connected, no tools". The quvi link was not on the
  status line's MCP item at all ("the quvi links are left out").
- The session already re-reads every HTTP server's tools before a turn and reopens itself when they changed (ADR
  ftz4q8). Only the drawing was missing, not the reconnect.
- The SDK's `mcpServerStatus()` gives each server's tools and the reason it failed (SDK 0.3.284). The session kept only
  the name and the status.
- The agent saw none of a server's tools and no sign that the server was attached, so it guessed.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| (1) What a server's state holds | Its status, its tools by the server's own names (`[]` for none), why it failed, and when it was read. Read at a turn's end and by (4), and kept with the conversation (ADR k7m2rp) | decided 2026-11-24 |
| (2) Where it is drawn | Every server a conversation attaches, by the pick it comes from; quvi links included. Under each picked row of the setup's MCP section, and a group of its own for those that attach whatever is picked. A server that failed, waits for a sign-in or gave no tools is an amber chip on the status line | decided 2026-11-24, following Claude, ChatGPT and Cursor |
| (3) Turning a tool off | Per conversation, in its setup (`disabledTools`, `mcp__<server>__<tool>`). The session takes them as deny rules when it opens, so a change reopens it between turns, as a changed prompt does | decided 2026-11-24 (per conversation, not per person) |
| (4) [다시 읽기] | Reconnects at once: the app opens a set of credentials as a watch does, puts it on the live session, records how each server stands once none is still connecting, and closes the set. Not while a turn or background work runs (ADR m7c4kq) and not without a live session — each says why | decided 2026-11-24 (immediate, over the next-turn alternative) |
| (5) What the agent is told | One line in the system prompt naming a server this turn attaches that failed, waits for a sign-in or gave no tools when last read. The reason a server failed is not carried — it can quote an address | follows from (1) |
| (6) No line in the conversation when a server's tools change | None of the products in (2) writes one | decided 2026-11-24 |

## 3. Alternatives

- **[다시 읽기] marks the server for the next turn.** No new path for credentials, but pressing it changes nothing on
  the screen, and the next turn already reconnects. Not chosen: the person asked for what the other agents do.
- **Turn tools off per person.** One switch reaches every conversation, as Claude's connector settings do. Not chosen: a
  conversation's other picks are its own and carried by presets; a per-person list would be the one pick that is not.
- **Tell the agent through the tool list alone.** Not possible: a server with no tools leaves nothing in the list.

## 4. Consequences

- A set of turn tokens now exists outside a turn, for the seconds a refresh takes (`quvi_link.md` I16). It is opened and
  closed by the same code as a watch's, and the relay checks it the same way.
- After a refresh the session holds that closed set until the next turn puts its own on — the same as after any turn.
- A change to the turned-off tools reopens the session, which waits for background work to end, as any reopen does.
- A tool turned off on a quvi link is named by the server's name on the turn, which gains the link's number when a
  conversation attaches more than one link; adding a second link leaves the first's turned-off tools on.
- The agent's line about a server is as of the last reading. A turn on which the server recovered still carries it once.
- A tool's state comes from the session's SDK, so an older sandbox image shows "connected" without a count, as before.
