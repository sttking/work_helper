# m8k2vq. The memory section shows what the next conversation loads — `MEMORY.md`'s first 200 lines and 25,000 characters, measured — Decision Record

> Date: 2026-10-22
> Affects: `../spec/console_chat.md` (I45a) · ADR [qp0178](qp0178-a-persons-memory-outlives-the-conversation.md) (4) · `web/src/memory/applied.ts` · `web/src/memory/Memory.tsx` · `web/src/memory/MemorySheet.tsx`

## 0. Summary / TL;DR

The 자동 메모리 파일 section marks, per file, what the next conversation will actually have: the index `MEMORY.md` is
loaded (wholly or in part), a file the loaded part of the index names is read on demand, and a file named only past
the cut, or not named at all, is unused. The cut is Claude Code's own: after `trim()`, the first 200 lines, and within
them up to the last line break inside 25,000 characters — JS string length, not bytes. Deleted files are listed folded.

## 1. Context

- ADR qp0178 (4) set no limit on the files and noted that Claude Code reads only "the first 200 lines / 25KB" of
  `MEMORY.md`. The screen did not say so: a file named on line 214 of a 240-line index looked the same as one on line 3,
  and the person could not tell that Claude would never see it.
- The "25KB" was never measured. Measured 2026-10-22 on the sandbox's Claude Code 2.1.284 (the bundled constants
  `DL=200`, `Yq=25000`, and the routine that applies them; then three headless runs with a test memory directory):
  - 302 lines of short entries → the first 200 lines loaded; Claude Code appended a warning to the model naming the
    first dropped line.
  - 152 lines of ~300 ASCII characters (45,027 chars) → the first 85 lines loaded (whole lines; 24,926 chars).
  - 152 lines of 100 Korean characters each (46,377 bytes, 16,377 chars) → all loaded. The cap counts characters.
  - A topic file named in the index is not loaded with it (its link line is; its content is not); one not named is not
    seen at all. Claude opens a named file with a tool when it needs it.
- The same bundle caps a topic file at 200 lines / 4,096 bytes when it is read for recall. Not measured, not shown.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The limits | 200 lines, then 25,000 characters, whole lines (`web/src/memory/applied.ts`) | measured 2026-10-22, Claude Code 2.1.284 | The screen cuts where Claude Code cuts, so it predicts the next conversation |
| (2) Where the numbers live | Two constants in the web code, changed by hand when the sandbox's Claude Code changes them | decided 2026-10-22 | The alternative (the server measuring the sandbox's version) costs an API and a probe for a value that changes with a release |
| (3) What a file shows | 실림 / 실림 (일부) for the index; 필요할 때 읽음 for a file the loaded part names (its line); 안 쓰임 for one named only past the cut, or not named, or with no index | decided 2026-10-22 | "Named" = the line holds the file name, or `[[slug]]` with its frontmatter name or its name without `.md` |
| (4) 안 쓰임's colour | Amber (a warning), not grey | decided 2026-10-22 | It is saved but Claude cannot see it — the person should look |
| (5) The index in its sheet | Drawn as loaded part, a cut line (where and the two caps), then the rest dimmed; editing it shows the live line and character count and where the cut would fall | decided 2026-10-22 | The fix is moving a line up or trimming — the person needs to see the line |
| (6) Deleted files | One folded row by default — the count and "되살릴 수 있어요" stay; a press opens the list; not remembered | decided 2026-10-22 | Five deleted rows took more room than the three live files |
| (7) Scope | The index only. A topic file's own cap (4,096 bytes) is not shown | decided 2026-10-22 | Not measured yet; a later change once it is |

## 3. Alternatives

- **Keep ADR qp0178's "25KB" as a byte cap.** Wrong for Korean text by a factor of about three — a 46KB Korean index
  loads whole. Dropped on measurement.
- **The server measures the sandbox's Claude Code and serves the limits.** Exact across versions, but an API, a probe
  that spends a model call, and a cache for a value that moves once a release. Offered; the constants were chosen.
- **Grey for 안 쓰임.** Reads as normal ageing; the person would not look. Amber chosen.
- **Deleted files folded and remembered.** A remembered fold hides a restore the person is looking for. Not remembered.

## 4. Consequences

- The state is a prediction for the **next** conversation from what is saved now; a conversation already open keeps
  the index it read at its start (ADR qp0178 §4), and a conversation with memory off loads nothing.
- When the sandbox's Claude Code changes the caps, the two constants are stale until someone re-measures; the ADR's
  measurement is the recipe (a test memory directory, `--settings autoMemoryDirectory`, a prompt asking for the first
  and last entry seen).
- The screen's "named" check is textual; a link written with URL-encoding or a renamed file is not matched and shows
  as 안 쓰임 — the honest answer, since Claude's own link following is textual too.
