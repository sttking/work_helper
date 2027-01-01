# 1e31i4. The Orchestrator is told the uploaded files by name at the top of the turn — Decision Record

> Date: 2026-11-11
> Decision: Each Orchestrator turn that has uploaded files carries one line naming them (up to ten, then "and N more") just before the question; the contents stay behind `ReadFile`.
> Rejected: Leaving discovery to the model's own `ListFiles` call (backed by a customer memory rule) — the model skipped it; hinting through a tool error — the failing path never reaches a tool; inlining file contents — the first call overflows small windows (k7f2ws).
> 영향 도메인: nl2sql_runtime · quvibot

## 1. Context

Since k7f2ws the files a person uploads live in the session workspace and the Orchestrator opens them with `ListFiles` and `ReadFile`; since exsov2 the Orchestrator is the only door for chat attachments. Nothing in the turn's prompt said a file existed. The model had to think of calling `ListFiles` itself.

Since the Canvas became a tool (`LoadFromCanvas`) there is a second place a request like "make it in last week's report format" can go. On 2026-11-11 in one deployment a report was open in the Canvas, the user had attached last week's report, and the model went to `LoadFromCanvas` without checking the attachment. A customer memory rule ("call `ListFiles` first") existed for this and was not followed.

This is not the `FILE_NOT_FOUND` failure of daquv-core/projects#940 (a Korean file name that `ListFiles` shows and `ReadFile` cannot find). Here the model never reads at all, so no tool answer exists to carry a hint.

## 2. Decision

- **The turn states the fact.** When the conversation holds uploaded files, the user prompt of an Orchestrator turn starts, just before the question, with one line naming them and saying that "the attached file" means these, readable with `ListFiles`·`ReadFile`. With none, the prompt carries no trace.
- **Names only, capped.** Up to ten names, the rest as a count. File contents never enter the prompt (k7f2ws D2 stands).
- **Only uploads.** Files under `outputs/` are made by the agent and are not named.
- **No new read.** The list is the one the turn already takes at its start for the download chips. The line belongs to the turn's prompt only; the replay of earlier turns uses the question text alone, so it does not pile up.
- **Order is a fact, not a rule.** "Files before Canvas" is no longer a sentence the model must obey; the model sees that files exist.

### Rejected approaches

- **Rely on the model calling `ListFiles`, with a rule in the memory.** The rule existed and was skipped, and a customer memory is the wrong place for a product invariant.
- **Hint in a tool error.** A skipped lookup raises no error, and `FILE_NOT_FOUND` for a name `ListFiles` already showed is a different defect.
- **Inline the contents, or a part of them.** k7f2ws already rejected two ways; a small-window model overflows on the first call.
- **Name every workspace file, `outputs/` included.** What the agent wrote itself is not what the user means by "the attachment", and the line would grow without bound.

## 3. Why

What a turn can state as fact should not be left to the model's habit. Other agent harnesses went the same way for what the user points at: the file reaches the turn before the model searches for it. This list is the same kind of signal for a bounded, small set the user put there; an open-ended file tree is not given in those harnesses either, and is not given here.

Reference points, read on 2026-11-11 from public documentation (not source code):

- Claude Code — an `@` reference includes the file in the conversation without waiting for the model to read it; with file mentions switched off the model receives the referenced paths with a note to read them with its file tools (code.claude.com/docs/en/common-workflows).
- opencode — "The content of the file is added to the conversation automatically" for an `@` reference (opencode.ai/docs/tui).
- Gemini CLI — an `@<path>` is resolved with `read_many_files` and inserted into the query before it is sent (geminicli.com/docs/tools/multi-file; secondary summaries).
- aider — files added with `/add` are sent with their path and contents on every message, and a repo map is sent beside them (aider.chat/docs/usage; secondary summaries).

They differ from this decision in what they send: contents for a file the user named, where this sends names for everything the user uploaded and leaves the contents to a tool. Our files are often binaries (pdf, xlsx) and the model windows are small, so only the names go.

## 4. Consequences

- **`nl2sql_runtime.md`** — no rule sentence changes. The decision sits inside "only the Orchestrator opens a chat attachment"; what the Orchestrator is told about them is new but states nothing a person could rely on beyond that rule.
- **`quvibot.md`** — the workspace and `ListFiles`/`ReadFile` contract are untouched.
- The customer memory rule "call `ListFiles` first" can be narrowed to "when uploaded files are announced". Changing a customer's memory is a separate act.
- Both language versions of the Orchestrator user prompt carry the new slot; the line itself is built in code, in English.

## 5. Intended asymmetries / exceptions

- The line is English in both language versions of the prompt: it is built in code, so one text serves both, and English is the language the model reads best. The plan block beside it is still Korean text built in code; moving both into the seed prompts is a separate change.
- The line comes from the turn-start snapshot, so a file that appears in the workspace during the turn is not announced.

## Appendix

### Changelog
- **2026-11-11** — Written. Origin: daquv-core/quvi#3170.
