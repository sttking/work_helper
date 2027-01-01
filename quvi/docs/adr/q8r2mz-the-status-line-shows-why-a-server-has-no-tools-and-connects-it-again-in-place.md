# q8r2mz. The status line shows why a server has no tools, and connects it again in place — Decision Record

> Date: 2026-11-26
> Affects: `../spec/console_chat.md` (I40, I45c) · `sandbox/agent-session/` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `web/src/chat/McpStatus.tsx` · `web/src/chat/composer.tsx` · `web/src/chat/App.tsx`

## 0. Summary / TL;DR

ADR m3tl8q drew each server's tool count and put a [다시 읽기] in the setup's MCP section. A day later a person met a
server with no tools twice and did not know whether the app was reconnecting or why the tools were gone; the button
had never been pressed. Now the status line carries an MCP item of its own, outlined beside the setup like the
background chip: "연결 중…" while a message's servers are being connected, amber while a server needs a look. Pressed,
it opens the conversation's servers in place, each with what the server said when it refused its tool list and the
button that fixes it, and [모두 다시 연결]. The agent is given the same words.

## 1. Context

- 2026-11-26: a conversation's QuviBot connection lost every tool twice — once after moving to a branch, once after the
  person merged the branch it was pinned to. QuviBot refuses `tools/list` for a merged, closed or deleted pinned branch
  with "Ask the user to run the /mcp__quvi-bot__branch command" (quvi#7745; the behaviour itself is quvi#8002).
- Claude Code turns a refused `tools/list` into "connected, no tools" and keeps no reason. The person saw "도구 없음";
  the agent said the connection was lost and asked for a `/mcp` reconnect, which cannot help.
- The app already reads every HTTP server's `tools/list` itself before a turn (ADR ftz4q8). That read sees the refusal.
- The setup's [다시 읽기] was two presses deep (the setup sheet, then its MCP section) and was never used after its
  deploy. The app reconnects every server with each message, and nothing on the screen said so.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| (1) The reason | The words a server refused its tool list with, read by the app's own `tools/list` (a timeout says none), are kept as that server's `error` when the SDK reports it connected with no tools | decided 2026-11-26 |
| (2) Where it is drawn | An MCP item at the status line's right, outlined, apart from the setup button. Pressed, a list of the conversation's servers opens in place — state, tool count, the reason, and for a reason that names a branch command, [main 으로 옮기기] (sends `/mcp__<server>__branch main`) and [Branch 고르기…] (puts the command in the composer) | decided 2026-11-26, following Claude, ChatGPT and Cursor |
| (3) 연결 중… | From a sent message until its turn shows a step or an answer, and while [모두 다시 연결] runs, the item reads "연결 중…" and pulses | decided 2026-11-26 (the person chose the pulse on every message) |
| (4) Reconnect | [모두 다시 연결] is the setup's [다시 읽기] (ADR m3tl8q), one for all servers: a turn's credentials are one set, so one server cannot be reconnected alone | follows from m3tl8q (4) |
| (5) The agent | The hint names what a connected server said when it refused its list, cut at 300 characters, and that reconnecting does not help | decided 2026-11-26 |

## 3. Alternatives

- **A [다시 연결] on each server's row.** Not chosen: the set of turn tokens is one; reconnecting one server reconnects
  them all, so a per-row button would say something it does not do.
- **Read the reason from the SDK.** Not possible: the SDK reports a refused list as connected with no tools.
- **Pulse only when a server needs a look.** Offered; the person chose a pulse on every message.

## 4. Consequences

- The reason is as of the app's read before the turn (or a refresh). A server that recovers mid-turn keeps it until the
  next read.
- The branch buttons trust the server's words to name a `/mcp__…__branch` command; any server that says so gets them.
- "연결 중…" is the screen's estimate — the send until the first step — not a report from the session.
