---
name: research-curate
description: "Classifies the difficulty of research-corpus papers and blogs (docs/research/), evaluates fitness, and proposes curation. Use when: research curate, curate papers, corpus quality check, research collection cleanup"
---
# Curator

> **Paths.** The research corpus is `docs/research/`. A path below that does not start with `docs/` or `.claude/`
> is relative to it (`catalog.json` is `docs/research/catalog.json`), and a file command such as `mv` or `rm` runs
> there. The scripts run from the repository root (`python3 docs/research/scripts/…`) and take the same unit-relative paths.

Classifies papers and blog posts into 4 difficulty levels and evaluates fitness against selection criteria, identifying removal/reclassification candidates.

**Core principle: No automatic modifications. Output a report only; the user decides and applies changes.**

**⭐ STAR is the top verdict tier and this skill cannot assign it** — see [star](../research-star/SKILL.md) for the full contract. What curate must honour:
- **Never output STAR as a verdict** and never recommend promotion to it (the CLI rejects `--verdict STAR`).
- For an entry already at STAR, run the full 3-axis evaluation as normal — the CLI writes your verdict to `curate_verdict` and leaves the tier intact, so re-curation cannot move a star in either direction.
- Report it as `⭐ STAR · curate:X`, **never** as a removal or relocation action. A low `curate_verdict` under a STAR is the intended state, not a defect to fix.

This file is the **canonical source** for difficulty levels and classification rules, and it drives the workflow. **The verdict-determining rules — the 3 axes, the Flywheel-Relevance gate, the Pre-filter ceilings and the Assessment Matrix — live in [rubric.md](rubric.md)**, because `scripts/daily_check.sh` must apply exactly the same rules and splices that file into its nightly prompt verbatim. [reference.md](reference.md) is supplementary — it holds classification signal expansions, calibration examples, and known edge cases. [output-format.md](output-format.md) holds the report templates.

## Type Distinction

Papers and blogs are distinguished by the `type` field in `catalog.json`.

| Type | Evaluation Axes (Theme Fit shared) | Difficulty Perspective |
|------|-------------------------------------|----------------------|
| Paper | Theme Fit + **Research Rigor** + Novelty | Research perspective (L1 Foundation ~ L4 Frontier) |
| Blog | Theme Fit + **Eng. Depth** + Novelty | Practitioner perspective (L1 Foundational ~ L4 Research) |

## Workflow

### Step 1: Determine Scope

Select a mode based on user input.

| Input | Mode | Scope |
|-------|------|-------|
| Category name (e.g., `nl2sql`, `ontology`, `agent_engineering`) | Category mode | Entire category |
| Filename or title | Single mode | 1 paper/post |
| None or `all` | Full mode | All categories |

### Step 2: Load Data

1. Check category scope and boundaries in [RESEARCH_THEMES.md](../../../docs/research/RESEARCH_THEMES.md) (the single source for placement), and the inclusion/exclusion criteria in [shared-reference.md](../../../docs/research/shared-reference.md)
2. Run `python3 docs/research/scripts/build_catalog.py list --category {category} [--no-tier3]` to obtain the item list (skip items that already have Tier 3 data unless re-evaluation is requested; omit `--no-tier3` for re-evaluation)
3. *(Removed 2026-09-01 — a backlog sweep over a per-document product-relevance field.)* The field and its CLI flag are both gone, so the backlog it surfaced is not a real state. QUVI relevance is still judged — as the **Flywheel-Relevance gate in Step 5**, written to catalog Tier 3, never to a document section.
4. If borderline cases come up, consult [reference.md](reference.md) for classification signal expansions and calibration examples

### Step 3: Analyze Items

Extract different structural signals depending on `Type`.

**What there is to read (changed 2026-09-01).** A document holds exactly two things — `## Abstract` (paper) or `## Summary` (blog), and `## Progression` ([docs/research/AGENTS.md](../../../docs/research/AGENTS.md) `### Document Shape`). The seven descriptive sections these signal tables used to be read off (`Methodology`, `Key Results`, `Differentiation from Prior Work`, `Limitations`, `Architecture / Approach`, `Key Insights`, `Overview`) were deleted from all 4,005 documents and **must not be re-created**. So the reading order is now:

1. the document's `## Abstract` / `## Summary` and `## Progression`,
2. catalog fields (`keywords`, `subjects`, `topics`, `related[]`, existing Tier 3),
3. the `[original]` link in the header, when a signal genuinely cannot be settled from 1–2 — the original is where methodology and result detail live, and fetching it is cheaper than the archive re-hosting it.

Never demand a signal the two sections cannot carry, and never write what you fetched from the original back into the document.

**Paper signals:**

| Signal | Where to read it | What to Check |
|--------|--------------|---------------|
| **Methodology Depth** | Abstract; original if unsettled | Named mechanism complexity (pipeline / algorithm / RL training presence) |
| **Experimental Scale** | Abstract; original if unsettled | Number of benchmarks, ablation presence, statistical validation |
| **Novelty Signal** | Progression + catalog `related[]` | How many prior works it positions against, and how sharply (see Progression evidence below) |
| **Research Scope** | Abstract + `subjects`/`keywords` | Scope of contribution, problem definition level |
| **Self-Awareness** | Abstract; original if unsettled | Stated limitations, reproducibility considerations (code/data release) |

**Blog signals:**

| Signal | Where to read it | What to Check |
|--------|--------------|---------------|
| **System detail** | Summary; original if unsettled | Diagrams/code/components named vs. none |
| **Summary character** | Summary | Conceptual narrative vs. technical detail vs. quantitative results; actionable engineering vs. philosophy/marketing |
| **Code/Benchmarks** | Summary; original if unsettled | Code snippets, quantitative metrics, benchmark results present? |
| **Topics keywords** | catalog `topics`/`keywords` | Count, expertise level, mapping to research themes |
| **Position vs. neighbours** | Progression | What it is claimed to add over its `prev`/`rival` entries |

**Progression evidence (shared by papers and blogs — primary evidence for the Novelty judgment):**

curate is part of a pipeline that runs as a single unit: add → curate → research-progression. Novelty is not judged by evaluating a document in isolation; it is judged as a **delta against the collection's progression line**. Before evaluating, identify predecessor documents in the following order:

1. **The document's own `## Progression` section** (for already-registered/written documents): the self-description from the writing stage is primary evidence. If this section describes the document as a "repackaging/simplification/refinement/phenotype of the same thesis" of its predecessors, **start from a Novelty default of N**, and to overturn this you must spell out a claim-level delta
2. The `predecessor`/`peer` edges in **catalog `related[]`** — neighbors on the same progression line
3. The **category `AGENTS.md` progression line** and the known progression lines in `research-progression/reference.md`
4. Already-registered documents from the same speaker/organization (`build_catalog.py search "<speaker/org>"`)
5. **Reading saturation**: run `python3 docs/research/scripts/progression_drift.py --lines --category <cat>` and read the row for the **progression line** the candidate attaches to (identified in Steps 3-4): `state` is the verdict — `DENSE` (n≥11, the 75th percentile of the 361 lines, and still accreting) / `SPARSE` (n<6) / `OPENING` (the line began inside the window) / `CLOSED` — with `n`, `body` (members older than the window) and `+60d` alongside. Record that row verbatim; it feeds Step 5's saturation demotion and the Progression record in the report. ⚠️ **Saturation is a property of the line, not of the category and not of the nearest-neighbour list.** Do not read it off a `search --top 5` result: that returns five rows for a 52-member line and a 6-member one alike, so density is invisible to it. This is not hypothetical — while the prompt asked for density that way, the four most saturated lines in the corpus (`AA-Eval-Methodology` n=52, `AA-MA-Coordination` n=38, `CE-4` n=39, `AA-CodeBench-ConstructValidity` n=30) were never once named in a saturation read across the retained daily reports, while `AA-MA-Advantage` — 15 members, all but five of them arrived inside the window — was named five times. Category averages hide the same thing in the other direction: `methodology` is the least dense category in the archive at 6.1 documents per line, and `ASE-2` inside it carries 16. (The candidate is still a node outside the graph, so the candidate's own centrality cannot be computed

### Step 4: Difficulty Classification

**Paper difficulty (research perspective):**

| Level | Label | Reader Prerequisite | Content Characteristics |
|-------|-------|--------------------|-----------------------|
| L1 | Foundation | ML/NLP basics | Single technique application, limited benchmarks, empirical analysis/observation |
| L2 | Applied | Agent/NL2SQL pipeline understanding | Multi-agent, pipeline design, standard benchmark comparison |
| L3 | Advanced | RL/learning theory, experimental design | RL training, reward design, large-scale ablation, architectural innovation |
| L4 | Frontier | Complete mastery of field's latest trends | New problem definition, paradigm shift, benchmark creation, theoretical contribution |

**Blog difficulty (practitioner perspective):**

| Level | Label | Reader Prerequisite | Content Characteristics |
|-------|-------|--------------------|-----------------------|
| L1 | Foundational | General SW engineer | Analogy/narrative-driven, no code, conceptual framework, organizational/cultural theory |
| L2 | Practitioner | LLM API, prompt engineering basics | Practical guides, configuration examples, workflows, tool comparisons |
| L3 | Advanced | Deep understanding of agent architecture, evaluation systems | System design, middleware stacks, quantitative benchmark results |
| L4 | Research | Familiar with ML research conventions (ablation, baseline) | Paper-level analysis, RL training curves, experimental design, new framework proposals |

**foundations difficulty (conceptual perspective):**

| Level | Label | Reader Prerequisite | Content Characteristics |
|-------|-------|--------------------|-----------------------|
| L1 | Accessible | General interest in AI | Single topic, analogy-centric, lacking concrete mechanism explanation |
| L2 | Informed | Basic ML understanding | Points out concrete limitations, proposes alternative directions, includes technical context |
| L3 | Expert | Understanding of diverse AI paradigms | Multi-paradigm comparison, connecting insights from other fields, structured argumentation |
| L4 | Visionary | Complete mastery of the field | Defines new problems, proposes paradigm shifts, resets research direction |

**Classification rule**: If a majority of signals (3 or more out of 5) map to a given level, assign that level. In borderline cases, choose the lower level over the higher one (conservative classification). Full 5×4 signal matrices and calibration examples per type are in [reference.md](reference.md) Section 1-3.

### Step 5: Fitness Evaluation

The three research-merit axes are **Theme Fit + Rigor/Depth + Novelty** (Theme Fit and Novelty shared across both types; the middle axis differs), **plus a 4th gate — Flywheel-Relevance** (in a separate subsection below) — that caps flywheel-inert material, demoting it regardless of research merit.

**The rules themselves live in [rubric.md](rubric.md)** — Theme Fit, Research Rigor, Eng. Depth, Novelty (with saturation demotion), the Flywheel-Relevance gate, the Pre-filter content-type ceilings, the Assessment Matrix, and the foundations Conceptual Impact axis. Read it now and apply it; it is the single source, shared verbatim with the nightly pre-registration pass in `scripts/daily_check.sh`. Do not restate its rules here — a transcribed rule drifts (see rubric.md's header for the drift this file caused).

What stays below is the commentary and the one post-processing step that only applies to **already-registered** documents.

**Why two steps and not one (changed 2026-08-27).** The second step is the whole point: PERIPHERAL sits **below KEEP**, and a verdict below KEEP is what marks a document as a prune candidate. KEEP, by contrast, is a preservation verdict no later pass revisits. ⚠️ The demotion **records the judgment**; it does not delete anything. Deleting is a separate deliberate act — the `research-rm` skill, run by a person, who writes the reason into the `removed.json` tombstone. One step made the 9th incremental document on a dense line indistinguishable from a genuinely useful non-novel document (the `Y·Y·N` cell), and preserved it unconditionally on the same evidence that was supposed to count *against* it. Two steps says the collection keeps a saturated document only if someone argues for it in writing. ⚠️ Entries already carrying "KEEP by saturation demotion" in their prose were graded under the one-step rule and are **not** retro-corrected — re-judge one only when it comes back through re-curation or displacement re-judgment.

**Displacement re-judgment — write-back post-processing (shared by papers and blogs)**: saturation demotion grades the *incoming* document; this grades the ones it lands on top of. When a document is admitted with **neighbor saturation = dense**, the 1-3 nearest prior works its `PROGRESSION` line already names are re-judged, and **each one gets an explicit verdict**:

| Relation of the new document to that prior work | Verdict on the prior work |
|---|---|
| **Extends** it (builds on top, the prior work is now load-bearing) | `VALIDATED` — never degrade. A predecessor that got built on is worth *more*, not less |
| **Supersedes** it (does the same job with stronger evidence, or takes over the node it held) | `DEGRADE` one step down `VERDICT_ORDER` |
| **Rival camp** / different axis | `HOLD` — both stand |

Two guards, and they are what keep this from becoming a shredder:

- **Never degrade a line opener or a generative hub.** An origin is named as prior work by *everything* downstream of it, so a naive rule grinds it down daily — `Building Effective Agents` carries 53 inbound while only 2% of those links point *to* it as a successor. The signal is **generativity**: how many documents declare it their `predecessor`. High generativity ⇒ exempt.
- **The verdict is mandatory, the degradation is not.** Emitting `VALIDATED`/`HOLD` for all three is a legitimate outcome, but it must be *stated with a one-line reason*, never left silent. This is the same codification obligation that keeps the Flywheel-Relevance gate from collapsing (condition 4 below): the requirement to write the line is what forces the judgment to actually happen.

Record every move with `build_catalog.py curate <prior_id> ... --verdict <lower> --reason "<why>" --triggered-by <new_doc_id>`. The CLI **refuses a downgrade without `--reason`**, and appends to `verdict_history`. That trail is not decoration — before it existed, a re-curation overwrote `verdict` in place and left nothing behind, so on 2026-08-27 nobody could establish whether re-curation had ever run on a non-STAR entry (`curate_verdict` turned out to be populated on the 36 STARs and nothing else).

*Why this rule exists*: grades were assigned at intake against the corpus of that day and never moved again, while the corpus grew ~499 documents/month (77% of the archive arrived in the 6 months to 2026-08). `Context Is the New Code (260503)` sat at CORE until it was removed by hand — not because it got worse, but because `Agentic Context Management (260723)` took the lifecycle node it held and `Two Surfaces of Ambiguity (260831)` did its one flywheel-relevant idea with measurements. **The arrival of the successor is the only moment at which that displacement is visible**; miss it and the judgment has to be reconstructed later from a graph that does not record it (three separate structural metrics were tried on 260503 and all three failed — the citation graph records what is *linked*, never what is *superseded*).

### Step 5.5: MISPLACED Auto-Relocation

**Principle**: the discovery stage works by per-category keyword fan-out, so a single item can match keywords of multiple categories. Hence the judgment *"keywords match but it differs from that category's perspective"* (= MISPLACED) arises normally. Step 5.5 makes one attempt to move such an item to the correct category without human intervention.

**Applies to**: all items judged verdict = MISPLACED in Step 5 (both papers and blogs).

**Procedure** (for each MISPLACED item):

1. **Extract target category**: identify a single target category from the item's rationale.
   - Pattern examples: "fits {category}", "better fits {category}", "belongs in {category}", "better fits the {category} category"
   - Proceed only when a single category is clearly named — if "X or Y", "X / Y", an ambiguous expression, or no category, then **skip** (keep MISPLACED as is)

2. **Re-evaluate target perspective**: load the target category's keywords·perspective·collection filter from [RESEARCH_THEMES.md](../../../docs/research/RESEARCH_THEMES.md) and re-evaluate Theme Fit only, once.
   - Do not re-evaluate Rigor / Eng. Depth / Novelty (inherit the origin evaluation as-is — intrinsic properties independent of category)
   - If the target category has a perspective filter, it must pass for Y

3. **Relocation judgment**:
   - **Theme = Y in target**: replace the item's category with the target and recompute the verdict per the Assessment Matrix (Theme=Y + existing middle axis + existing Novelty), taking the variants row for the item's *target* category
     - e.g., Theme=Y, Rigor=Y, Novel=Y → **CORE** under target category
     - Attach a `RELOCATED: {origin} → {target}` marker to the item (audit trail)
   - **Theme = N in target**: relocation fails — keep MISPLACED as is and send to user review

4. **Retry limit**: auto-relocate is attempted **only once** per item (no further ping-pong even if it is judged MISPLACED again at the target).

**Daily check integration**: once a MISPLACED candidate arising in the discovery stage passes through this stage, it appears under the target category's name in the daily report's "Register immediately (CORE/KEEP)" section, and the origin is recorded in a separate "Relocation (RELOCATED)" column or metadata. Only relocation-failed items remain in the "Needs review (MISPLACED)" section.

**Example** (4 items handled today):

| Item | Origin | Rationale's target | Re-evaluation | Result |
|------|--------|------------------|--------|------|
| Exploration Hacking | model_training | foundations (alignment·interpretability stated) | foundations Theme=Y | RELOCATED → foundations, CORE |
| Grand Software Supply Chain | coding_agent | agent_architecture (productionization/security stated) | agent_architecture Theme=Y | RELOCATED → agent_architecture, CORE |

If no target is stated in the rationale, do not auto-relocate and leave it MISPLACED as is.

### Step 6: Report Output

Output the report in the four sections defined in [output-format.md](output-format.md) —
Category Summary, Per-Item Evaluation, Relocation Audit, Statistics. Include the `Type` column
so papers and blogs appear in a single table.

### Step 7: Save Tier 3 to Catalog

After generating the report, persist evaluation results via the CLI:

For each evaluated item, run:
```bash
python3 docs/research/scripts/build_catalog.py curate {id} --difficulty L3 --theme-fit Y --rigor Y --novelty Y --verdict CORE
```

- `{id}`: `{category}/{filename_without_extension}`
- `--difficulty`: L1 / L2 / L3 / L4
- `--theme-fit`: Y / N
- `--rigor`: Y / N (Research Rigor for papers, Eng. Depth for blogs, Conceptual Impact for foundations)
- `--novelty`: Y / N
- `--verdict`: CORE / KEEP / PERIPHERAL / REVIEW / MISPLACED / REMOVE

**Daily check mode (unregistered candidates)**: since the item is not yet in the catalog, skip Step 7 — **deferred, not waived.** The evaluation still has to reach `catalog.json`; it simply cannot until the entry exists. The verdict you write into the report is therefore a *handoff*, and its receiver is [`research-add` Step 7](../research-add/SKILL.md#step-7-update-catalog), which must run `build_catalog.py curate` with this item's five values right after registering it. Write the row so that is mechanical — difficulty, theme_fit, rigor_or_depth, novelty, verdict, all explicit. If the item is never added, nothing is owed; if it is added without that call, the judgment is stranded in the report and the entry reads as uncurated (this is exactly how 17 entries were lost on 2026-08-14). An item RELOCATED in Step 5.5 is shown under the target category's name in the daily report's "Register immediately (CORE/KEEP)" section, and the user later registers it under the target category path in the `research-add` stage.

**Existing collection mode (re-evaluating already-registered items)**: an item RELOCATED in Step 5.5 is handled by the following procedure.
1. `python3 docs/research/scripts/build_catalog.py mv {origin_category}/{filename}.md {target_category}/{filename}.md` — one command: `git mv` the file, re-key the entry (`id`/`file`/`category`), repoint every inbound `related[]` id, and rewrite inbound markdown links, all under the catalog lock
2. Run Step 7's `curate` CLI with the new `{target_id}` to save Tier 3 (verdict based on the target)

**Do not relocate with `rm` + `add`.** `rm` deletes the file and writes a `removed.json` tombstone
that then refuses the re-registration, and even forced through, the round trip discards what the
entry was carrying — its `related[]` edges, keywords and source — leaving the document reconnected
to nothing. A relocation moves an entry; it does not destroy and recreate one.

### Step 8: Summary Commentary

Include the following at the end of the report:
- Overall collection quality assessment (strengths, weaknesses)
- Top 3 items requiring immediate review (most clear-cut REMOVE/REVIEW candidates)
- Items where cross-category reclassification would be meaningful (MISPLACED)

## Ending — a branch and a PR

Every change to `main` goes through a PR. Run on its own, this skill takes its branch before the first write and ends
in one PR, whose URL goes in the answer:

```bash
python3 docs/research/scripts/research_pr.py start research-curate       # research/research-curate-<YYMMDD>, or the branch of the open research-curate PR
python3 docs/research/scripts/research_pr.py open research-curate --title "docs(research): research-curate <YYMMDD>" --body-file <summary.md>
```

Called from another skill's run, such as daily-news, it writes on that run's branch and opens nothing of its own. Nothing in this skill pushes
`main`.
