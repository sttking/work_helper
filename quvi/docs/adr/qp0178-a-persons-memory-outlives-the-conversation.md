# qp0178. A person's memory outlives the conversation — Claude's own memory, kept per person in the DB — Decision Record

> Partly superseded 2026-10-02 by [szx74h](szx74h-auto-memory-is-a-section-of-my-context-management.md): (2) — the files are edited in a section of 내 컨텍스트 관리, not on a 더보기 screen. The rest stands.
> Partly superseded 2026-10-22 by [m8k2vq](m8k2vq-the-memory-section-shows-what-the-next-conversation-loads.md): (4)'s "25KB" is 25,000 characters (JS string length, not bytes), whole lines, after the first 200 lines — measured; the screen now shows the cut.
> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I45a) · `server/src/db/schema/person_memory.ts` · `server/drizzle/0011_person_memory.sql` · `server/src/modules/chat/PersonMemoryService.ts` · `server/src/modules/chat/person-memory.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/orchestrator/OrchestratorSandboxService.ts` · `sandbox/agent-session/turn-options.mjs` · `server/src/modules/webchat/chat-setup.ts` · `server/src/modules/webchat/ChatSetupService.ts` · `contracts/src/chat.ts` (`ChatSetup.personMemory`) · `server/src/controllers/memory.controller.ts` · `web/src/memory/Memory.tsx` · `web/src/chat/setup.tsx`

## 0. Summary / TL;DR

Claude Code's auto memory — the files Claude writes to remember a person's corrections — is kept **per person in the
DB** and moved in and out of the conversation sandbox around every turn: laid before it, taken back after it. Claude
Code's own behaviour is unchanged; only where its memory directory is (`autoMemoryDirectory`) is set. A conversation's
setup can turn it off. The person reads, edits, adds and deletes the files on a console screen, 내 메모리. No limit.

## 1. Context

- #825 (2026-09-30): a rule taught in one conversation ("이슈 답을 확인할 때는 연결된 PR 까지 본다") was gone after
  `/clear`, although Claude had said it saved it to memory. A conversation's Claude state — memory included — lives in
  the session's own volume (ADR qp0051, ADR qp0048), so each conversation started with an empty memory directory. The
  sandbox still told Claude its memory was persistent, so the promise was false.
- The personal docs of ADR qp0162 already carry text a person writes into every turn, but Claude cannot write them,
  so a correction given in conversation still needed the person to copy it.
- Measured 2026-09-30 with Claude Code 2.1.284: `--settings '{"autoMemoryDirectory":…}'` — the flag-settings path the
  Agent SDK's `settings` option takes — moves the memory path in the system prompt to that directory, and
  `{"autoMemoryEnabled":false}` removes the memory section. Memory writes are plain `Write`/`Edit` calls to that
  directory; there is no memory tool to intercept.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Where it is kept | The DB (`person_memory`, one row per file, by person and path), moved in and out of the sandbox around each turn | decided 2026-09-30 | The console reads it, it survives sandboxes and slots, and a conversation sees another's change at its next turn, not in the middle of its own |
| (2) The console | 내 메모리 (더보기): read, edit, add, delete — the person's own files only | decided 2026-09-30 | The person must be able to see and remove what a conversation (or a prompt injection in one) left |
| (3) Per conversation | The setup (ADR qp0162) can turn it off; a setup without the field, and a session without a setup, have it on | decided 2026-09-30 | Off, the session has no auto memory at all, so Claude does not promise to remember |
| (4) Limit | None on size or number. Claude Code itself reads only the first 200 lines / 25KB of `MEMORY.md` at a session's start | decided 2026-09-30 | |
| (5) When the person and a turn both changed a file | The person's version stays; a file gone since the turn began stays gone. Between two conversations the last to finish wins | proposed by the implementer, accepted 2026-09-30 | A correction made on the console must not be undone by a conversation that was already running |
| (6) Where it lives in the sandbox | `<slot>/projects/_person-memory`, a directory of the session volume's `projects/` mount | arbitrary | The session's own state (ADR qp0051), never the slot's shared directory; a new volume subpath would change the volume layout and discard existing conversations |
| (7) Laying and taking back | Laid after the workspace is prepared (emptied, then every file); taken back when the turn ends, however it ends. A message joining a running turn does neither. Not laid → memory off for that turn. Not read back → nothing changes | — | An unreadable sandbox must never read as "every file deleted" |

## 3. Alternatives

- **A docker volume per person, mounted into each of their sandboxes** (#825 option 1 as written). Less code, but not
  in the DB, the console would reach it through docker, the reaper would need an exception, and every open conversation
  would share one live directory — what one is injected with, all see at once. Offered; the DB was chosen.
- **Claude writes the person's docs (ADR qp0162) through a tool.** Would reverse that Claude cannot write them, and replace Claude Code's
  memory with a tool of our own. Not taken.
- **Only turn auto memory off**, so Claude stops promising. Fixes the false promise, keeps nothing.
- **A size or count limit.** Offered (100KB/50 files, 256KB/100 files); none was chosen.

## 4. Consequences

- A conversation's memory writes reach the DB when its turn ends; another conversation of the same person sees them
  from its next turn. `MEMORY.md` is read at a session's start, so a live session keeps its index until it restarts.
- A prompt injection that makes Claude write memory persists into the person's next conversations until the person
  deletes it on 내 메모리 — the screen is the defence.
- The sandbox image and the app must both be new for memory to be kept: an image that does not know
  `QPLAY_MEMORY_DIR` leaves memory where it was (per conversation); an app that does not send it leaves the new image
  as before.
- The setup panel now has "memory" (the docs of ADR qp0162) and "내 메모리" (this) side by side; the names are close.
