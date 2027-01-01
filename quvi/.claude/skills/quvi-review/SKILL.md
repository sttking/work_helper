---
name: quvi-review
description: >
  Runs a code review of daquv-core/quvi (quvi-agent, quvi-web, quvi-desktop, quvi-mobile, apps, quvi-data) in parallel with one
  sub-agent per unit (one spec, one product area, or one project × axis), gathers
  the results in a single GitHub run issue, then turns each finding into its own fix PR without asking — never a
  separate issue; a choice a person must make goes into the PR for review. The nightly run does the same and looks after stale fix PRs. Review and fix are one skill.
  Use when: "code review", "코드 리뷰", "리뷰해줘", "코드 점검", "spec 감사", "intent review", "hygiene review",
  "state coherence", "상태 정합성", "fix findings", "리뷰 이어서", "다음 작업", "코드 리뷰 수정", "#<번호> 이어서".
---

# Code Review

One review = **one GitHub run issue** (label `code-review`). A sub-agent reviews each unit, another validates it
finding by finding, and only what passes is posted to the run issue. Each finding then becomes its own fix PR — never a
separate issue. A choice a person must make is written into the PR for review.

Everything that has to be exact — units, sub-agent prompts, every read and write of the run issue — goes through
`python3 .claude/skills/quvi-review/review.py` (`R` below). **Never write a comment on the run issue by hand**: the
state is computed from the comments' markers.

| File | Read by |
|---|---|
| `hygiene.md` · `intent.md` | review sub-agents — checklist / drift against a spec, and the finding format |
| `fixing.md` | whoever fixes a finding |
| `prompts/*.md` | filled into per-unit prompt files by `R prepare` and `R recheck --prepare` |
| `review.py` | units, prompts, the run issue |
| `build.py` | whoever fixes a finding — builds and tests, as many at once as CPU and memory allow, on classes already compiled |
| `NIGHTLY_RUN.md` · `nightly.py` | the nightly run, which uses the same units, findings and comment format |

## Units

- `intent:<spec>` — drift between one `docs/spec/<spec>.md` and the implementation.
- `hygiene:<project>:<axis>` — one axis (sec·perf·rel·maint·test·obs·state) of `quvi` (quvi-data), `quring-agent` (the folder `quvi-agent`) or `quring-web` (`quvi-web`; the unit names stay as earlier run issues have them). Screens are
  reviewed by the nightly run.
- `area:<name>` — one product area (`R units` lists them) looked at by one agent with one broad goal; `area:structure`
  looks at the whole package and folder tree. The areas name folders of this repository: when a module is added, moved or renamed,
  change `AREAS` in `review.py` with it. `test_scripts.py` (CI runs it) fails when a module has no area.

One unit = two sub-agents (review, then validation). `R units all` counts them.

## Start

1. Work at the repository root. For intent units, `R preflight` (if it fails, `docs/DOC_CONVENTION.md` is missing from
   this checkout — fetch `main` and try again). If `gh auth status` fails, say so and stop.
2. `R runs` shows the open run issues and what is left on each. One unfinished → continue it. Several → ask which.
   None → a new review: ask the scope and the concurrency (default 4; more finishes sooner but reaches the usage limit
   sooner) with `AskUserQuestion`, putting the explanation inside the question. If the person already named an issue or
   a scope, skip that question.

## Run a review

```bash
R open <units...>                 # → run issue number
R prepare <issue> <units...>      # → per unit, the paths of review_prompt and validate_prompt (skip a unit marked skipped)
```

Per unit, start a background `Agent` (general-purpose) with `Repository root: <abs path>. Read <review_prompt> and do
exactly what it says.`, and when it finishes another with the `validate_prompt` — never the same agent, and only the
prompt path, never its body. A unit whose review failed gets `R unit-comment <issue> <key> <unit> failed - 1`. Findings
can be worked on while units are still running. When all are done: `R run-done <issue> --ok N --failed M`.

## Fix the findings

A finding is a claim that was true at one commit, so look again before fixing: `R recheck <issue>` sorts open findings
by git alone (`current`, or `touched` · `quote-missing` · `gone` · `unknown`); `R recheck <issue> --prepare` writes
recheck prompts for the rest, which recheck agents run the same way and record with `R recheck-record`
(`valid` · `resolved` · `changed`). `R next` serves only `current` findings.

```bash
R next <issue> --count N          # claims open findings in severity order — keep each finding's `claim`
R list <issue>                    # the full list and states
R show <issue> <id>               # one finding's original text
```

`--unit <key prefix>` limits `next` to some units. A claim expires after one hour. `done`·`skip`·`spinoff`·`release`
need `--claim <claim>`.

For each finding, without asking the person:

1. Read the code on today's main. If the claim no longer holds → `R recheck-record <issue> <id> resolved --at
   origin/main --note "<what resolved it>"`.
2. Otherwise fix it, as `fixing.md` says. **One finding = one branch `code-review/<issue>-<claim>` from `origin/main` =
   one commit = one PR**, with `Refs #<issue>` in the commit message. Check the changed module as far as you can and say
   what you could not run. If you added a `Rule:` line to a test, run `python3 script/spec_links.py sync` and commit the
   spec's updated `Tests` line with it. If the git identity is empty, pass the speaker's name and email with `-c`.
3. Say in one line where you push, then push and open the PR against main with `--label code-review-fix`. The body has
   `Refs #<issue>`, the finding, what you checked and what you could not, and ends with
   `<!-- code-review-fix: <id> fp=<fp> issue=<issue> -->`. **Never push to the default branch and never merge.**
4. `R done <issue> <id> "<PR url> <commit sha> — <one line>" --claim <claim>`.

A choice a person would make goes into the PR under 사람이 정할 것, never into a separate issue. If another open PR
changes the same file, name it in the PR body.

## When the person steps in

| The person says | Action |
|---|---|
| a finding is a false positive | `R skip <issue> <id> "<reason>" --claim <claim>` and close its PR |
| hold it / later | `R release <issue> <id> --claim <claim>` |
| move it to an issue | `R spinoff <issue> <id> --claim <claim>` |
| it is already resolved | read main first, then `R recheck-record <issue> <id> resolved --at origin/main --note "<PR or commit>"` — not `skip`, not `done` |
| a recheck closed it wrongly | `R release <issue> <id>` |

## Wrap up

Release any claim you did not handle. Report `R status <issue>` and `R close-check <issue>`; for failed units ask
whether to rerun them. If nothing is left, say the run issue can be closed — closing is the person's act. If intent unit
comments carry open questions, give their count and ask the person; the answer settles into that spec's card or an issue.

Findings moved to separate issues are rechecked with `R recheck --spinoffs [--prepare]`; a `resolved` one gets the label
`looks-resolved`, and closing it is the person's act.

## The nightly run

`nightly.py` (procedure in `NIGHTLY_RUN.md`) runs every day without a person and uses this skill's units, findings and
comment format as they are. Its agents only write files; the orchestrator posts the issue comments and opens the fix
PRs. Each night's run issue carries over the previous issue's open findings, so `R runs` continues the latest one.

## What to keep

- Review, validation, recheck and dedup sub-agents never edit source; they write only under `docs/code_review/` and call
  `R unit-comment` / `R recheck-record`. Fixes come from this conversation or from the nightly fix agents.
- Run issues and spin-off issues go up under the GitHub identity of the person running this. A finding is the review
  agent's judgement, not the person's decision — leave a spin-off issue's body as it is, with its source stated.
- Several conversations may work on one run issue: only the first claim of a finding counts, and a verdict is accepted
  only with that claim.
- `docs/code_review/` is a gitignored workspace; the shared record is the run issue.
