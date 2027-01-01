# `docs/research/` — DAQUV's research corpus

> The rules file for this unit. Where it sits among the repository's documents: `docs/AGENTS.md`, 「세 칸에 안
> 들어가는 것」. It is not spec, adr or deployment, and none of those depends on it; a product document may cite a
> file here by repo-relative plain path.

## Mission — what this research is for

This research corpus is a **research lab that feeds ideas, through daily checks, into *what we build***. *It is not a standalone research lab.* That "what we build" is not a single product but one **reflexive flywheel** — *run our own company agent-natively with QUVI (internal N=1) → generalize that pattern → sell it as the enterprise solution QUVI → use that QUVI ourselves again to become even more agent-native*. The organization (internal) and the product (sold) are not separate recipients but two phases of the same flywheel, and **internal operating concerns are the seedbed of future product concerns**. Casting a wide net in research collection is a virtue, but not an end in itself — it is a means to **send, every day, ideas that touch this flywheel's open questions and decisions**. The overriding premise of the nightly discovery scan and every skill (`research-curate`/`daily-news`/`research-add`/`research-progression`…):

- **terminal good = "an implication to give the flywheel today", NOT "intake into the archive".** Admitting a paper as CORE/KEEP is a means; the end is to synthesize what that material gives to which open question/gap and route it toward the product/organization side. Collection that scores high only on research value (rigor/novelty) but is inert to the flywheel is treated as falling short of the goal.

**The end the flywheel serves is a society that runs on data science** — institutions, and one day nations, deciding on a correct analysis of the data they already produce. What makes that look impossible is that a society's data is born scattered and stays that way: new sources appear faster than anyone can integrate them, some seams are drawn by law, jurisdiction and privacy, and what the data means keeps shifting. Bringing everything into one platform first breaks at exactly that scale, so QUVI's bet is to analyze data correctly where it lives, under a boundary that holds the authority and ties every statement to a person (`README.md` § Where quvi-data is going). Our own company is the first place this runs (the internal N=1); the institutions we then carry it to are banks, governments and other mission-critical organizations. **Enterprise-scale NL2SQL is the entry point** — anyone asking any database in natural language — and the hard problems the end sets are meaning that differs from source to source, history the sources overwrite, and telling cause from correlation. Every category in this corpus exists to support, accelerate or extend that trajectory ([what each category is for](RESEARCH_THEMES.md#what-each-category-is-for)).

## Product Context

### Benchmark Anchor
**Spider 2.0 leaderboard standing (DAQUV, https://spider2-sql.github.io/)** — QUVI was the **only architecture to rank #1 in all three sub-benchmarks (Snow / Lite / DBT) at announcement**. Recorded scores: **Snow 94.15** (QUVI-3 + Gemini-3-pro-preview), **Lite 65.81** (QUVI-2.3 + Claude-Opus-4.5), **DBT 17.65**. This is the **durable copy**: the product's `README.md` and `docs/spec/` do not carry the standing, so nothing that rewrites them can drop it.

### Categories

`nl2sql` · `dba_agent` · `agent_engineering` · `agent_evaluation` · `zero_trust` · `context_memory` · `model_training` · `ontology` · `foundations`

Scope, out-of-scope, boundary rules, and the 2026-06/07 split history: [`RESEARCH_THEMES.md`](RESEARCH_THEMES.md) — the single source for all of it.

**Benchmarks outside NL2SQL do not enter the corpus unless widely adopted.** NL2SQL benchmarks (Spider, BIRD and their successors) are our own yardstick and are always in scope. A new benchmark or dataset for general agent evaluation is a measurement instrument for someone else's system, and it earns a place only once the field cites it broadly enough that we would meet it in the papers we already hold. A daily-news draft whose contribution is such a benchmark is rejected as off-axis.

**We consume coding agents; we do not build them.** DAQUV runs a bought coding agent and wants to combine it well with QUVI — QUVI as the data tool the coding agent calls — not to improve how a coding agent works inside. So material whose contribution is a coding agent's internals is off-axis in every category: its harness, context compaction, repository retrieval, memory, tool routing, sandbox security, training, and benchmarks or evaluations of coding agents. What stays in is the consumer side: how an agent like ours calls QUVI or other data tools (MCP exposure, identity passing, the shape of the tools it is handed). General coding-agent practice is not collected in any category ([RESEARCH_THEMES § Software Development Practice](RESEARCH_THEMES.md#software-development-practice-out-of-scope)).

**quvi-data is a door any orchestrator may call, and quring is our own.** The company ships its own agent (`quring-agent`), which reaches quvi-data under the same MCP contract as any outside orchestrator (`README.md` § Who calls quvi-data). Multi-agent coordination stays off-axis in every category. What stays in is the seam: how an orchestrator calls a data agent — direct tool calls or delegation, the tool surface QUVI exposes, identity and provenance across the hop ([RESEARCH_THEMES § Agent Engineering](RESEARCH_THEMES.md#agent-engineering), the data-MCP seam sub-line). The market argument behind the data door is in the `thinking` issue [#12391](https://github.com/daquv-core/q-platform/issues/12391).

### Thinking Space

Argument notes — product concerns, company direction, exploring new fields, experiment design — are GitHub issues
labelled `thinking` in this repository
(`gh issue list -R daquv-core/q-platform --label thinking`), kept apart from the research categories and
outside skill scope. A note is revised by editing its issue body, so the issue reads as the current argument.
The NL2SQL benchmark landscape note is in `daquv-core/quagmire` (issue #15), beside the benchmark it feeds.

### The unit's layout — what earns a place at `docs/research/`

The unit's root is for the entry point (this file), the ledgers the scripts own (`catalog.json`, `removed.json`), the
research category directories, `competitors/`, `sources/`, `scripts/`, and the prose that belongs to no single
category (`RESEARCH_THEMES.md`, `SATURATED_LINES.md`, `COMPETITOR_REPOS.md`, `NIGHTLY_RUN.md`, `TODO.md`, and the
references the skills share, `shared-reference.md` and `SKILLS_OVERVIEW.md`). Placement follows what a file *is*,
not who cites it — a document is content, and content does not sit beside the category directories it would
otherwise be mistaken for. `daily_check/` is the nightly run's state — reports, discovery output, candidates, drafts,
judged records — and is not on `main` (the root `.gitignore`): it is a worktree of the state branch
`research-daily-queue`.

The skills that operate on the unit live with the repository's other skills, in `.claude/skills/`: `daily-news`
(the approval queue), `research-add`, `research-curate`, `research-rm`, `research-star`, `research-progression`,
`competitor-sync` and `read-pdf`. Each names this unit in its own name or description, so it does not trigger on
the coding work the rest of the repository is for.

### The product's documents — read in place

The product's definition and contracts are in this repository: `README.md` (why the product has the shape it has),
`docs/spec/` (what is true now) and `docs/adr/` (why it was decided). They are read in place, at the commit checked
out — nothing in this unit mirrors them. A unit document that needs a product fact cites the file that owns it as a
repo-relative plain path in backticks (`docs/spec/semantic_layer.md`) and never restates it: a restatement goes stale
the day the spec moves while still reading plausibly. `scripts/check_product_refs.py` checks that every such path
still resolves. The company's own agents and how it runs on them are not documented in this repository; a research
judgment about the organization (the internal N=1) names the agent or practice in words.

Nothing here writes into the product's documents as a side effect: `build_catalog.py mv` reports the lines elsewhere
in the repository that name the moved path, and the mover fixes them in the same change. Competitor and peer
repositories are read upstream, on demand (`scripts/competitor_repos.py`), never from a checkout kept beside this one
— a local tree drifts while reading plausibly — so every script and skill runs the same in a fresh sandbox, a
scheduled run and on a host.

### Running the scripts

Paths written inside this unit — catalog `file` values, `scripts/…`, `competitors/…`, `daily_check/…` — are relative
to `docs/research/`. Commands are written from the repository root, as `python3 docs/research/scripts/<script>.py`,
and every script resolves its paths from its own location (`scripts/unit_paths.py`), so each runs the same from
any directory. `scripts/daily_check.sh` moves into the unit before it works. The Python dependencies are in
`requirements.txt`. The checks to run after a change to the unit:

```bash
python3 docs/research/scripts/build_catalog.py check        # catalog.json against the files on disk
python3 docs/research/scripts/validate_catalog.py           # catalog schema and graph
python3 docs/research/scripts/check_doc_budget.py           # the document contract
python3 docs/research/scripts/check_competitor_reads.py     # no competitor snapshot narrates the product
python3 docs/research/scripts/check_product_refs.py         # every cited product document exists
python3 docs/research/scripts/cleanup_dangling_refs.py --check
```

### Changes reach `main` only by PR

Every change this unit makes to `main` — documents, `catalog.json`, `removed.json`, `competitors/`, the census, a
category `AGENTS.md` — is a PR a person merges. A skill or the nightly run works on a branch `research/<kind>-<YYMMDD>`
and ends with one PR (`scripts/research_pr.py`: `start <kind>` takes the branch, or the branch of that kind's PR still
open; `open <kind>` commits `docs/research/`, pushes the branch and opens or extends the PR). Nothing in the unit pushes
`main`.

The night's own state is not `main`'s: the reports, `_raw/`, `_candidates/`, the approval queue's drafts and the judged
records live on the state branch `research-daily-queue`, checked out as a worktree at `daily_check/` and pushed directly
(`scripts/pop_daily_queue.py`, which names the branch in one constant). A judgment is recorded there when it is made and
stays until `origin/main` holds its result, so the night's gate does not offer again an item whose PR is still open.

### Answering Questions — Knowledge-First Policy
1. **First**: Load `catalog.json` (`docs/research/catalog.json`) → filter by keywords, category, type, date, difficulty, verdict → identify relevant documents
2. **Then**: Read the matched `.md` files — a **digest + lineage, never the content**. They answer *what we hold, how it connects, and what we judged* (the last in catalog Tier 3) — nothing about what a source says.
3. **A question about a source — its claims, method, authors, worth — is answered from the source.** Follow `[original]`; for YouTube read the cached transcript in [`sources/`](sources/README.md). This is not the search gated in 4 and needs no permission. **A digest's brevity is never evidence about its source** — every document is short by mandate, so judging one from its digest, or from how neighbours frame it, reads authoritative and rests on nothing.
4. **The gated step is web search, not knowledge**: say what is missing and ask before searching the open web beyond the cited source
5. **When supplementing**: distinguish what this corpus holds from what came from anywhere else

**"How to build/refine a knowledge storage" is two different questions.** *Agent runtime memory* (inference-time, read by the agent itself — decay, conflict, retrieval bottleneck) and a *curated research corpus* (accumulation-time, read by people and agents — selection, organization, linking) share only the phrase "store knowledge." Answer whichever the asker means and do not bundle the other in.

## Memory & Preferences

Do not keep a separate memory directory for this unit. Its memory is recorded in this file (`docs/research/AGENTS.md`).

**Write to shared ledgers in English.** `build_catalog.py` refuses a `--reason` containing Hangul; the reason it does is in that function's docstring.

**Deleted things leave no note.** State the rule that stands and why it is right — never what was removed, when, or that it must not come back. No "X was deleted on DATE", no "do not reinstate Y", no paragraph explaining machinery the reader cannot see. The one exception is a claim we asserted and that proved false: correct it explicitly, because someone may have acted on it. (Unrelated to `removed.json` tombstones above, which are ledger rows, not prose.)

**Numbers in this file must be dated or delegated.** A count of current state decays silently while still reading plausibly — the same failure as a citation by line number. Give the date it was measured, name the script that computes it (`build_catalog.py check`, `check_doc_budget.py`), or label it as a target rather than a measurement.
