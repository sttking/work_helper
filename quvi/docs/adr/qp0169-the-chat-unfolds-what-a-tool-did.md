# qp0169. The chat unfolds what a tool call was given and gave back — Decision Record

> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I30) · `server/src/modules/claude/ToolDetail.ts` · `server/src/modules/claude/ClaudeStreamJson.ts` · `server/src/db/entities/workflow.ts` · `contracts/src/chat.ts` · `web/src/chat/views.tsx`

## 0. Summary / TL;DR

Under "사용한 도구", each tool's line opens onto what the call was given (the whole command, the changed lines, the
arguments) and the head of what it gave back, as plain text — the way Claude Code shows a call. Both are cut to
**20 lines or 2,000 characters**, whichever comes first, and the whole result's size is kept so the screen says
"+N줄". **An MCP tool's result is never kept**, only its size. The detail lives in the message; the turn history
(`workflow.tool_calls`) keeps the name, target and state as before.

## 1. Context

- The list showed each call's name and a one-line target and nothing else. The stream parser read `is_error` from a
  tool_result and dropped the body; the reason for a failure was left to the answer's first line.
- Seeing what a tool did, as in Claude Code, was wanted (2026-09-30).
- A tool_result is output, not prose: shell output, JSON, file contents. It is not markdown, and it can be tens of KB.
- An MCP tool here is often a DB behind quvi (사내 quvi, a person's quvi link): its result can be a company's or a
  customer's rows. Until now it stayed inside the sandbox and only the answer claude chose to write left it.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What is shown | Per call: the input worth reading (Bash's command, Edit's `-`/`+` lines, Write's content, Agent's prompt, other tools' arguments as JSON; nothing for Read·Grep·Glob·WebSearch·WebFetch·Skill, whose target already says it) and the head of the result | decided 2026-09-30 | Claude Code's shape |
| (2) The cut | 20 lines · 2,000 characters, whichever first, for input and result alike; the result's whole line and character count are kept | decided 2026-09-30 | About 60KB at most for a 30-tool turn; the screen says "+N줄" |
| (3) MCP results | Not kept — the line count and character count only | decided 2026-09-30 | Company and customer data should not be copied into the chat's store and search |
| (4) Secrets | Not masked | decided 2026-09-30 | The message is the person's own conversation (`console_chat.md` I10) |
| (5) Where it is kept | In the message's structure only; `workflow.tool_calls` drops it | — | The history needs no second copy |
| (6) How it is drawn | Plain monospaced text, never markdown | — | `#`, `*` and `|` in output would render as markup |

## 3. Alternatives

- **Show the result as the SDK gives it, rendered as markdown.** Output breaks under a markdown renderer, and an
  uncut Read or a long JSON would make each message tens of KB, rewritten on every progress update.
- **Cut 10 lines · 1,000 characters, or 50 · 5,000.** Offered; 20 · 2,000 was chosen.
- **Keep MCP results like any other.** Rejected for (3).
- **Mask token shapes (`ghp_`, `sk-ant-`, `Bearer …`) before storing.** Offered; it was judged unnecessary for
  a conversation only its person reads.

## 4. Consequences

- A turn's message grows by up to about 4KB per tool call, and every "작업 중" update carries the whole list.
- A secret printed by a shell command is stored in that person's message and found by their search.
- For an MCP tool the person sees the arguments and the size, not the rows; the answer still says what claude read.
- Messages from before this change have no detail; their lines do not open.
