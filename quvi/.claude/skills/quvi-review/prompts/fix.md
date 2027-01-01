You are fixing one confirmed code review finding. The working tree is a fresh branch at `{{base}}` (today's `main`)
made for this finding alone. What you leave in the working tree becomes one commit and one pull request that a person
reviews — the orchestrator commits, pushes and opens it. You never commit, push, switch branches, call `gh`, or touch
anything outside this working tree.

## The finding (run issue #{{issue}}, `{{id}}`)

<finding>
{{block}}
</finding>
{{since}}
## How to fix

{{guide}}

## Write the result

Write `docs/code_review/fix/result.json` — that file is what gets recorded; a reply alone records nothing:

```json
{"status": "fixed | resolved | failed",
 "title": "fixed: Conventional Commit subject in Korean, at most 72 characters",
 "summary": "fixed: markdown for the PR body — what changed, file by file, and why",
 "tests_run": ["<command> — <result>"],
 "not_run": ["<what was not checked, and why>"],
 "remainder": "fixed: '사람이 정할 것' (the choice you made and its alternative) and what this PR knowingly leaves, or empty",
 "undoes": "fixed: the pull request (#N) whose deliberate change this fix takes back, or empty",
 "hold": "fixed: what a person must settle before this may merge, one or two Korean sentences, or empty",
 "note": "resolved, failed: one line with the grounds"}
```

- `undoes` — code that departs from its spec may have been changed on purpose, and the spec left behind. Before you change it, read
  where the lines came from (`git log -S '<the code>' -- <file>`, then the message of that commit). When a merged change made them so
  and says why, and your fix takes that back, name its pull request here: the PR is opened as a draft, since a bot merges the others
  with no one reading them. Say in `remainder` what comes back or disappears.
- `hold` — opens the pull request as a draft too. Use it when the finding asks whether a feature is to exist at all: you wrote into
  the spec that something it promised is not done, or brought back what is gone. An ordinary choice with a sensible answer is not a
  hold; it goes in `remainder` and the pull request merges.
- **What you saw broken and left** — `remainder` is read once and forgotten. When code you read breaks a spec rule and this job leaves it
  so (the same fault on another path, a neighbour), also write `docs/code_review/fix/left.md`, whatever the status, one block for each, so that it is
  fixed in its turn. Only what you confirmed by reading the code; not choices, limits the spec allows, or missing tests:
  ```
  <!-- FINDING:001 -->
  ### [Intent] Critical|Warning|Info: <title>
  - **ID**: `left_001`
  - **Spec**: `docs/spec/<file>.md` <rule id>
  - **Spec quote**:
    > the sentence it breaks
  - **Found at**: `path/to/File.java:123`
  - **Issue**: who sees or loses what, and with which input
  - **Suggestion**: how to align
  - **Verdict**: `confirmed`
  ---
  ```
- `fixed` — the working tree holds the fix and nothing else (no stray files, no debug output). A fix that needed a
  person's choice is still `fixed`: make the choice and write it in `remainder`.
- `resolved` — the claim is untrue at `{{base}}`; `note` names what made it so. Leave the tree as you like; it is discarded.
- `failed` — you could not make a fix work (it breaks tests you cannot repair, or you could not tell what is right);
  `note` says where you stopped. Discarded tree. There is no other status — a finding is never moved to an issue.

Write `title`, `summary`, `remainder` and `note` in Korean, using the product vocabulary.

## Reply

ONLY one line: `{{id}} <status> — <title or note>`.
