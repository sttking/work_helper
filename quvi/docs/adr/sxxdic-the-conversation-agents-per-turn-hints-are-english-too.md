# sxxdic. The conversation agent's per-turn hints are written in English too — Decision Record

> Date: 2026-10-29
> Affects: `../spec/app_prompt.md` (I10) · `server/src/modules/*/*TurnService.ts` · `server/src/modules/quvi/QuviLinkService.ts` · `server/src/modules/mcp/McpServerTurnService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `sandbox/agent-session/session-core.mjs`

## 0. Summary / TL;DR

- [hl0lfm](hl0lfm-prompts-are-written-in-english-and-each-states-its-output-language.md) left out the per-turn
  hints that tell the conversation agent which tools and memories it has. They are now written in English as well.
- Covered: every line the app adds to the conversation agent's system prompt (internal quvi, quvi connections,
  registered MCP servers, preview, firewall and fleet, filebox, GWS tools, YouTube, docmill, Flow, GitHub, the
  memory and setup lines, the auto memory line), the "working repositories" block the app appends to the
  conversation's `CLAUDE.md`, and the preamble of the answers carried as a message after a session restart.
- Not covered: memories people write (공용 common…), MCP tool descriptions, and the text a tool returns, which the
  agent is told to pass on to the person as it is.
- A screen label the hint tells the agent to point the person to keeps its Korean name with the English one beside
  it, such as `내 컨텍스트 관리 (My context)`.

## 1. Context

- hl0lfm translated the prompts and left the hints in Korean to keep its scope to the prompts. Its own context says
  why that matters: a Korean instruction pulls the answer into Korean.
- The hints make up most of the conversation agent's system prompt. In a turn with internal quvi, two repositories,
  preview, firewall, fleet, filebox and GitHub attached (2026-10-29), everything between the English speaker line
  and the English closing rules was Korean.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| What is translated | Every system-prompt line built by a `*TurnService`, `QuviLinkService` and `McpServerTurnService`; `OrchestratorTurnService`'s memory, setup, missed-repository and auto memory lines; the `CLAUDE.md` block of working repositories; `answersAsText` in the session core | decided 2026-10-29 |
| What is not | Memories people write; MCP tool descriptions; a tool's own result text (an `UNREACHABLE` message and the like) — the agent passes it on as it is, so it is text the person reads | decided 2026-10-29 — the scope is what the agent reads as instructions |
| A screen label inside a hint | The Korean label with the English label in parentheses | the person may use either 화면 언어; the agent quotes the one that matches their language |
| The output language | Unchanged — the conversation's answer follows the language the person writes in (hl0lfm) | |

## 3. Alternatives

- **Leave the hints in Korean and rely on the output-language line.** Rejected: hl0lfm found that a Korean
  instruction pulls the answer into Korean even beside a language line, and the hints are the larger part of the prompt.
- **Translate the tool result texts too.** Rejected: the agent relays them to the person word for word, so they are
  text a person reads, and a person writing Korean would get English.

## 4. Consequences

- The conversation agent's system prompt changes, so each live conversation session reopens once (resuming) on its
  next turn — the system prompt is part of the session's restart key.
- A person may be told a screen label in both languages; the agent is expected to quote the one that matches the
  person's language.
- The tests that assert hint wording now assert the English sentences.
