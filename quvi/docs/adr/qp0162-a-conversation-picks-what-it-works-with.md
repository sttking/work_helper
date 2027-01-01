# qp0162. A conversation picks what it works with — repositories, MCP, memory, skills — with a personal default — Decision Record

> ⚠️ **Partially superseded by ADR [a1sr86](a1sr86-a-quvis-mcp-is-registered-like-any-other-mcp.md)** (2026-12-07) — §2 (3)'s quvi link pick: a conversation picks no quvi link; a quvi's surfaces are registered MCP servers picked as `mcp:<id>`. The rest stands.

> Partly superseded 2026-09-30 by [qp0180](qp0180-a-picked-repository-brings-its-skills.md): §2 (5) — a picked repository's own `.claude/skills/` are placed too. The rest stands.
> Partly superseded 2026-09-30 by [qp0185](qp0185-preview-attaches-with-its-repository.md): §2 (3) — preview attaches only when the preview's repository is picked. The rest stands.
> Partly superseded 2026-10-02 by [k3p8vw](k3p8vw-a-new-conversation-starts-from-a-named-preset.md): §2 (6) — a person saves any number of named presets, one of them the default; `setup_default` keeps the default's setup. The rest stands.
> Partly superseded 2026-09-30: §2 (3) — the MCP section lists every quvi link the person may see and picks any number of them, not "the person's quvi link". The rest stands.
> Partly superseded 2026-12-07 by [670ft8](670ft8-a-quvi-link-no-longer-selects-a-memory-by-its-version.md): §2 (8)'s "the doc by pick or link version" — a session without a setup carries the person's pick, not a doc chosen by the link's version. The rest stands.
> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I40, I45) · `../spec/quvi_link.md` (I13, I13a, I14) · `contracts/src/chat.ts` (`ChatSetup`) · `server/src/db/schema/chat_session.ts` (`setup`) · `server/src/db/schema/user_context.ts` (`setup_default`) · `server/drizzle/0002_conversation_setup.sql` · `server/src/modules/webchat/ChatSetupService.ts` · `server/src/modules/webchat/chat-setup.ts` · `server/src/modules/webchat/ChatContextService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/orchestrator/OrchestratorSandboxService.ts` · `server/src/controllers/web-chat.controller.ts` · `web/src/chat/setup.tsx` · `web/src/chat/App.tsx` · `web/src/chat/composer.tsx`

## 0. Summary / TL;DR

A conversation picks four things — **repositories** (cloned into its sandbox, their CLAUDE.md carried), **MCP servers**
(the internal quvi, the person's quvi link), **memory** (any number of docs, shared or personal, carried whole in the
system prompt) and **skills**. [새 대화] shows the pickers where the messages will be, filled from the person's saved
default (empty when none is saved); the first message stores the pick on the conversation. The status line shows it,
and a click changes it from the next turn. A session with no pick — main, PR and notice threads, conversations from
before — carries everything as before.

## 1. Context

- Every conversation carried the same context: the quvi doc of the person's link version (or their pick), the internal
  quvi and the quvi link's tools, and every skill. The doc pick and the quvi link were per person, and the internal quvi was attached to every turn without a choice.
- Work happens in conversations of different kinds — mostly quvi, mostly q-play — and "mostly" matters: a q-play
  conversation may still read quvi's code. A quvi doc in a q-play conversation is noise every turn (2026-09-30).
- The sandbox is meant to build any company repository (#789), so the pick does not need an image per repository.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The four | repositories · MCP · memory (docs) · skills, per conversation | decided 2026-09-30 | No repository → context mapping: a person picks the docs and tools themselves |
| (2) Repositories | Any in the GitHub App's installation list, most used by this person first (counted from their conversations' picks). Cloned shallow into `<workspace>/<name>` as the speaker before the turn (the relay's env, else `gh` with the read-only token), skipped when already there; one that fails is named in the system prompt and the turn goes on. Each one's `CLAUDE.md` is imported into the conversation's `CLAUDE.md`. Picking is not a limit: others can still be cloned | decided 2026-09-30 | "위주" — the sandbox is prepared, not fenced |
| (3) MCP | The internal quvi and the person's quvi link are picked; **preview and fleet attach regardless** | decided 2026-09-30 | Preview and fleet are the app's own read and preview tools, not context |
| (4) Memory | Any number of the docs the person may see (shared, or their own), carried whole in their order. **No policy limit on the total**; one doc keeps its 60,000-character cap. The one limit is physical: the docs reach the sandbox as a single process argument, which Linux caps at 128KiB (`MAX_ARG_STRLEN`) — a pick over it is refused with what to take out, and a doc that has grown past it since is left out of the turn and named | total: decided 2026-09-30; 128KiB: constraint | The person weighs the cost when picking |
| (5) Skills | Only the picked ones are placed in the session's `skills/` (emptied first) | decided 2026-09-30 | |
| (6) Default | One saved setup per person (`user_context.setup_default`); **none saved = an empty setup** | decided 2026-09-30 | A person adds what they need rather than switching off what they do not |
| (7) Changing it | Allowed in a running conversation; the next turn carries it. The setup is part of the system prompt, so a change restarts the live session (repositories' CLAUDE.md and skills are read at its start) | decided 2026-09-30 | |
| (8) Before a setup | A session without one carries everything as before (the doc by pick or link version, both quvi MCP, every skill) | — | Main, PR and notice threads are not conversations one opens with a purpose; old conversations keep working |
| (9) The clone's time limit | The sandbox's Docker call limit (90 s) per repository | arbitrary (reused) | No new number |

This partly supersedes two earlier rules for a conversation with a setup: the doc pick is per person, and the
internal quvi is not chosen.

## 3. Alternatives

- **A repository → context mapping kept by admins.** Rejected: a person knows which docs and tools a
  conversation needs, and a mapping is one more thing to keep.
- **A total cap on memory (60,000 or 120,000 characters).** Offered; none was chosen.
- **Everything selectable, preview and fleet too.** Offered; they stay on.
- **A new conversation starting from today's carry-everything.** Offered; empty was chosen.
- **Fixed at the start.** Offered; changing it in the conversation was chosen.

## 4. Consequences

- An empty default means a new conversation has no quvi tools, docs or skills until the person picks them or saves a
  default; the panel says so where the conversation starts.
- The first turn of a conversation with repositories waits for their clones.
- Several large docs meet the 128KiB argument limit (Hangul is 3 bytes a character, so about 40,000 characters of it).
  Carrying the docs as a file in the workspace would lift it; that is a change to the sandbox image, left for later.
- A repository's `CLAUDE.md` is written for its developers' terminals and is carried as it is.
- The per-person doc pick (`/docs`, `user_context.doc_choice`) still decides for sessions without a setup.
