# grrqg4. The research corpus moves into `docs/research/` — a plain copy of knowledge-storage, without its history — Decision Record

> Date: 2026-12-24
> Decision: daquv-core/knowledge-storage's research corpus (the nine category directories, the `catalog.json` and
>   `removed.json` ledgers, `sources/`, `competitors/`, the scripts and their rules) is copied into this repository under
>   `docs/research/` from commit `ad1b8d3b923d0d2d4cc0a515aa193ba54905bda5`. Its skills come to `.claude/skills/`, six of
>   them renamed. Its mirrors of this repository's product and of the company are not carried; the corpus reads the
>   product's own documents in place. Its changes reach `main` only by PR; the night's state lives on a state branch.
> Rejected: archive-only (leave knowledge-storage where it is, read-only) — the nightly run and the morning approval queue
>   are live and would keep a second repository alive to serve them; a subtree or merge with history — 147 MB and 308 commits
>   of churn over files most of which were rewritten many times, for a history that stays readable in the old repository;
>   a top-level `research/` — it is documents and the ledgers that index them, and documents live under `docs/`;
>   keeping knowledge-storage's direct commits to `main` from the nightly run and the skills — this repository's `main`
>   moves only by merged PR.
> 영향 도메인: repo composition (`docs/`, `.claude/skills/`) — no product spec. `docs/AGENTS.md` (*세 칸에 안 들어가는 것*,
>   *다른 repo 와의 관계*).

## 1. Context

- knowledge-storage was the research lab that fed ideas into the product: digests of papers and posts in nine
  categories, a catalog with verdicts and a lineage graph, competitor snapshots, a nightly discovery run and a morning
  approval queue. It lived beside this repository after the 2026-08-05 submodule split.
- To say anything about the product it kept a mirror of it — `docs/PRODUCT_ARCHITECTURE.md`, regenerated from this
  repository's `README.md`, `docs/spec/` and `docs/adr/` by its `product-spec-sync` skill — and a map of the company,
  `docs/COMPANY_ARCHITECTURE.md`, regenerated from the internal agent repositories by `org-arch-sync`. Category rules,
  competitor reads and the curation rubric cited both by heading anchor, and a check kept the anchors resolving.
- A mirror is a second product surface: it is right only as of its last sync, and every nightly run began by paying
  for two of them before any candidate was judged.

## 2. Decision

**(1) Where.** `docs/research/` is a unit outside the three boxes, listed in `docs/AGENTS.md` *세 칸에 안 들어가는 것*.
Its rules are `docs/research/AGENTS.md`, which replaces knowledge-storage's `CLAUDE.md`; no root `CLAUDE.md` pointer is
added, since the `docs/AGENTS.md` table is where this repository lists what sits outside the boxes.

**(2) What moved**, as a plain copy of the source commit: the nine category directories (`nl2sql`, `dba_agent`,
`agent_engineering`, `agent_evaluation`, `zero_trust`, `context_memory`, `model_training`, `ontology`, `foundations`),
`catalog.json`, `removed.json`, `sources/`, `competitors/` (with `repos.json`), `scripts/`, `requirements.txt`,
`RESEARCH_THEMES.md`, `SATURATED_LINES.md`, `COMPETITOR_REPOS.md`, `NIGHTLY_RUN.md`, `TODO.md`, `shared-reference.md` and
`SKILLS_OVERVIEW.md`.

**(3) Skills.** They join this repository's `.claude/skills/`, renamed where the old name was a generic verb that would
collide with work on the product: `daily-check` → `daily-news`, `add` → `research-add`, `curate` → `research-curate`,
`rm` → `research-rm`, `star` → `research-star`, `review-progression` → `research-progression`. `competitor-sync` and
`read-pdf` keep their names. The approval queue's branch is `research-daily-queue`
(`docs/research/scripts/pop_daily_queue.py`, `QUEUE_BRANCH`); nothing is created on the remote until the first `--push`.

**(4) What did not move, and why.**

| Not carried | Why |
|---|---|
| `PRODUCT_ARCHITECTURE.md` and `product-spec-sync` | The product's documents are in the same checkout; a citation is now a repo-relative path to the owning `README.md`, spec or ADR (`docs/research/scripts/check_product_refs.py` keeps them resolving) |
| `COMPANY_ARCHITECTURE.md` and `org-arch-sync` | No document in this repository owns the company's agent map; the pointers to it were dropped rather than repointed |
| The five passages where the mirror named an outside vendor | Not dropped: they are claims about the landscape, not product facts, and now live in `docs/research/competitors/COMPARISONS.md`, each beside the spec that states the product's side, under `competitor-sync` |
| `DOC_CONVENTION.md` | This repository's own `docs/DOC_CONVENTION.md` is the canonical one |
| `daily_check/` (reports and the 17 drafts on the old `daily-queue` branch) | A draft has a lifetime of days and is either approved or rejected; reports restart in the new home |
| `git_push.sh`, `quvi_path.py`, `check_pa_anchors.py` | They served the separate repository and the mirror; `check_pa_anchors.py` is replaced by `check_product_refs.py` |
| `.tmp/`, `__pycache__/`, logs, `catalog.json.lock` | Local state; ignored by `.gitignore` |

**(5) Changes reach `main` only by PR.** The nightly run writes nothing to `main`: its reports, discovery output,
candidates, drafts and judged records live on the state branch `research-daily-queue`, a worktree at
`docs/research/daily_check/` that is pushed directly. `competitor-sync`, the morning queue (`daily-news`) and the
`research-*` skills each work on a branch `research/<kind>-<YYMMDD>` and end in one PR against `main`
(`docs/research/scripts/research_pr.py`). While a kind's PR is open, the next run adds to it rather than opening a
second one that would edit the same `catalog.json` lines. A queue judgment is recorded on the state branch when it is
made and kept until `origin/main` holds its document or tombstone, so the nightly gate does not offer an item again
while its PR waits; tombstone sightings are recorded there too, not in `removed.json`.

**(6) Where the old texts are.** The dated capture log in `docs/research/competitors/AGENTS.md` still says "PA" and "CA";
it is history and was not rewritten. Those names refer to knowledge-storage's files at the source commit above.
Ledger strings in `catalog.json` that name an old skill or file are history too and were left as written.

## 3. Why

- **One checkout instead of a mirror.** Once the corpus sits beside `README.md` and `docs/spec/`, reading the product
  costs nothing and cannot be stale. The mirror's sync, its anchor check and the nightly preface that ran them stop
  existing instead of being maintained.
- **History stays where it is.** The old repository keeps every commit and can be archived read-only; importing it would
  put 147 MB and 308 commits into this repository's history for files this repository will mostly rewrite again. The
  source commit is named here and in the pull request, so any file can be traced to its last state there.
- **`docs/` is where documents go.** The corpus is documents plus the ledgers that index them and the scripts that keep
  both consistent. A top-level `research/` would sit beside the code modules and read as one.

## 4. Consequences

- No product spec changes. `docs/AGENTS.md` lists `research/` among the things outside the three boxes and no longer
  calls knowledge-storage an outside repository or names a reverse sync. Frozen ADR bodies whose `Provenance:` names
  `knowledge-storage/thinking/X.md` keep that plain text.
- A merged PR is the only way a document, a verdict or a tombstone reaches `main`; an unmerged daily-news PR holds back
  that day's documents, and its judged records keep the gate from re-offering them meanwhile.
- The `thinking` issues stay in daquv-core/knowledge-storage until someone decides where argument notes live.
- The scheduled nightly run is still pointed at knowledge-storage; it has to be pointed at this repository's
  `daily-news` before the old repository is archived.

## Appendix

### Changelog
- **2026-12-24** — Written with the copy.
- **2026-12-24** — Decision (5) added, in a follow-up PR: the unit's changes reach `main` only by PR, and the night's state lives on the state branch.
