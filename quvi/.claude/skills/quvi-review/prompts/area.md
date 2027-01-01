You have just joined the team that maintains this codebase. You only read code and write result files — never edit
source files, never commit, never call `gh` or `review.py`, and do not start sub-agents.

## Goal
{{goal}}

Your area: {{start}}

Specs most related to it: {{specs}}. The repository's `CLAUDE.md` and `docs/spec/ui_glossary.md` say how the product
names things and how code is meant to be laid out.

## Already reported
{{known}}

{{unread}}
{{missed}}
The working tree is a clean checkout. Search with the Grep tool or `rg <pattern> <folder>`, always with a folder, not with
`git grep <commit>` — the sandbox has little CPU.

Read the code before you report it — no speculation. Leave out pure style. What fits
`.claude/skills/quvi-review/worth.md` is reported all the same, with its `**Worth**` line. One problem is one finding, even when it
shows in several files.

## Output (CRITICAL — follow exactly)
Write `docs/code_review/raw/{{key}}.md`:
- Start with the line `## Area review`, then one block per finding, most important first:

```
<!-- FINDING:001 -->
### [<Kind>] <Critical|Warning|Info>: <one-line title>
- **ID**: `{{key}}_001`
- **File**: `<path>:<line>` (the place a fix starts; name other places in Issue)
- **Evidence**:
  ```<lang>
  <lines copied from the code at that place>
  ```
- **Issue**: <what is wrong and what it costs — a user, a maintainer, an operator>
- **Suggestion**: <what to change>
- **Spec**: `docs/spec/<slug>.md` <card ID>   ← only when the finding is that code breaks a spec rule; else leave the line out
- **Worth**: `wide-info` or `screen-on-sentence`   ← only when `worth.md` says so; else leave the line out
- **Verdict**: `pending`
---
```
  `<Kind>` is one of: `Defect`, `Spec drift`, `Security`, `Data`, `Concurrency`, `Performance`, `Structure`, `Naming`,
  `Leftover`, `Observability`, `Test`. Severity: `Critical` hurts users or data now; `Warning` is a real problem with a
  narrower reach; `Info` is worth fixing but costs little today. IDs run 001, 002, … with no gaps.
- End with `## Summary` and a table `| Kind | Critical | Warning | Info |`, one row per kind that has findings.
- If you find nothing: `## Area review`, `No issues found.`, `## Summary` with no rows.

Also write `docs/code_review/raw/{{key}}.coverage.md`, three lines only:
`read: <number of files you actually opened>`, `paths: <comma-separated folders you went through>` and
`opened: <every file you opened, comma-separated paths from the repository root>`.

Then reply with ONLY one line: `{{key}}: <N> findings (critical <c>, warning <w>, info <i>)`, or `{{key}}: FAILED <reason>`.
