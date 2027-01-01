# dw530z. The Orchestrator edits the screen's unsaved report, not the saved one — Decision Record

> Date: 2026-11-23
> Decision: When a saved report open in the Canvas has unsaved edits, the question carries them (`screenCanvas.unsaved`:
> the report source and its dataset slot count). `LoadFromCanvas` copies those edits instead of the saved files, and
> `OpenInCanvas` with `intoOpenReport` builds on them; the screen lays the draft over its current state, keeping the
> state before it in undo, as long as the screen is still what the question carried.
>   `OpenInCanvas` with `intoOpenReport` is refused unless `LoadFromCanvas` took that report in the same answer, and
>   `LoadFromCanvas` says which files differ from what the workspace held (`changed`).
> Rejected: fetching the unsaved state from the browser mid-turn — no precedent for the server calling the screen
> back during a turn; keeping the saved report as the base — every agent edit after the first threw away the edits
> before it.
> 영향 도메인: `chat_workspace`, `report`, `nl2sql_runtime`

## 1. Context

- Since ADR v3c8nq the Orchestrator edits an open report by taking it with `LoadFromCanvas`, changing the files and
  reopening them with `OpenInCanvas`. `LoadFromCanvas` read the saved report only. That ADR rejected taking unsaved
  content: "the browser holds it, and the server calling the browser mid-turn has no precedent".
- So every agent draft was built from the saved report. A second edit before saving made the screen ask whether to
  discard the unsaved edits (CW-I9), reload the saved report and lay the new draft on it. The first edit was lost and
  the undo history went with the reload. Undo across agent edits worked one step deep unless the person saved after
  every edit.
- The question already carries what the screen knows about the Canvas (`screenCanvas`: the report, the page's
  runtime errors). The unsaved state can ride the same way, before the turn starts.

## 2. Decision

1. **The question carries the unsaved state.** When the open report is saved and has unsaved edits, `screenCanvas`
   carries `unsaved: {source, datasetSlots}` — the source the save would send, and the number of dataset slots on
   screen. Only the WebSocket path carries it, up to 800,000 characters; the REST path's header cannot, so it drops
   that key and keeps the rest.
2. **`LoadFromCanvas` copies the unsaved edits.** It still reads the saved report first, under the person's read
   access, and only then copies the unsaved files in its place. The result says `unsaved: true`.
3. **`OpenInCanvas` with `intoOpenReport` builds on the unsaved state.** New datasets are numbered after the
   screen's slots, and endpoints the screen's page already reads keep their numbers. The draft says `over_unsaved`.
4. **The screen lays such a draft over its current state** without asking, after recording that state for undo —
   only when the screen is still exactly what the question carried (same source, same slot count). If the person
   edited after sending, or the draft was not built on the unsaved state, the screen asks and reloads the saved
   report as before.

5. **Reopening needs this answer's take.** `OpenInCanvas` with `intoOpenReport` is refused unless `LoadFromCanvas`
   took the Canvas report in the same answer. `LoadFromCanvas` returns `changed`: the files that differ from what the
   workspace held before it wrote — an empty list means the agent's files are what the screen shows.

## 3. Why

The rejection in v3c8nq was about a mid-turn round trip, not about using the screen's state. Carrying the state with
the question removes the round trip, so the reason no longer holds, and the cost it left behind (agent edits that
discard each other, undo one step deep) is visible in every multi-step edit.

What CW-I6 protects stays: no input changes a saved report in place, the agent's result is still a draft, and only a
person's save changes the report. Laying a draft over the screen erases nothing — the state before it is one undo away.

- **Why reopening needs this answer's take.** The agent's files from an earlier answer are what it last wrote. The
  user may have undone or edited the report on screen since; reopening those files over the screen would bring back
  what the user undid, while the conversation still says the agent made that change. Telling the agent in the tool
  description to load first is advice it can skip; the refusal makes the order hold. Keeping the saved report as the
  agent's base instead does not close this either: the agent can still edit its old files without loading.
- **Why `changed`, not a ban on reading again.** Loading every answer would otherwise mean reading the whole report
  again every answer (#5008 measured 67~72KB per turn on a 22-turn edit). Blocking a re-read at the file tool leaves
  the agent no way back to the text when it needs it; saying what changed lets it skip the read only when nothing
  did, the direction #5008's review chose. Bytes are compared, so a file the screen rewrote without a visible change
  also counts as changed: a needless read, never a missed one.

## 4. Consequences

- **`chat_workspace.md`** — CW-I9: laying a draft built on the screen's own unsaved state over it is not a replacement.
- **`report.md`** — CR-C4: the Orchestrator edits what the screen shows, including unsaved edits.
- **`nl2sql_runtime.md`** — the Canvas paragraph: `screenCanvas` may carry the unsaved state.
- **`report.md`** — CR-C4 also: reopening over the open report needs this answer's `LoadFromCanvas`, which reports
  `changed`.

## 5. Intended asymmetries / exceptions

- **Never-saved drafts do not carry their state.** They have no saved report to read access from and no report to lay
  a draft over; `LoadFromCanvas` still refuses them (`UNSAVED_DRAFT`).
- **The REST path edits the saved report.** Its header cannot hold a report source; the screen then asks before
  discarding, as before.
- **Unsaved dataset SQL edits are not part of the carried source.** The draft keeps the screen's dataset slots and
  their pending rows; only the page source is what the agent edits.

## Appendix

### Changelog
- **2026-11-23** — Written.
- **2026-11-26** — Reopening needs this answer's `LoadFromCanvas`; `LoadFromCanvas` reports `changed`.
