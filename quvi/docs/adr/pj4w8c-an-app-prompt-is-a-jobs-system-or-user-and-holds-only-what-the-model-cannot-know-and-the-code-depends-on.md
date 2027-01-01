# pj4w8c. An app prompt is a job's system or user, nothing smaller, and holds only what the model cannot know and what the code depends on — Decision Record

> Partly superseded 2026-11-13 by [h8ct2w](h8ct2w-the-gateway-does-not-read-ci-no-merge-gate-on-checks-no-ci-auto-fix.md): (4)'s `ci-fix` job and its `gateway.ci-fix.user` prompt are removed. The rest stands.

> Date: 2026-11-10
> Affects: `../spec/app_prompt.md` · `../spec/claude_agent_harness.md` (I4 · I12 · the system prompt) · `../spec/pr_gateway.md` · `prompts/` · `server/src/modules/claude/{AppPromptService,prompts/*}.ts` · `server/src/controllers/quvi-link-console.controller.ts` · `web/src/prompts/`

## 0. Summary / TL;DR

- **An app prompt is one job's `system` or `user` text, and a job has at most one of each.** The keys are
  `<area>.<job>.<system|user>`. Where a call used to assemble its text from a task file and a dozen fragment files, the
  code now passes values, the file carries one short line where a condition needs one, or the code builds the text itself.
  The catalog has 10 jobs and 11 prompt files, where it had 50 files on 2026-11-10 (the CTO's count of 62 was from before the
  review work took some out).
- **A prompt keeps only two kinds of content**: what the model cannot know (this system's domain facts, the task's input)
  and the output contracts the code depends on (the first line of an answer, the markers q-play detects). It carries no
  role declaration, no generic virtue, no restatement of what the sandbox or the envelope already enforces, no language
  instruction, no "the task is on stdin".
- **The screen lists jobs, not keys**, grouped by category, each with when it runs, where its result goes and its tools; the
  editor has a tab per text and a preview of the final text the model receives.
- **Three turns that were prompts are texts the code builds**: the approver's own edit instruction on a backport, the
  preview's failure log, and the person's answer to a conflict question.

## 1. Context

- On 2026-11-10 the catalog held 50 files: a `task` file per call plus fragments — one file per conditional sentence
  (a missing diff, a cut diff, a tree line, a fact of a PR) — and a system file per call. To know what the model was told
  on one call, a person had to assemble a task file and its fragments in their head; the code assembled them, and nothing
  showed the result. The screen listed them flat in one group, each as a title, a length and a key, so that what a prompt was
  *for* could only be learned by opening it.
- The CTO read the prompts on 2026-11-10 and judged the texts themselves: the system prompts were mostly things a capable
  model does without being told — "you are a developer…", "do not judge from the diff alone", "be concise", "do not pretend
  to be sure" — and restatements of what the sandbox enforces ("git is blocked", "builds are blocked", "the system commits
  and pushes"). They degrade the agent: a prompt that says what is already impossible makes the agent hesitate over what
  is allowed, and a prompt that says what a capable model does anyway only adds weight.
- The ledger update alone had three system prompts and about twelve task and fragment files; the same ledger rules
  were said in each system prompt with small differences.

## 2. Decision

| Decision | Value | Grade |
|---|---|---|
| (1) The unit | **A job's `system` and `user`, nothing smaller.** A fragment file (a sentence read only when a condition holds) is not an app prompt | decided 2026-11-10 |
| (2) A condition | **A value the code passes, a short line inside the prompt, or text the code builds itself.** Not a file | decided 2026-11-10 |
| (3) What a prompt holds | **Two kinds**: facts the model cannot know, and output contracts the code depends on. The test of a line: if it is deleted, would the model behave differently, or would code break? If neither, it goes | decided 2026-11-10 |
| (4) The names | `gateway.<job>.system` and `gateway.<job>.user`, the job slugs `review`, `drift`, `version-check`, `pr-of-month`, `ledger`, `backport`, `ci-fix`, `conflict-fix`, `edit`; the mail job is `inbound.mail.user` | decided 2026-11-10 |
| (5) The ledger | **One system (the ledger's format and the rules a parser or a reviewer depends on) and one user** whose first line names the trigger — a merge that was reviewed, a merge that was not, a direct push, a reviewer's decision, the catch-up of a conflicting ledger PR — with that trigger's materials and a short line per trigger. The backport prediction's instruction and the one domain fact in it (the known porting hazards) stay in that user text | decided 2026-11-10 |
| (6) Turns that are not prompts | The approver's own edit instruction (with a one-line header), the failure log of the preview (a follow-up turn of the port's conversation) and the person's answer to a conflict question (with the files left) are built by the code. The model's session already holds the rules | decided 2026-11-10 |
| (7) The shared edit text | `gateway.edit.system` keeps two contracts only: the first line of the answer is one sentence on what the turn did (read as the turn's result; a task that sets its own first line, such as a conflict question's `QUESTION:`, wins), and a conflict that cannot be reconciled keeps its markers with an explanation (q-play detects them and puts things back). Ports use it too | decided 2026-11-10 |
| (8) The catalog | Each job has a name, a category, when it runs, where its result goes and its tools; each prompt has its role, what it holds and its placeholders, each with its meaning and a short sample | decided 2026-11-10 |
| (9) The screen | Jobs by category with search and category chips; a sheet with a tab per text and a preview that fills each placeholder with its sample, so the final text is read instead of assembled in the head | decided 2026-11-10 |
| (10) Which jobs have no system | A job whose system would only be a role or a restatement has none: the review, the delta review, the version question, the PR of the month, the port, the CI fix and the conflict fix. Their calls carry no system prompt of their own | decided 2026-11-10 |

- **What was removed from the calls' words** (per job, from the files as of 2026-11-10): role declarations in every system
  and in the PR of the month; tools and modes the envelope fixes ("Read/Grep/Glob only", "read-only static analysis mode",
  "git commands are blocked", "builds are blocked", "the system does add/commit/push", "the task is on stdin"); generic
  virtues ("do not pass off what you can confirm as a guess", "if you are not sure, do not pretend to be", "change only what
  the instruction asks, no refactoring", "do not delete logic or disable tests to get the build through"); every language
  instruction ("write in the language of the PR / the question / the document"); the porting-condition rule of the backport
  and its context slot, which the review verdict no longer carries; the porting condition of the conflict fix; the ledger
  rules said once per system prompt.
- **The reading calls run with no system prompt.** The envelope fixes their tools, the review's tool states its answer's
  shape, and the task text is the whole of what they are told.

## 3. Alternatives

- **Keep the fragments and show their assembly on the screen.** Rejected: a screen that shows an assembly of fifty files
  describes the problem; one text per job removes it.
- **Keep the rules the sandbox enforces, as a second channel.** Rejected (decided 2026-11-10): a mechanical block is
  complete without the model's volition, and the words only make the agent careful about what it may do.
  [ADR y689xb](y689xb-input-on-stdin-git-is-the-apps-and-a-block-says-what-is-allowed.md) had kept both channels so
  that nothing leaks in any turn; what leaked in practice was by the wall and the git guard, which stay.
- **Keep a language instruction per prompt.** Rejected: a call's answer follows the person's words or the material it
  answers, and an instruction about it is a restatement of what the model does anyway. The cost was not nothing: each
  instruction was one more line to keep right ([hl0lfm](hl0lfm-prompts-are-written-in-english-and-each-states-its-output-language.md)).
- **Two ledger systems, one for edits and one for decisions.** Rejected: the ledger's format is one contract, and
  the trigger is a short line in the user text.
- **A new screen beside the old list.** Rejected: the old list's one group of 62 rows is the complaint; the new list is the
  same section of 공용 컨텍스트 관리, with the jobs as its cards.

## 4. Consequences

- **A prompt file reaches the next call when it merges to `main`, and the code that reads a key reaches it at the deploy
  after** ([3kq8xw](3kq8xw-app-prompts-are-files-in-this-repository-and-a-save-is-a-commit.md); `app_prompt.md` I2, I3).
  A change that renames keys therefore has a window, from the merge until the new image is live, in which the running
  code reads keys whose files are gone and the new files are read by no one. A call that starts in it fails for the missing
  file rather than falling back (`app_prompt.md` I2), the same failure as GitHub being unreadable, and goes through the
  failure path its caller already has (a failed review is retried); the calls that already run keep the text they started
  with (I3). The flow has no gate for the window: the file test requires the files to be exactly the catalog's keys, so a
  two-step order (new files first, old files out later) would leave the test red between the steps. This change takes the
  window once — it is worth merging when nothing the gateway does is waiting on a call — and rolling the code back means
  reverting its prompt commit as well.
- **Cycles that already carry the old keys** in the record of which prompts a verdict or a prediction read keep them as
  written — a blob names a text exactly, and the key names the place it was read from then.
- **An admin's save on the screen is of one text**, as before; a pull request is the reviewed path for the same files.
  A save of a text changes one commit of one file and keeps the rule of placeholders.
- **The harness's dual channel ends** for the edit turn: its spec's I4 (blocked "on both channels") and I12 ("prevented by
  the system prompt") now rest on the mechanical channel only — the deny list, the git guard and the wall — and the reading
  calls' system prompt is no longer part of the permission model.
- **A new prompt is judged by its two kinds.** A line that is neither a fact the model cannot know nor a contract the
  code depends on is not added, and an admin's save is held to nothing but the placeholders and the length, as before — the
  rule is the author's and the review's.
- **The follow-up turns the code builds** are English texts in code, and a change to their words is a code change, not
  a save on the screen.
