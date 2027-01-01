---
name: competitor-sync
description: "Brings competitor intelligence up to date in one pass — checks every open-source competitor repo for movement, then re-checks the doc snapshots of whichever vendors moved. Use when: competitor sync, sync competitors, update competitors, 경쟁사 업데이트, what did competitors ship, competitor changed, refresh competitor docs, check ref repos"
---
# competitor-sync — the one trigger that closes both halves

> **Paths.** The research corpus is `docs/research/`. A path below that does not start with `docs/` or `.claude/`
> is relative to it (`catalog.json` is `docs/research/catalog.json`), and a file command such as `mv` or `rm` runs
> there. The scripts run from the repository root (`python3 docs/research/scripts/…`) and take the same unit-relative paths.

Competitor intelligence lives in two places that **answer the same question and were built with
opposite economics**, which is why they need one entry point rather than two habits:

| | Where | Economics | Trigger before this skill |
|---|---|---|---|
| **Doc snapshots** | `competitors/<vendor>/*.md` + `catalog.json` `competitor_docs` | per-vendor, one URL at a time | *"I reached for it"* — [competitors/AGENTS.md](../../../docs/research/competitors/AGENTS.md) |
| **Source code** | the repositories in `competitors/repos.json`, read upstream | batch; one command yields a landscape diff | by hand |

Neither half knew about the other. **This skill is the join**: a repo that moved makes that vendor's
doc snapshots suspect, and that is the only cheap signal we have that a snapshot has gone stale —
a docs page cannot tell you it has not caught up with the code.

**Scope: `competitors/` only** — the doc snapshots and the repository ledger. Never touches `entries`.

## Where the repositories are

Upstream, and nowhere else. `competitors/repos.json` keeps, per repository, the commit it was last read at;
`scripts/competitor_repos.py` compares that with upstream's head and clones on demand under `.tmp/ref/`, which is
disposable. So this skill runs the same in a fresh sandbox and on a host. Dated provenance lines in
`competitors/` (*"read at `~/src/ref/WrenAI` @ `<sha>`"*) record where a clone was at the time; they are not paths to run.

## Run it when

1. **Every night, as the sync that opens the nightly run**
   ([NIGHTLY_RUN.md](../../../docs/research/NIGHTLY_RUN.md)) — before the candidates are judged, since a verdict
   leans on what it refreshes.
2. **The user asks what a competitor changed, shipped, or released**, or asks to update competitors.
3. **Before capturing or refreshing a vendor that has a repo.**
4. **Before leaning on a claim about repo structure, paths, licences or file layout** — verifiable only
   against the repo, and a stale docs page reads as confirmation.

What the nightly run buys is a movement noticed the night it lands rather than the day someone reaches
for a claim about that vendor. What it does not do is re-fetch doc snapshots on the calendar: a snapshot
is re-read only for a vendor whose repo moved, or when someone reaches for it, so a night where nothing
moved costs one command and ends in one line. **Unattended, the skill decides nothing that the table
below marks as a scope decision** — a new capture is proposed in the run's answer and not written.

## Procedure

**1 — Read the MOVED column.**

```bash
python3 docs/research/scripts/competitor_repos.py     # every repo: the commit last read, upstream's head, MOVED
```

A repository reported `UNREACHABLE` was not checked — say so; it is not "nothing moved". **If nothing moved, stop
here**: no branch, no PR. Otherwise, before the first edit, take the working branch:

```bash
python3 docs/research/scripts/research_pr.py start competitor-sync   # research/competitor-sync-<YYMMDD>, or the open one
```

When an earlier competitor-sync PR is still open, `start` checks its branch out and this run's change is added to that
PR — say so in the report; never open a second competitor-sync PR.

**2 — Map moved repos to vendors.** Repo names are not vendor names:

| Repo | Vendor | Repo | Vendor |
|---|---|---|---|
| `WrenAI` | wrenai | `denodo-ai-sdk` | denodo |
| `cube` | cube | `alation-ai-agent-sdk` | alation |
| `dbt-core`, `metricflow`, `dbt-mcp` | dbt | `thoughtspot-mcp-server` | thoughtspot |
| `unitycatalog`, `ontobricks` | databricks | `snowflake-semantic-model-generator` | snowflake |
| `looker-sdk-codegen` | looker | `genai-toolbox` | **google** — *not* looker |
| *(vanna, DB-GPT\*, defog-\*)* | **no vendor** — OSS peers, not tracked as competitors | `ossie`, `ossie-converters` | **no vendor** — a peer/standard (Apache Ossie), see below |

**`looker` and `google` are two bindings of one vendor, and the mapping is not interchangeable.** `looker-sdk-codegen`
moving is evidence about the composer (`competitors/looker/`); `genai-toolbox` moving is evidence about the
SQL-generating Conversational Analytics API (`competitors/google/`). Crossing them argues the opposite of the truth —
that is the error the 2026-08-21 google capture was written to prevent.

**A peer is checked like any repo and is not a vendor.** `ossie` and `ossie-converters` are in the ledger and read in step 3.
When the moved source is one a peer snapshot covers (`competitors/ossie/`), re-read it in step 4, then edit the comparison in
the peer's `thinking` issue to match — edited, never appended to; the issue is the one exception to this skill's `competitors/`
scope. Step 6 does not apply to a peer: no comparison in `COMPARISONS.md`, and no membership test
([competitors/AGENTS.md](../../../docs/research/competitors/AGENTS.md) *Peers and standards*). A new peer is a scope decision — propose it.

**3 — For each moved vendor, read what actually changed before touching any document.**

```bash
python3 docs/research/scripts/competitor_repos.py changes <repo>   # log and diff --stat, last read..HEAD
python3 docs/research/scripts/competitor_repos.py path <repo>      # a checkout, when the code itself has to be read
```

`changes` prints the clone it made and the range, for a `git diff <range> -- <path>` on whatever the stat points at.

Most movement is routine. **Look for the three classes that have historically mattered**: a removed
or relocated subsystem (Wren's May-2026 810-file branch split), a changed tool/endpoint list (whether
a composer conceded a raw-SQL path), and a published artifact drifting from the code (Denodo's
accuracy table stamped one release behind its own tag).

**4 — Only then, re-fetch the `Doc URL` of that vendor's snapshots.** Per
[competitors/AGENTS.md](../../../docs/research/competitors/AGENTS.md), a refresh **keeps filename and `id`; only
`captured_at` moves**. A new file only for a genuinely new subsystem doc.

**5 — Fix the reads in the same pass.** This is the step that gets skipped and the reason the rule
exists: a `## Competitive read` states the vendor's rule and the question it bears on, leaning on vendor
specifics. **If a refresh moved a fact a read leans on, the read is now wrong and must be corrected here,
not later.** Reads quote what they lean on precisely so "what breaks if this number changed" is answerable.
A read never states the product's side — only a pointer to the product's own document (a repo-relative path
into `docs/spec/`, `README.md` or `docs/adr/`) — so there is nothing on that side to fix.

**6 — Carry the finding to [`competitors/COMPARISONS.md`](../../../docs/research/competitors/COMPARISONS.md), because nothing
else can.** A read's highest-value output is a correction to a comparison — *"Alation is a closer equivalent than
Snowflake Autopilot, and on a different axis"*, *"the comparison names one family and the August batch measured a
second"*. A vendor file **may not hold a comparison at all** — a comparison states the product's side, and
`scripts/check_competitor_reads.py` fails on it — and the product's documents (`README.md`, `docs/spec/`, `docs/adr/`)
are the product team's, written from its decisions, not from what a vendor shipped. So `COMPARISONS.md` is the one
place a comparison lives. Whatever a read turns up that is worth keeping about the product's position goes there or
is dropped.

**`COMPARISONS.md` holds five comparisons, and this skill owns them.** They are claims about the external
landscape, set beside a product spec that each section names on its *The product's side* line:

| Section | What it asserts |
|---|---|
| *No metric/dimension split* | which competitors bind a declared query role, and what follows from owning a runtime |
| *Raw-SQL agent on a curated catalog* | the composer-free path's external company |
| *Semantic layer as schema linking* | the description-rich-catalog peers |
| *Agent-as-author over the same catalog* | the nearest external equivalent to the agent's dual contract |
| *Production-usage → gold curation* | the history-mining comparison |

Rules for the edit:

- **Only the vendor side.** What the product does is the cited spec's, and the spec wins where they disagree. If a
  read's finding is that a comparison misstates *the product*, fix the comparison to match the spec; if the spec
  itself looks wrong, say so in the report for the product's owners and stop.
- **A new comparison is a scope decision** — propose it; unattended, do not add a sixth section.
- **Write the standing claim, not the correction event.** *Deleted things leave no note*
  ([AGENTS.md](../../../docs/research/AGENTS.md) → *Memory & Preferences*) applies: the comparison says who the nearest
  equivalent is, never that it used to say someone else.
- **Then thin the read.** Once `COMPARISONS.md` carries the claim, the read keeps the *vendor's* facts, the question,
  and a pointer, and drops everything it said about the product — fact, verdict, first-person plural. This is what
  stops the read from going stale when the spec next moves.
- **Verify, both checks**: `python3 docs/research/scripts/check_product_refs.py` must report `bad: 0`, and
  `python3 docs/research/scripts/check_competitor_reads.py` must report `narrating lines: 0`.

**7 — Mark what was read, then report.** `python3 docs/research/scripts/competitor_repos.py mark <repo>…` moves the ledger to
today's head for the repositories whose changes were read in step 3 — and only those: an unread mover stays MOVED for
the next run. The ledger change goes in this run's PR with the rest. Then separate the outcomes; do not blur them:

| Outcome | What it means | Action |
|---|---|---|
| **Nothing moved** | repos and docs agree | say so in one line; stop |
| **Moved, docs still accurate** | routine commits | update `captured_at` only if you re-fetched |
| **Moved, a fact changed** | a read may be affected | edit the doc **and** the read; log it in `competitors/AGENTS.md` |
| **Moved, new subsystem** | not a refresh | propose a **new capture** — ask before writing; it is a scope decision |

**8 — Open the PR.** Every change to `main` goes through a PR; nothing here pushes `main`. Write the report to a file
and hand it over as the body:

```bash
python3 docs/research/scripts/research_pr.py open competitor-sync \
  --title "docs(research): competitor-sync <YYMMDD>" --body-file <report.md>
```

It commits `docs/research/`, pushes the branch and opens the PR — or, on a branch whose PR is already open, pushes to it
and prints that PR. A run that changed nothing opens nothing. Put the PR's URL in the answer.

## What this skill must not do

- **Do not answer "is X a competitor?" from memory, and never leave the answer only in chat.** Check
  the **Declined** table in [competitors/AGENTS.md](../../../docs/research/competitors/AGENTS.md) first — the name may
  already carry a dated verdict, the leg it failed, and what would reopen it. If it is not there, decide
  against the three-leg test **on the vendor's own pages** (third-party pricing aggregators over-report
  on-prem support), then write the row the same day. Five vendors had to be re-checked on 2026-08-31
  because that decision had lived only in conversation.
- **Do not read the MOVED table and stop there.** It is step 1 of 8. A MOVED table with no follow-up is
  the failure this skill exists to prevent.
- **Do not treat repo silence as vendor silence.** Palantir has no open repo; ThoughtSpot, Snowflake,
  Databricks, Looker, Cube and Google expose an SDK or MCP server but **not the platform**. For those, movement
  in the product is invisible here, and the doc-side "I reached for it" rule still governs.
- **Do not generalize from an open surface to the company.** Open-core (Wren) and
  proprietary-platform-with-open-SDK (Denodo, Alation, ThoughtSpot, Snowflake, Looker, Google) both mean an
  absence is evidence about **packaging or about the agent layer**, never about the vendor.
- **Do not write a new capture unasked.** Refreshing is maintenance; capturing is a scope decision.
- **Do not touch `entries`, and do not add competitor docs via a category CLI** — there is none;
  `competitor_docs` is edited in `catalog.json` directly.

## Where the rest of the rules live

- **Refresh policy, the Competitive read bar, vendor coverage, and the capture log**:
  [competitors/AGENTS.md](../../../docs/research/competitors/AGENTS.md).
- **What each repo is for and the group split** (open product / open agent layer over closed
  platform / OSS peers / peers and standards — it decides what a read is evidence *about*): [COMPETITOR_REPOS.md](../../../docs/research/COMPETITOR_REPOS.md).
- **Schema for `competitor_docs`**: [SKILLS_OVERVIEW.md](../../../docs/research/SKILLS_OVERVIEW.md).
