# ln4w8q. 자동 메모리 keeps every change, opens each file as a document, and shows a turn's changes under its answer — Decision Record

> Date: 2026-10-19
> Affects: `../spec/console_chat.md` (I45a) · ADR [qp0178](qp0178-a-persons-memory-outlives-the-conversation.md) · ADR [szx74h](szx74h-auto-memory-is-a-section-of-my-context-management.md) · `server/src/db/schema/person_memory_event.ts` · `server/src/modules/chat/PersonMemoryService.ts` · `server/src/modules/chat/person-memory.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/controllers/memory.controller.ts` · `web/src/memory/` · `web/src/chat/composer.tsx`

## 0. Summary / TL;DR

Every change to a person's 자동 메모리 file is kept as a row: when, by whom (Claude or the person), how it was seen, in
which conversation and answer, and the content before and after. A change of Claude's takes its time from the moment
the turn's stream showed its `Write` or `Edit` succeed, not from the turn's end. The files stay a section of 내 컨텍스트
관리 (ADR szx74h): a file opens in a sheet, drawn as a markdown document with its history as the sheet's second tab, and
the section's second tab is every change by day. A turn that changed memory carries a card under its answer with each
change's diff, a way to open it and a way to undo it — inside the existing chat, beside the result-file and skill chips.

## 1. Context

- A person could not tell when a memory was made, when it was saved or with what content: `person_memory` holds one row
  per file and overwrites it, its time is when the turn ended (the take-back), and "who" is only `claude` or `person`.
  Earlier content, and a file Claude deleted, left no trace, and nothing in the conversation said memory had changed.
- The turn already reads the session's whole stream as it runs (`ClaudeStreamJson`), and a memory write is a `Write`
  or `Edit` call whose path is inside the memory directory — so the moment of each write is known without asking the
  session anything new.
- 내 컨텍스트 관리 drew the files as a list of names and a raw textarea (ADR szx74h). Reading a file meant reading its
  frontmatter and markdown source.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) What is kept | One row per change (`person_memory_event`): the file, the time, `claude`/`person`, new/edit/delete, how it was seen, the content before and after, the conversation's thread and the answer's message for a change of Claude's. Written in the same transaction as the file | decided 2026-10-19 | "When, what, from where" is the complaint; the content before and after is what a diff and a restore need |
| (2) How long | Everything, nothing pruned | decided 2026-10-19 | Same as qp0178's "no size or count limit" for the files themselves |
| (3) When a change of Claude's happened | The time the stream showed its `Write`/`Edit` into the memory directory succeed (the last one, for a file written twice in a turn); a change no such call made — a write through Bash — takes the turn's end and is marked "턴 끝에 발견" | decided 2026-10-19 | The stream is already read live; the take-back's diff stays the authority on *what* changed |
| (4) One row per file per turn, not per call | A turn's several edits of one file are one change, before = what the file held when it was taken back, after = what the sandbox held | arbitrary | The take-back is per file; per-call rows would need the tool's own edit semantics re-applied here |
| (5) Where the files are read | The 자동 메모리 파일 section of 내 컨텍스트 관리, as before (ADR szx74h): tabs 파일 (each file with its type, description, who changed it and when; deleted ones apart) and 활동 기록 (every change by day) | decided 2026-10-19 | A page of its own read as a second app beside the chat and the console; everything a conversation carries stays on one screen (#1024) |
| (6) How a file opens | The console's sheet, tabs 문서 (the file drawn as markdown, its frontmatter as type · made · last changed, links between memory files opening in the same sheet) and 기록 (each change: diff, view that version, undo, restore); editing and a new file are the same sheet | decided 2026-10-19 | The screen's other sections open their items in a sheet; the document needs no more width than one |
| (7) In the conversation | A card under the answer of the turn that changed memory, among the answer's attachments: one line per change (kind, file, lines added/removed, time), opened to show its diff, with 열기 (`/context?file=…&event=…#memory` — the section's sheet at that change; the old `/memory` redirects there with the same file and change) and 되돌리기 (that change only) | decided 2026-10-19 | The moment it happens is where a person can catch a wrong memory |
| (8) Undo | Puts the file back to what it held before that one change, as a change of the person's; refused when the file changed again since | arbitrary | An undo that overwrote a later change would lose it silently; picking a version in the sheet covers that case |
| (9) Restore | Any version in the sheet — what the file held after that change, before it for a deletion — laid back as a change of the person's | decided 2026-10-19 | A deleted file comes back from its history |

## 3. Alternatives

- **Keep a timestamp per file only** — answers "when" but not "what" or "from where", and a deletion still vanishes.
- **A row per tool call, content rebuilt from the call's input** — finer, but an `Edit` is a string replacement this
  side would have to replay, and a write through Bash has no input to rebuild from.
- **A page of its own, `/memory`** (list, document and history side by side, an activity feed) — dropped: it read as a new app rather than part of the chat and the console.
- **The document unfolding in place under its row** — no screen change, but the section grows by a whole file and its
  history, between the memory docs and the skills.
- **A chip per change, as skill drafts are** — a turn that edits a file and its index would show two unrelated chips;
  one card per answer reads as "this turn changed memory".

## 4. Consequences

- The history grows without bound; every change keeps two copies of a file's content. Memory files are small, and the
  section reads the whole history at once — a person with a very long history is the case that would need paging.
- Files made before this change have no history: their first change is the first row, and the sheet says the file was
  made before the history was kept.
- The take-back for an answered turn now runs before the answer's chips are attached (so the card rides on it), not in
  the turn's `finally`; every other way out still takes it back there.
- The system prompt's line about memory names the history and the card, so Claude points a person there.
