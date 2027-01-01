---
name: research-progression
description: "Reviews the research/topic progression of papers and blogs, and applies reinforcements directly to documents, the catalog related[] graph, and AGENTS.md. Materializes prose links into the graph and uses link-prediction (common-neighbor) to discover and connect missing links. Use when: progression review, materialize, link prediction, review progression"
---
# Unified Progression Reviewer

> **Paths.** The research corpus is `docs/research/`. A path below that does not start with `docs/` or `.claude/`
> is relative to it (`catalog.json` is `docs/research/catalog.json`), and a file command such as `mv` or `rm` runs
> there. The scripts run from the repository root (`python3 docs/research/scripts/…`) and take the same unit-relative paths.

Reviews progression lines across papers and blog posts,
identifies documents lacking prior-work references, and **applies** enhancements directly.
Also reviews **cross-type progression lines** such as paper techniques leading to blog production deployments.

## The surface this skill writes to (2026-09-01 contract)

Since the 2026-09-01 refactor (contract in [shared-reference](../../../docs/research/shared-reference.md) "Document Shape") a document holds **exactly two things**: `## Abstract` (paper) or `## Summary` (blog), and **one** `## Progression`. Nothing else. That single section has two parts, in this order:

```
## Progression
{hand-written lineage prose — optional, one paragraph, this skill's only free-text surface}
- **prev** [Title](relative/path.md) · YYMMDD — why
- **next** [Title](path.md) · YYMMDD — why
- **rival** [Title](path.md) · YYMMDD — why
- **peer** [A](a.md) · YYMMDD · [B](b.md) · YYMMDD
- **see also** [C](c.md) · YYMMDD
```

`prev`/`next`/`rival`/`peer`/`see also` render catalog `related[]` kinds `predecessor`/`successor`/`rival_camp`/`peer`/`see_also`. Lineage kinds get one line each with their note; the rest fold onto one line per kind.

Five rules follow, and none of them may be relaxed:

1. **The bullet list is a *rendering*, not text. Never hand-edit a bullet.** `related[]` (27,324 edges) is canonical and 100% of resolvable edges already appear as body links. To change a bullet, change the edge — `build_catalog.py relate` (its `--note` is what renders after the em dash) or `unrelate`. Hand-editing a bullet creates exactly the prose↔graph drift this skill exists to close, now in the direction nothing detects.
2. **⚠️ Never re-run `scripts/build_progression.py` to "re-render" a document.** It was the one-shot migration and it is **not idempotent against the corpus it produced**: it lifts hand prose only out of a `### Progression` h3 heading, which no longer exists, then drops the whole `## Progression` h2 and rebuilds from catalog — so a second run silently deletes the hand-written prose in ~1,264 documents. (Verified 2026-09-01 on `agent_engineering/250222_blog_how_to_improve_agents_academic_lit_review.md`: prose gone after one splice.) Edit the section in place with Read + Edit.
3. **The prose paragraph is the only free text this skill writes into a document.** Never modify `## Abstract` or `## Summary`, and **never create any other section** — `Key Insights`, `Key Results`, `Methodology`, `Differentiation from Prior Work`, `Limitations`, `Practical Takeaways`, `Overview` and `Related Posts` were deleted from all 4,005 documents, and re-adding one to a single document reopens the cost the refactor paid to close.
4. **This skill does not judge QUVI relevance.** That is `research-curate`'s call, recorded in catalog Tier 3 (`theme_fit` / `verdict`), never in a document.
5. **Papers and blogs now have the same shape, so they get the same check.** The old paper-only checks (differentiation-table row, benchmark-chain row) are gone because their sections are gone; a benchmark comparison that used to be a table row now belongs in the progression prose or in the edge note, if it belongs anywhere.

**Core principle: review first, then apply.** Run the full judgment (Steps 1–8) to produce the report, then directly apply every prescribed edit — the `## Progression` prose, the `catalog.json` `related[]` graph (via `build_catalog.py relate`), *and* the relevant `{category}/AGENTS.md` `## Research Flow Summary` narrative (Step 9). **Every prose progression link has a graph twin**: when you insert a `[Title](path.md)` lineage link into the prose you also materialize the matching `related[]` edge (as of 2026-09-01 the corpus is at **99% prose→graph**, 28 prose edges across 22 docs outstanding — the refactor closed the old backlog, so keeping it closed is now the job). The report is the audit record of what was applied, not a request for permission.

If the invocation explicitly asks for **review only** ("report only"), stop after Step 8 and do not apply — this covers Step 10 as well, whose
candidates then go in the report as an unapplied worklist.

For detailed rules and known progression lines, see [reference.md](reference.md).

## Workflow

### Step 1: Determine Scope

Select a mode based on the input.

| Input | Mode | Scope |
|-------|------|-------|
| Category name (e.g., `nl2sql`, `agent_engineering`) | Category mode | Entire category (papers + blogs) |
| Filename or title | Single mode | Target document + adjacent documents in the same progression line |
| `paper`, `blog` | Type mode | All documents of that type |
| None or `all` | Full mode | All papers + blogs |

### Step 2: Load Document List

1. Run `python3 docs/research/scripts/build_catalog.py list [--category {category}]` to obtain the chronological document list (output is sorted by `date`)
2. Use the `type` field to distinguish papers (`paper`) from blogs (`blog`)
3. Cross-reference with the **known progression lines** in [reference.md](reference.md) to determine each document's progression line membership
4. Also read `{category}/AGENTS.md`'s `## Research Flow Summary` section for existing progression line summaries — this is the **home** category's
   view only. A line a target doc belongs to may live in another category's file; Step 10 finds those and reads them then, so do not try to
   enumerate them here.

### Step 3: Read Documents

Read the md file of each target document. There are only three things in it, and the catalog carries the rest:

- **Header** — date, source, difficulty, verdict (2 lines under the title).
- **`## Abstract`** (paper) / **`## Summary`** (blog) — the substantive claim; the subject of progression-context judgment. **Read-only.**
- **`## Progression`** — the prose paragraph (present? correct?) and the rendered edge list (which lineage the graph already asserts).
- From `catalog.json`, not the document: `keywords`, `related[]` (kinds + notes), `difficulty`, `theme_fit`, `verdict`, `inbound_count`.

What used to be extracted from `Key Results` (benchmark figures) and the differentiation table is no longer in the document — the `[original]` link returns it. If a benchmark chain is the point of an edge, it goes in the edge's `--note` and, if it carries the argument, in the prose.

### Step 4: Identify Progression Lines

Identify progression lines between documents following the judgment rules in [reference.md](reference.md).

**Paper progression lines -- meet 2 or more of 3 criteria:**
1. **Methodological lineage**: Improves / extends / replaces a prior paper's technique
2. **Shared benchmarks**: Evaluates on the same benchmark (Spider, BIRD, SWE-bench, etc.) enabling quantitative comparison — read this off the Abstract and `keywords`, not off a `Key Results` section
3. **Topic overlap**: 2+ core keywords in common and same category

**Blog progression lines -- meet 2 or more of 3 criteria:**
1. **Topic overlap**: 2+ `keywords` in common
2. **Cross-references**: link each other in `## Progression`, or name the other post in `## Summary` / `## Abstract`
3. **Temporal continuity**: Published within 3 months in the same category

**Cross-type progression lines** -- when a paper technique is deployed in a blog production case, or blog empirical findings are validated in a paper:
1. **Paper -> Blog**: A paper's technique / framework is cited as a production application in a blog
2. **Blog -> Paper**: A blog's practical observation becomes the subject of quantitative validation in a paper
3. **Common topic**: 2+ core keywords in common within the same category with methodological connection

Documents included in known progression lines are automatically assigned to that line.
Documents not in any known line may still form new progression lines if they meet the criteria above.

⚠️ **These criteria are category-bound** — the blog rule says "within 3 months *in the same category*", and `reference.md`'s known lines are
listed per category. So a doc whose line lives in another category will read as `STANDALONE` or land in a weaker same-category line here.
That is expected: **Step 10 is where cross-category membership is settled**, after Step 9.3 has materialized the edges it reads.

**Graph-assisted discovery (link prediction).** Beyond reference.md's known lines, surface *missing* edges from the citation graph itself:

```
python3 docs/research/scripts/progression_drift.py --candidates <category/stem>
```

It prints three lists for the target doc: **[1] outbound** and **[2] inbound** prose links not yet in `related[]` (mechanical — these are already-written lineage, materialize directly in Step 9), and **[3] link-prediction** candidates (common-neighbor / Adamic-Adar) that sit in *neither* prose nor graph — the genuinely-missing-ring candidates. Run `progression_drift.py` (no args) for a corpus-wide drift summary. See [reference.md](reference.md) "Graph Materialization & Link Prediction".

⚠️ **Lists [1]/[2] are nearly empty now, and that changes where the work is.** The refactor rendered every resolvable edge into the body, so prose and graph agree on 99% of the corpus (28 outstanding prose edges corpus-wide, 2026-09-01) — the old materialization backlog is closed. Do not read a clean [1]/[2] as "this document's lineage is complete": it only means the body and the catalog say the same thing. **The remaining work is list [3] (edges nobody has ever asserted), the prose paragraph's quality, and Step 10's AGENTS.md membership.** Correspondingly, `--materialize` / `--materialize-starred` are now near-no-ops; they remain valid for the 22 stragglers but are no longer the point of a pass.

**The first-edge blind spot (run this too).** Lists [1]–[3] all presuppose *something already exists*: [1]/[2] need a prose link, and [3]'s common-neighbor score is 0 for a doc whose neighbours share none of the candidate's. Step 10's `--check-membership` likewise only ranks docs that already carry ≥2 lineage edges into a foreign category. So a pair connected by nothing but a **bare-title mention in prose** — no link, no `(YYMMDD)` — is unreachable from the graph, and `find_inbound_refs.py` misses it too because its text-mention rule requires the date before it scores the title. Cover that gap explicitly:

```bash
python3 docs/research/scripts/check_unlinked_mentions.py --category {category}
```

It matches on full title-token overlap with a per-token rarity floor, and suppresses the two dominant false-positive classes (a near-identical sibling already linked on the same line; a title that is really topic vocabulary). ~62% of what it reports is genuine, so apply the same genuine-vs-sibling verification below, plus two more: the phrase may be the citing doc's own **section heading**, and the target may **postdate** the citing doc. *(Measured 2026-08-30: 21 candidates corpus-wide, 13 genuine — including `260310_blog_openai_ih_challenge` cited from `agent_orchestration/` with no edge in either direction, and four foundations docs quoting "Rich Sutton's Bitter Lesson" with the graph holding none of them.)* Note the surface it can search shrank with the refactor — an unlinked mention that lived in a deleted `Key Insights` section is gone with it, so this reads Abstract/Summary and Progression prose only.

**genuine lineage vs. sibling (critical filter for list [3]).** Link-prediction's dominant false positive is the **sibling**: two docs that merely share a common ancestor/hub (both children of the same foundational paper) get surfaced by triadic closure but are *not* a direct progression edge — do **not** materialize them. A candidate is genuine lineage **iff the candidate's own body explicitly names the anchor** as a *plain-text* mention (were it already a markdown link, the edge would be a prose edge, not a prediction). Verify by reading the candidate's Abstract/Summary and Progression prose; the cheap signal is `grep <anchor-YYMMDD> <candidate-file>` finding a real reference — but watch two traps: **temporal reversal** (a predecessor cannot cite a future doc) and **date-token collisions** (same YYMMDD, different doc). When genuine, the mention is an *unlinked text reference*: linkify it (Step 6 prose edit) **and** materialize the edge (Step 9). When it's a sibling, leave it.

### Step 5: Progression Check (papers and blogs alike)

Papers and blogs now carry the identical `## Progression` section, so there is **one** check, not a paper track and a blog track. For each document assign one status.

| Status | Condition |
|--------|-----------|
| `FIRST_IN_LINE` | First document in the progression line (no prior work in the collection) |
| `OK` | `## Progression` exists, and the prose meets the content criteria below |
| `NEEDS_REVISION` | `## Progression` exists but the prose fails the content criteria |
| `NEEDS_CONTEXT` | Belongs to a progression line, but the section has **only** the generated edge list with no prose tying it together, or is missing entirely |
| `STANDALONE` | Independent document not belonging to any progression line |

**Judgment procedure:**
1. Confirm exactly **one** `## Progression` heading exists. Two, or a variant heading (`## NL-PreLLM-Table Progression`, `## CA-10 Progression Context` — 31 such survive the refactor), means the lineage is described in two places: fold it into the one section.
2. Read the prose part (everything above the first `- **prev**`-style bullet). Absent → `NEEDS_CONTEXT` unless `FIRST_IN_LINE` / `STANDALONE`.
3. Present → check it against the OK criteria; fail any → `NEEDS_REVISION`.

**`OK` content criteria** -- must satisfy **both**:
1. **Full progression line description**: References prior documents as **markdown links** wrapping titles in 「」 marks (e.g. `[「Building Effective Agents」(241219)](241219_Building_Effective_Agents.md)`) and describes the line's flow from the beginning. Plain `「Title」` text without a link is `NEEDS_REVISION`.
2. **Advancement description**: Specifically describes what each prior document covered and how this one advances upon them.

**`NEEDS_REVISION` judgment reasons** (one or more apply):
- Does not clearly identify prior documents by title (uses dates only, vague expressions like "same day")
- References prior documents but the advancement description is vague (e.g. "continuing the previous discussion")
- The referenced predecessors are not the correct predecessors in the progression line
- Mentions only some predecessors without describing the full progression flow
- **Temporal inconsistency**: References documents published AFTER this document's date (a document cannot build upon future work)
- **Non-existent reference**: References a document not in the collection (deleted, renamed, never added)
- **Unlinked text mention**: References a predecessor as plain `「Title」` or `Title (YYMMDD)` instead of a markdown link. Detect via `python3 docs/research/scripts/find_inbound_refs.py <category>/<stem>` on the referenced doc, or check whether the title appears without a surrounding `[...]` wrapper
- **Contradictory standalone**: Declares "this is a standalone entry" but then makes progression-line-style comparisons
- **False line membership**: Claims membership in a progression line where the document is not registered in reference.md
- **Author/speaker name substitution**: Uses author names (e.g. 「Andrej Karpathy」) instead of document titles
- **Range notation**: Uses 「A」~「B」instead of listing each predecessor individually
- **Peer positioning**: Describes contemporaneous convergence ("forming the three major axes") instead of sequential advancement
- **Dead-section reference**: Points at a section that no longer exists ("see Key Results below", "as the Methodology section shows"). 94 such lines across 94 files survive the refactor; fix any you touch — rewrite the clause to carry the fact or drop it, and never fix it by re-creating the section
- **Restates the bullets**: Prose that only re-lists the edges the generated list already shows adds nothing. Prose earns its place by saying what the *shape* of the line is — what the dispute is, what changed hands, which position had no owner

### Step 6: Generate Improvement Suggestions

One suggestion type, for both document types.

**`NEEDS_CONTEXT` (write the prose)**
1. Insert a prose paragraph directly under the `## Progression` heading, **above** the first generated bullet.
2. Describe the line's flow: name each predecessor by title-link and say how this document advances on it.
3. Follow the **progression sentence writing rules** and **examples** in [reference.md](reference.md).

**`NEEDS_REVISION` (fix the prose)**
1. Quote the current prose in full.
2. Name the failure reason (missing titles, vague advancement, wrong predecessor, dead-section reference — whichever applies).
3. Provide the revised paragraph.

**Missing/wrong *edges*** — not a prose problem. Fix the graph (Step 9.3); the bullet follows.

`## Abstract` / `## Summary` are never modified. No other section is ever created.

#### AGENTS.md Progression-Narrative Integration (per category touched)

When a document joins or seeds a progression line, the `{category}/AGENTS.md` `## Research Flow Summary` section must reflect it. For each affected category produce:

1. **Existing line** — the exact `### Progression ...` heading the doc joins, plus the bullet to insert, in **chronological order**, matching the existing bullet style:
   `- [paper]/[blog] [Title (YYMMDD)](stem.md) — one-clause description of how it advances the line`
2. **New line** — when 2+ docs form a coherent thread with no existing home (or a single doc anchors a genuinely new axis), the full `### Progression <ID>: <name>` heading + its bullets, placed among sibling lines.
3. **Heading touch-up** (optional) — a 1-clause extension to an existing line's heading when the new entry shifts its arc (e.g. `... → skill internalization`).
4. **Orphan adoption** (optional) — sibling docs already in the category but in no line that the new/extended line naturally absorbs.

Links are **bare same-dir paths** (`stem.md`) because AGENTS.md sits in the category dir; cross-category references use `../{category}/stem.md`.

### Step 7: Output Report

**1) Progression Line Map**

```
## Progression Line Map

| ID | Type | Progression Line | Doc Count | Documents (chronological) | Benchmarks |
|----|------|------------------|-----------|---------------------------|------------|
| NL-1 | Paper | Accuracy pipeline evolution | 3 | 250830 -> 251221 -> 260125 | Spider, BIRD |
| CE-1 | Blog | RAG -> Filesystem -> Hybrid | 2 | 251121 -> 260113 | - |
| X-1 | Cross | Paper technique -> Blog deployment | 2 | 250830(paper) -> 251001(blog) | - |
```

**2) Per-Document Judgment Results**

One table — the check is type-independent now; keep `type` as a column instead of splitting the table.

```
## Judgment Results

| # | Category | Type | File | Line | Progression | Prose | Edges |
|---|----------|------|------|------|-------------|-------|-------|
| 1 | nl2sql | paper | 250830_SQL_of_Thought... | NL-1 | FIRST_IN_LINE | — | 4 |
| 2 | nl2sql | paper | 251221_MATS... | NL-1 | NEEDS_CONTEXT | write | 2 (+1 to add) |
| 3 | agent_engineering | blog | 260113_Did_Filesystem... | CE-1 | NEEDS_REVISION | fix | 5 |
```

Cross-type (if applicable):
```
## Cross-type Judgment Results

| # | Paper | Blog | Relationship | Status |
|---|-------|------|--------------|--------|
| 1 | 250830_SQL_of_Thought... | 251001_Snowflake_Agentic... | Technique -> Production | NEEDS_LINK |
```

**3) Edits to Apply** (only for documents needing enhancement — this is the plan Step 9 executes)

Documents: new / revised `## Progression` prose paragraph
Graph: `related[]` edges to materialize (with kind + note) — the bullets they render into
AGENTS.md: per-category `## Research Flow Summary` bullet insertions / new `### Progression` lines / heading touch-ups
Foreign AGENTS.md: cross-category member bullets from Step 10, listed separately with the target line named — plus the candidates judged
*adjacency*, each with its one-line reason, so the verdict survives into the next pass

### Step 8: Summary Statistics

```
## Statistics

- Total documents: N (papers N / blogs N)
- In progression lines: N (across N lines)
- Standalone (STANDALONE): N
- Prose to write (NEEDS_CONTEXT): N
- Prose to fix (NEEDS_REVISION): N
- Already good (OK + FIRST_IN_LINE): N
- Edges materialized: N (prose→graph N / link-prediction N)
- Docs with a variant or duplicate Progression heading: N
- Dead-section references fixed: N

### Cross-type
- Cross-type connections: N
- Connection enhancement needed: N
```

### Step 9: Apply the Changes

Apply every edit from Step 7's "Edits to Apply" plan directly. This runs without confirmation (Step 10 follows it) — do **not** wait for confirmation; the Step 7 report is the audit record. Skip this step only if the invocation explicitly requested review-only ("report only").

**Application rules:**

1. **Read before edit.** Read each target file (or the exact region) before editing, and use exact-match insertions so nothing else shifts.
2. **Document-body edits — the `## Progression` prose only:**
   - *NEEDS_CONTEXT*: insert the paragraph under the `## Progression` heading, above the first bullet.
   - *NEEDS_REVISION*: replace only that paragraph.
   - *Variant/duplicate heading*: fold the second description into the one `## Progression` and delete the stray heading.
   - **Never touch `## Abstract` / `## Summary`. Never hand-edit a generated bullet. Never create another section. Never re-run `build_progression.py`** (rule 2 at the top — it deletes hand prose).
3. **Graph twin (`related[]`) — for every lineage link inserted or linkified:** materialize the matching catalog edge so prose and graph stay in sync, and so the bullet renders.
   - Command: `python3 docs/research/scripts/build_catalog.py relate <a_id> <b_id> --kind <kind> --note "<short reason>"` (bidirectional + idempotent; it rescores inbound on save).
   - **The `--note` is reader-facing** — it is what renders after the em dash in the bullet. Write the relation ("MAC-SQL splits DIN-SQL's 4 modules into 3 agents"), not how the edge was found. **Never write tool provenance into a note** (`prose-link materialized`, `progression_drift`, `common-neighbour`, `linkified`, `backfill`): 6,339 such notes (372k char, 25% of all notes) were stripped from the body in the refactor because they are a tool's log to itself, not information for a reader. The renderer suppresses the known phrases, but a new one leaks straight into 4,005 readers' path.
   - **kind by date order:** the newer doc is the older one's `successor` (inverse `predecessor` is auto-applied); same date → `peer`; use `rival_camp` / `disambiguation` / `see_also` when the relation is contrast or sibling-adjacency rather than lineage.
   - Do **not** create graph edges for siblings you declined to linkify.
   - After a batch, confirm `prose_not_graph` did not grow: `python3 docs/research/scripts/progression_drift.py`.
4. **AGENTS.md progression narrative — the *home* category:** edit `{category}/AGENTS.md` `## Research Flow Summary` per the integration plan — add the bullet to the matching `### Progression` line in chronological order (existing-line) or insert the full new `### Progression` heading + bullets (new-line). Match the existing bullet style; use **bare same-dir links** (`stem.md`), or `../{category}/stem.md` for cross-category references.
5. **Verify after applying:**
   - Confirm every inserted markdown link resolves to an existing file (relative to the editing file's directory).
   - Confirm each touched document still has exactly one `## Progression` and no section outside `Abstract`/`Summary` + `Progression`.
   - Run `python3 docs/research/scripts/build_catalog.py check` and confirm it passes (catches dangling `related[]` ids from any mistyped `relate`, plus AGENTS.md drift).
6. **Close with an applied-changes summary** — write it after Step 10, so foreign-category bullets are in it: list the files edited, the `related[]` edges
   materialized, the cross-category members added (and the candidates judged adjacency, with the one-line reason), and the verification result (links OK / `check` OK).

### Step 10: Close the Cross-Category Membership Gap

**Why this is a step and not a footnote.** Step 9.3 and Step 9.4 record the *same* lineage judgment with different reach. `relate` is bidirectional and category-blind — an edge from an `nl2sql` doc to an `ontology` doc lands in both catalog records. Step 9.4 writes **one** file, `{category}/AGENTS.md`. So every pass leaves the graph saying "this doc belongs to that line" while the file holding that line's member list has never been told. Step 4's blog criteria push the same way: "within 3 months **in the same category**" makes cross-category membership something a human notices, not something the rules find.

That asymmetry is measured, not hypothetical *(2026-09-01: 638 foreign-line candidates, 209 with agreeing neighbours, 161 docs in no AGENTS.md line at all. A hand-judged `nl2sql` sample ran ~50% genuine, and the newest cohort was the **worst** — 33% vs 21% a year earlier, while home-line omission in that same cohort was 0%.)* This is now the **largest** open axis in the skill, because the refactor closed the prose↔graph one.

This step runs **after** Step 9 because it reads the edges Step 9.3 just wrote.

1. **Surface the candidates** — for the pass's scope:
   ```bash
   python3 docs/research/scripts/progression_drift.py --check-membership --category {category}
   ```
   Ranked by **neighbour agreement**: `ON(blog)-7 (5/6)` means 5 of the 6 lineage edges into that category land in one line. `[orphan]` rows are a *different* defect — the doc is in no line at all, including its own; fix that in Step 9.4 and re-run, because a foreign line cannot be judged for a doc that has no home.

2. **Read the foreign line before judging.** Open the `### Progression` heading and its members in `{foreign}/AGENTS.md`. This is the expensive half and it cannot be skipped: the question is not "are these docs related" — the graph already said yes — but **"does this doc give that line something its members do not already hold."** Without reading the line you cannot answer it, and the failure mode is adding a bullet that restates a position the line already has.

3. **Judge each candidate, and expect to reject about half.** Two outcomes, both legitimate:
   - **member** — it advances that line's specific argument, or occupies a position the line *names but has no member for*. (A real instance: ON(blog)-7's 260506 bullet enumerated "neither hand-authoring nor transporting someone else's layer but evidence synthesis" — the middle option had no owner, and a doc in `nl2sql` was it.)
   - **adjacency** — the edge is real but the line already holds that position through another member, or the doc's delta belongs to a different line. Leave it alone. **Do not add a bullet to make the queue shrink**; a same-vendor sibling or a shared term is not a contribution.

4. **Apply, in the foreign file, in that line's own order.** Use the cross-category member form — `[Title (YYMMDD, {home}/)](../{home}/{stem}.md)`. Insert by whatever the line is ordered on: most are chronological, but some are ordered by **role** (`MT(paper)-CodeGenProp` runs static-stability → dynamic → objective → pre-filter → stratification → metric-validity), so read before inserting. Close the bullet by naming the home category and why the doc lives there, so the split is legible from both sides.

5. **Wire the line headers both ways.** When a line in one category now carries members from another, say so in **both** headers — the sibling line's name and what separates them. Without this, the two lines describe the same material with neither aware of the other *(`X-CE` / `X-MEM` / `X-VLA` are named cross-category and are declared in exactly one file, unmentioned in the other)*.

6. **Do not add graph edges here.** The edges already exist — they are what surfaced the candidate. This step writes AGENTS.md bullets only. Re-run the command from (1) to confirm the accepted rows cleared.

⚠️ **The detector has no dismissal state.** Candidates judged *adjacency* resurface on every run. Record the verdict and its reason in the Step 9.6 summary so the next pass does not re-litigate them from scratch.

## Ending — a branch and a PR

Every change to `main` goes through a PR. Run on its own, this skill takes its branch before the first write and ends
in one PR, whose URL goes in the answer:

```bash
python3 docs/research/scripts/research_pr.py start research-progression       # research/research-progression-<YYMMDD>, or the branch of the open research-progression PR
python3 docs/research/scripts/research_pr.py open research-progression --title "docs(research): research-progression <YYMMDD>" --body-file <summary.md>
```

Called from daily-news Step 7, it writes on that run's branch and opens nothing of its own. Nothing in this skill pushes
`main`.
