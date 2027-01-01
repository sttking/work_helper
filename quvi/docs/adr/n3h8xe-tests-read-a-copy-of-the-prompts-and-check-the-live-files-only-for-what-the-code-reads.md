# n3h8xe. Tests read a copy of the prompts, and check the live files only for what the code reads — Decision Record

> Date: 2026-11-11
> Affects: `../spec/app_prompt.md` · `server/src/modules/claude/prompts/{files.testkit,fixtures}` · `server/src/modules/claude/AppPromptService.spec.ts` · the specs that render an app prompt

## 0. Summary / TL;DR

A test that needs a prompt's text reads `server/src/modules/claude/prompts/fixtures/` — a copy that only a code change
edits — not `prompts/`. The live `prompts/` files are tested for what the code depends on and nothing else: that they are
exactly the catalog's keys, that their placeholders fit, and that the markers the code reads in an answer (`UPDATED:`,
`NOOP:`, `QUESTION: `, the delta review's `"scope"` values) and the tool names a prompt sends the model to
(`gateway_verdict`, `ledger_backport`, `pom_reject`, `pom_recommend`) are still in the file. The wording of a live prompt
is no longer tested.

## 1. Context

- [3kq8xw](3kq8xw-app-prompts-are-files-in-this-repository-and-a-save-is-a-commit.md) made the prompts files on `main`
  that a person saves on 공용 컨텍스트 관리 as a commit with no review and no CI run, and had tests read those same
  files "rather than a copy".
- Many of the tests assert the prose. So when the CTO rewords a prompt on the screen — which is the point of the screen —
  the next code pull request runs the tests against the new words and fails (2026-11-10: a deleted sentence and
  blank lines saved as one space broke `server-test` on `main`, and so on every open pull request).
- What the code depends on in a prompt is small and fixed. The wording is the author's to change and is not code's to lock.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What a caller's test reads | `fixtures/`, a copy of `prompts/`; `fakeAppPrompts()` serves it | decided 2026-11-11 | The wording a person edits cannot break it |
| (2) What the live files are tested for | Keys, placeholders, length, and the markers and tool names above | decided 2026-11-11 | Taken out of a file, the call still runs and reads nothing, or fails |
| (3) The prose lint on the live files | Not tested — no role declaration, no generic virtue ([spec I9](../spec/app_prompt.md)) stays the author's and the reviewer's to keep | decided 2026-11-11 | It is wording, and a save with no CI run cannot be held to it by a test |
| (4) Who edits the fixtures | A code change that needs a prompt's text to differ, in the same pull request | — | A fixture is a test input, not a mirror of production |

## 3. Alternatives

- **Keep reading the live files and fix each test when a person rewords.** Every reword breaks the main branch's CI.
- **Validate the markers when a save is made on the screen.** A better place to refuse an edit that breaks the code, but a
  change to the save path; not decided here.

## 4. Consequences

- A fixture can drift from the live file; nothing compares them, and the live file's contract is the part tested.
- A marker or tool name the code starts to depend on is added to the contract list in the same change.
