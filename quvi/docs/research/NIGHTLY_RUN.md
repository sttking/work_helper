# Nightly Run — running the daily check

Asked to *run* the daily check — by a schedule or by a person — is asked for one night's work: the competitor snapshots brought up to date, then the night's candidates found, judged and drafted into the approval queue. Walking that queue is the `daily-news` skill, a different request.

This file says what the night must leave behind and which rules it is held to. How to get there is the run's own call — the order below is only what the outputs depend on. Paths are relative to `docs/research/` and commands are run from the repository root ([AGENTS.md](AGENTS.md) § Running the scripts).

## What the night leaves

| Where | What |
|---|---|
| a PR against `main` | the `competitor-sync` change when it changed something, from a branch `research/competitor-sync-<YYMMDD>` |
| state branch `research-daily-queue` | the report `<DATE>.md`, `_raw/`, `_candidates/<DATE>/` and a draft for every CORE/KEEP candidate under `_staged/<DATE>/` — the `daily_check/` worktree, published by `docs/research/scripts/daily_check.sh report` and `publish` |
| the answer | the competitor drift report and its PR, the report's counts, the queue status, anything left for a person |

**The night writes nothing to `main`.** Every change to `main` is a PR a person merges; the state branch is not `main` and is pushed directly. `<DATE>` is the KST date. A clone with `git config user.name` / `user.email` set to the person the run acts as, and `gh` signed in; every commit and PR is made under that identity.

## Before the candidates — `competitor-sync`

The night's drafts are judged in the morning against what this unit holds. What the product is needs no refresh: its `README.md`, `docs/spec/` and `docs/adr/` are in the same checkout and are read in place. What the competitors ship moves without anything here moving, so the night first runs `competitor-sync` exactly as its `SKILL.md` says — `competitors/` and the five comparisons in `competitors/COMPARISONS.md`. It comes before the candidates are judged, since a verdict leans on what it refreshes.

**The sync ends in a PR before the candidates start** — a conversation's sandbox ends with the turn, and an edit left in the working tree is lost. It works on the branch `python3 docs/research/scripts/research_pr.py start competitor-sync` gives it and ends with `research_pr.py open competitor-sync`, the PR body being its report. While an earlier competitor-sync PR is still open, `start` checks that branch out and the night's change is added to it, and the answer says so — one open competitor-sync PR at a time. A sync that found nothing to change makes no branch and no PR, and says so. Afterwards the checkout goes back to `origin/main` (`git switch --detach origin/main`), so the candidates are judged against what `main` holds.

**Nobody is there to answer.** A skill step that asks a person — a new competitor capture, a user who contradicts a repo — is written up in the answer, not acted on. A sync that fails ends that sync only: say what it printed, and go on. The daily check is the job; the sync is its preface.

## The candidates

`scripts/daily_check.sh` holds the parts that must come out the same every night, and runs no agent. Its four subcommands are the checkpoints between the run's own work:

| Subcommand | Before it | It does |
|---|---|---|
| `prepare` | — | checks the clone, takes the state branch from origin (making `daily_check/` its worktree), prints the night's paths |
| `gate` | discovery | splits the discovery JSON into `daily_check/_candidates/<DATE>/<stem>.json`, writes the verdicts of what is already registered, tombstoned, judged in the queue with its PR not merged yet, or waiting in the queue, and lists the stems still to judge |
| `report` | a verdict for every listed stem | assembles the report, publishes the state branch, lists the CORE/KEEP stems to draft |
| `publish` | the drafts | writes the queue metadata and the report's staged section, publishes the state branch |

Each can be run again on the same day; what is on disk for the date is reused, and a verdict already judged is kept. A tombstone that reappears is recorded in `daily_check/_reappeared.json`, not in `removed.json`.

### Discovery

[`scripts/discovery.md`](scripts/discovery.md), Phases A and B, without its "User Selection → Add" section. It leaves two files:

- `daily_check/_raw/<DATE>.md` — the results in that file's Results Presentation format, under `# Daily Check — <YYYY-MM-DD>`, with scan metadata (timestamp, candidates per category) at the bottom. The report embeds everything from `## New Content Candidates` on.
- `daily_check/_raw/<DATE>.json` — the **Recommend** candidates only, valid JSON:

```json
{"date": "2026-04-03", "candidates": [
  {"seq": 1, "type": "paper", "arxiv_id": "2604.XXXXX", "title": "…", "authors": "First Author et al.",
   "date": "2026-04-03", "subject": "cs.AI", "abstract": "2-sentence summary", "category": "agent_engineering",
   "recommend_reason": "…"},
  {"seq": 2, "type": "blog", "title": "…", "url": "https://…", "source": "LangChain",
   "description": "…", "category": "context_memory"}
]}
```

`seq` runs across all candidates from 1; `category` is the Recommend line's primary category.

### Verdicts

Every stem `gate` lists gets `daily_check/_candidates/<DATE>/<stem>.verdict`. The rules are [`.claude/skills/research-curate/rubric.md`](../../.claude/skills/research-curate/rubric.md) and [`RESEARCH_THEMES.md`](RESEARCH_THEMES.md) — read in full for each judgment, never recalled — with these bindings for a candidate that is not yet registered:

- **Evidence** is the candidate itself (a paper's abstract; a blog's fetched page), its nearest registered works (`build_catalog.py search`), a blog source's earlier installments, and the census row of the line it attaches to (`progression_drift.py --lines --category <c>`). Saturation is a property of that line — never of the category, never of a top-5 search.
- **Difficulty** follows [`research-curate/reference.md`](../../.claude/skills/research-curate/reference.md).
- **The verdict is reported after every cap** the rubric imposes — Pre-filter ceiling, saturation demotion, FR=N — the lowest wins, and RATIONALE names the cap. The rubric's Displacement re-judgment does not apply before registration.
- **A MISPLACED paper may be relocated once**, only to a single clearly best category; then CATEGORY is the target and RELOCATED_FROM the original.
- CATEGORY is always one of the categories `RESEARCH_THEMES.md` defines.

The file ends with this block, which `report` and `publish` parse (last match wins, so reasoning above it is harmless):

```
DIFFICULTY: L{1-4}
THEME: Y|N
RIGOR: Y|N            (paper)   — DEPTH: Y|N for a blog
NOVELTY: Y|N
FR: Y|N
SUMMARY_KO: one Korean line — what the material does and what came out of it; no verdict, no implication
VERDICT: CORE|KEEP|PERIPHERAL|REVIEW|MISPLACED|REMOVE|DUPLICATE
RATIONALE: 1-2 sentences, naming any cap
PROGRESSION: one line — the line it attaches to, 1-3 nearest prior works, the claim-level delta, the census row (e.g. `AA-7 DENSE n=40 +17/60d`)
CATEGORY: the final category
RELOCATED_FROM: the original category if relocated, else empty
```

### Drafts

For every stem `report` lists, three files in `daily_check/_staged/<DATE>/`:

1. `<stem>.md` — written as the [`research-add`](../../.claude/skills/research-add/SKILL.md) skill writes a document, stopping before its catalog step: header (`**Source**` / `**Difficulty**` / `**Verdict**`) plus `## Abstract` (paper) or `## Summary` (blog), nothing else — no `## Progression`, which is wired at approval, and none of the headings [`check_doc_budget.py`](scripts/check_doc_budget.py) forbids.
2. `<stem>.target` — one line, `<category>/<filename>.md`, where it will live once approved.
3. `<stem>.source.txt` — the fetched source, verbatim. It is what the morning reader asks follow-up questions against, and for a blog the only copy that will last.

Nothing is registered at night: no `build_catalog.py` write, no file under a category directory, no git command in `daily_check/` — `daily_check.sh` commits it. A candidate that turns out to be registered already is skipped and said so.

## When something fails

A failed sync has filed nothing: say what it printed. A failure in the candidates half is filed as an issue in this repository titled `daily_check <DATE>: <step> failed` — unless one is already open — with what failed, the evidence and what to check. A night that ends with no drafts because a step failed is not a quiet night; say which step.

## After

Answer with the competitor drift report in a few lines (what moved, or that nothing did; its PR, or that none was opened; what was left for a person to decide), then the counts from the report and `python3 docs/research/scripts/pop_daily_queue.py --status`.
