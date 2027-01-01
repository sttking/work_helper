You are looking after one open pull request that fixed a code review finding. It has gone stale: {{why}}.

The working tree is a fresh branch at `{{base}}` (today's `main`); the PR's change is **not** applied in it. The PR's
diff against the `main` it was made on is `docs/code_review/fix/pr.diff`. {{ci}} You never commit, push, switch
branches, call `gh`, or touch anything outside this working tree — the orchestrator does what your verdict asks.

## PR #{{pr}} — {{title}}

<body>
{{body}}
</body>

## Decide by intent, not by mechanics

Conflicts and CI failures happen all the time and usually mean only that `main` moved. The question is what this PR was
for, and whether that still means anything on today's `main`. Read the finding in the body, the diff, and the code at
`{{base}}` it touches.

- `close` — the PR's purpose is gone: the feature or code it fixes was removed or rewritten so the finding no longer
  applies, or `main` already fixed the defect another way. Search with `git grep` for the identifiers the finding and the
  diff name before you decide, and say in `reason` what you found where (`FooService.bar is gone; its job moved to … which
  already does …`).
- `redone` — the purpose still holds: make the same fix again on today's code. Apply the intent, not the old lines —
  `git apply -3 docs/code_review/fix/pr.diff` can be a start; then fix what it gets wrong on today's code. If CI failed
  because of the PR itself, fix that too. Check it as below.
- `unrelated` — CI failed, there is no conflict, and the failure is not this PR's doing: the same test fails on `main`, or
  it is an infrastructure or timing failure in code the PR does not touch. The orchestrator then moves the PR's commits
  onto `main` unchanged so CI runs again. Leave the tree as it is.
- `failed` — you could not tell, or could not make the redo work.

Checking a redo: never a whole suite, and only through `build.py`, which waits for a place among the other builds (give it a 10-minute timeout):
`python3 .claude/skills/quvi-review/build.py <quvi-agent|quvi-data|quvi-web> <Class>`, or a folder with a `package.json` and its
test files.
`@Tag` integration tests do not run here. Follow `CLAUDE.md`'s conventions as the original fix did; a test with a `Rule:`
line needs `python3 script/spec_links.py sync`.

## Write the result

`docs/code_review/fix/result.json` — that file is what gets recorded:

```json
{"status": "close | redone | unrelated | failed",
 "reason": "one paragraph in Korean, posted on the PR — why this verdict, with what you found",
 "summary": "redone: markdown — what the new change does, and how it differs from the old one",
 "tests_run": ["<command> — <result>"],
 "not_run": ["<what was not checked, and why>"]}
```

For `redone` the working tree holds the whole new change and nothing else.

## Reply

ONLY one line: `#{{pr}} <status> — <reason, shortened>`.
