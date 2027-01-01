# Fixing a finding

Read by whoever turns one finding into one pull request — this skill's conversation (`SKILL.md`, "Fix the findings") and
the nightly fix agents (`prompts/fix.md` embeds this file). Nothing but the build checks stands between a fix and
`main`, so a fix that turns out wrong ships; which fixes a person looks at first is `worth.md`'s question, answered before
the finding is published. For one that reaches you, **default to fixing.**

## Before you change anything

1. Read `CLAUDE.md` and the `docs/spec/<domain>.md` of the domain you change — for an intent finding, the card it quotes.
   The spec says what the code must be; the finding is one agent's claim about the code. Check it against the code you
   are standing on.
2. If the claim is no longer true — the code already does what it asks, or the code it is about is gone and its job went
   nowhere (search with `git grep` for the identifiers the finding names before you say so) — it is **resolved**, not
   fixed. Name what made it untrue.

## Every finding becomes a PR — never a separate issue

A finding that still holds always ends as a PR; it is never moved to a separate issue. The PR review is where a person
decides. When the fix needs a choice a person would otherwise make first, make the choice in the PR and put it, with the
alternative, under **사람이 정할 것** at the top of the PR body (the `remainder`), so the reviewer can accept it or
redirect it:

- New Liquibase changeset — write it under the next patch version directory after the newest one (never add to an
  existing version directory, never edit a deployed changeset) and name the version as the reviewer's call.
- Two defensible behaviours a user would notice, and neither the spec nor the surrounding code chooses — take the one
  closer to the spec's intent and what the code does today; change the spec card in the same PR if the spec has to move.
  Spec says X and code does Y is not this case — the spec wins; fix the code. (Not for what a person sees or does on
  a screen: `worth.md` §2.)
- An incompatible change to an API or MCP tool contract that something outside this repository calls — make it, and
  name the callers that must follow.
- Rewriting or deleting data already stored at customer sites — write the changeset or migration and name the risk.
- A large fix — open it anyway; split it into the smallest correct step if one exists and write the rest as remainder.

When a fix is strictly better than today and leaves a known remainder, open the PR and write the remainder in its body.

## The fix

- Follow `CLAUDE.md`: product vocabulary (`docs/spec/ui_glossary.md`), no inline FQCN, GET/POST only, entity tiers, no
  vendor SQL, javadoc only for contract/why/trap, comments in the surrounding style. Change the Korean and English
  standard prompts together. Never edit `seed/prompt_history.yaml` or a deployed changeset.
- The smallest change that makes the claim untrue, written the way the surrounding code is written. No drive-by edits.
- When the fix changes behaviour, add or adjust a test that has one of the five purposes in `CLAUDE.md` "Test purpose".
  A test with a `Rule:` line → run `python3 script/spec_links.py sync` and keep the spec's updated `Tests` line in the
  same change, or CI's seam check fails.
- You changed `docs/spec/` → run `python3 script/check_spec_format.py`, `check_glossary.py`, `check_spec_alias.py` and
  `spec_links.py check` before the result; CI runs them on every pull request.
- Screens: read `docs/spec/ui_ux.md` and the `frontend-component` skill first, its taste casebook (`taste.md`) included.

## Checking it

Other fixes build at the same time: never run a whole Maven suite, and build only through `build.py`, which gives out as many
places as the sandbox has CPU and memory for and compiles only what you changed. It may wait a few minutes for a place — give the
call a long timeout (10 minutes). If it times out, run the same command again: it keeps its place in the line. Never call `mvn` or `npm ci` yourself: plain `mvn` has no writable
local repository here, and recompiles the module for one changed file.

```bash
python3 .claude/skills/quvi-review/build.py quvi-agent FooTest,BarTest      # also quvi-data, quvi-web (Java)
python3 .claude/skills/quvi-review/build.py quvi-web/frontend src/a.test.ts  # type check + vitest; also quvi-desktop, quvi-mobile, quvi-agent/sidecar/claude
python3 .claude/skills/quvi-review/build.py apps _test/a.test.mjs              # node --test
```

Run the tests that cover the change (the one you added, and the existing tests of what you touched) in the module you changed.
It does not recompile the callers of what you changed: after changing a signature, or when a failure makes no sense
(`NoSuchMethodError`), add `--full`. Surefire reports can be stale — when a result looks wrong, run that one class again.
`@Tag` integration tests (`dialect`, `sqlglot` …) need containers and do not run here: list them as not run. If a test
you did not touch fails, say whether it fails the same way without your change, as far as you can tell. Write down what
you ran and what you could not check — the PR body carries both.

A fix that changes a screen's JS or CSS is also looked at before you reply, when the `ui-browser` tools are in your
session: open the screen on the shared test server with your working tree's static files (the `frontend-component`
skill, §4 "띄워 보기"), use what you changed and its neighbours, narrow the window, and read `unstable`. Put what you saw in
`tests_run`; a template or server change, or a session without the tools, goes in `not_run`.

## The PR

One finding = one branch from `main` = one commit = one PR, never bundled and never stacked on another fix. The title is
a Conventional Commit subject in Korean (`fix(dbbrowse): …`), like the repository's PRs. The body says `Refs #<run
issue>`, the finding, what changed per file, what was checked and what was not, and any remainder. PRs carry the label
`code-review-fix` and the line `<!-- code-review-fix: <ID> fp=<fp> issue=<run issue> -->` — the nightly run counts
open fix PRs by the label and looks after the stale ones. Nobody merges their own fix PR from here.
