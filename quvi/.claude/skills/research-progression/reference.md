# Progression Review Reference -- Judgment Rules, Known Progression Lines, Examples

> **Read under the 2026-09-01 document contract.** A document is `## Abstract`(paper) or `## Summary`(blog) plus **one** `## Progression`, and nothing else ([docs/research/AGENTS.md](../../../docs/research/AGENTS.md) "Document Shape"). The `## Progression` section holds hand-written lineage prose first, then the edge list rendered from catalog `related[]`. Rules below that used to write into `Key Results`, a differentiation table or `Related Posts` are **retired, not relocated** — those sections were deleted from all 4,005 documents. The progression-line *tables* in this file (NL-*, AA-*, CE-* …) are unaffected: they describe lineage, which the refactor kept.

## Progression Line Judgment Rules

### Paper Progression Line Judgment

A paper progression line is established when **2 or more of the following 3 criteria** are met:

| # | Criterion | Judgment Method |
|---|-----------|-----------------|
| 1 | **Methodological lineage** | Explicitly improves / extends / replaces a prior paper's technique, or solves the same problem with a different approach |
| 2 | **Shared benchmarks** | Reports results on the same benchmark (Spider, BIRD, SWE-bench, etc.) enabling quantitative comparison |
| 3 | **Topic overlap** | 2+ core keywords in common and same category |

- Criteria 1+2 met: Strongest connection. Improves methodology and validates on the same benchmark
- Criteria 1+3 met: Different benchmarks but clear methodological lineage
- Criteria 2+3 met: Independent methodology but competitive approaches addressing the same problem/benchmark

### Blog Progression Line Judgment

A blog progression line is established when **2 or more of the following 3 criteria** are met:

| # | Criterion | Judgment Method |
|---|-----------|-----------------|
| 1 | **Topic overlap** | 2+ Topics keywords in common between two posts |
| 2 | **Cross-references** | Link each other in `## Progression`, or name the other post in `## Summary` / `## Abstract` |
| 3 | **Temporal continuity** | Published within 3 months in the same category with similar topics |

- Criteria 1+2 met: Recognized as a progression line even with a large time gap
- Criteria 1+3 met: Recognized without explicit references (likely `NEEDS_CONTEXT` in this case)
- Criteria 2+3 met: Recognized even if keywords differ, as long as there is substantive connection

### Cross-type Progression Line Judgment

Progression lines between papers and blogs. If one or more of the following patterns apply, it is classified as a cross-type progression line:

| Pattern | Description | Example |
|---------|-------------|---------|
| **Paper technique -> Blog production deployment** | A technique/framework proposed in a paper is covered as a production application in a blog | Paper's NL2SQL pipeline -> Blog's semantic layer production application |
| **Blog empirical -> Paper validation** | A practical observation from a blog is quantitatively/theoretically validated in a paper | Blog's RAG limitation observation -> Paper's systematic benchmark analysis |
| **Common topic convergence** | A paper and blog in the same category cover both theoretical and practical aspects of the same topic | Paper's agent memory architecture -> Blog's memory system implementation guide |

## Standalone Judgment Rules

A document is classified as `STANDALONE` if any of the following apply:

### Papers
- The only paper in its category, or does not belong to any progression line
- Core keywords do not overlap (2+) with any other paper in the same category
- Uses benchmarks entirely different from all other papers in the collection
- Defines an independent new problem (not comparable with existing papers)

### Blogs
- The first post in its category and does not belong to any progression line
- Topics do not overlap (2+) with any other post in the same category
- A one-off practical case report for a specific product/organization (not part of a series)
- No explicit reference relationship with other posts in the category, and the topic is independent

`STANDALONE` documents are not subject to improvement suggestions.

**Graph view of STANDALONE.** In the citation graph (`related[]`), a true STANDALONE is an *intentionally* isolated node (degree 0 by design). This is distinct from a node that is degree-0 *only because its lineage was never materialized* — the latter is a broken ring, not a standalone. `progression_drift.py --list isolated` surfaces both; the judgment rules above separate them. Do not mark a doc STANDALONE merely because it has no `related[]` edges yet.

## Graph Materialization & Link Prediction (`progression_drift.py`)

The `related[]` field in `catalog.json` is the citation graph that `build_catalog.py` runs inbound-count over. Progression lives in **two representations that must agree**: *prose* lineage (the markdown links in a document's `## Progression` — its hand-written paragraph and the rendered edge list) and the *graph* (`related[]`). Historically only a fraction of prose lineage was mirrored in the graph, so the graph could not be trusted for discovery. The 2026-09-01 refactor closed that gap by rendering every resolvable edge into the body: **99% of docs now agree, 28 prose edges across 22 docs outstanding**. The skill keeps it closed (every prose link gets a graph twin, Step 9 rule 3) and uses the graph to *find* missing links.

The old surfaces named here — Abstract progression sentences, differentiation tables, `Related Posts` — are gone; there is exactly one place a lineage link can live in a document now, and one of the two parts of it (the bullet list) is generated, so **the graph is edited with `relate`, never by typing a bullet**. Nor is the list re-rendered: `scripts/build_progression.py` was the one-shot migration and re-running it deletes the hand prose in ~1,264 docs (it only lifts prose out of a `### Progression` h3, which no longer exists). Edit in place.

### Tool modes

```
python3 docs/research/scripts/progression_drift.py                       # corpus-wide drift summary
python3 docs/research/scripts/progression_drift.py --category nl2sql      # scoped summary
python3 docs/research/scripts/progression_drift.py --list prose-not-graph # docs whose prose links aren't materialized
python3 docs/research/scripts/progression_drift.py --list isolated        # degree-0 docs (broken-ring OR standalone)
python3 docs/research/scripts/progression_drift.py --candidates <id>      # per-doc: materialize lists + link-prediction
python3 docs/research/scripts/progression_drift.py --materialize <id> [--apply]        # batch-materialize one doc's prose edges
python3 docs/research/scripts/progression_drift.py --materialize-starred [--apply]     # same for all ⭐ starred docs
python3 docs/research/scripts/progression_drift.py --check-temporal [--fix-kinds]      # temporal-reversal audit (see below)
python3 docs/research/scripts/progression_drift.py --check-membership [--min-edges N] # line-membership audit (see below)
python3 docs/research/scripts/progression_drift.py --lines [--category <cat>]         # per-line saturation census (curate reads this)
python3 docs/research/scripts/progression_drift.py --write-census                     # render that census to SATURATED_LINES.md
python3 docs/research/scripts/progression_drift.py --census-delta [PATH]              # dense-line movement vs the last rendered census
```

`--write-census` regenerates [SATURATED_LINES.md](../../../docs/research/SATURATED_LINES.md) whole, corpus-wide (it ignores `--category`). That file is **output, not a document** — every number in it is measured off `<category>/AGENTS.md` bullets and `catalog.json` dates, both of which move daily, so it goes stale within days of any hand-written copy. Anything you would want to *add* to it belongs in [TODO.md](../../../docs/research/TODO.md) instead; the next run erases it.

`--census-delta` reads the previously rendered file as its "yesterday" and reports which lines **entered** DENSE, **left** it, or **grew** while dense. This is the one question `--lines` structurally cannot answer — it is a snapshot, so the run in which a line crosses into DENSE (the run after which a natural extension is demoted two steps) is invisible to it. Run the delta **before** `--write-census`, which overwrites its comparison base. The `daily-news` skill runs both in that order at the end of an approval session — not overnight, because the census is measured off `catalog.json` and the `AGENTS.md` bullets, and neither of those changes until a person approves something.

`--materialize` is **dry-run by default**; pass `--apply` to write. It only materializes *existing prose* edges (mechanical, no judgment) with date-derived kind; it does **not** invent link-prediction edges (those need the genuine-vs-sibling judgment below).

### `--candidates` output — three lists

1. **OUTBOUND prose→materialize** — the doc's body links these, but `related[]` doesn't. Mechanical: materialize.
2. **INBOUND prose→materialize** — these docs' bodies link the target, but the edge isn't in the target's `related[]`. Mechanical: materialize. (Foundational anchors are inbound-heavy — e.g. a seminal paper cited by 48 later docs.)
3. **LINK-PREDICTION** — common-neighbor (Adamic-Adar) candidates absent from *both* prose and graph. Since 2026-07-18 the tool **pre-runs the mention check** and splits this into two sub-lists, so you no longer grep every candidate by hand:
   - **[3a] NAMED** — the candidate's body names the anchor in plain text, with the matching `L<n>` evidence line printed. These are the genuine-lineage candidates: verify the evidence, linkify, materialize.
   - **[3b] siblings** — no plain-text mention, shared-hub only. **Do not materialize.** Listed for transparency, not for action.

   Measured on a 40-anchor sample: 453 raw candidates → **5** NAMED, 448 auto-suppressed (98.9% of the manual grep load removed). Two warnings ride along: `date!N` marks an ambiguous YYMMDD shared by N docs, and `⚠TEMPORAL-REVERSAL` marks a candidate *older* than the anchor (it cannot be citing it, so the match is terminology overlap).

   **[3a] is a shortlist, not a verdict.** The tool proves a string appears; only reading proves it is a citation. A shared technique name ("Elastic Expert Parallelism") trips it without any lineage.

### genuine lineage vs. sibling (the link-prediction filter)

Common-neighbor prediction surfaces two very different things:
- **genuine missing lineage** — A actually builds on / extends / benchmarks against B, but neither links the other. Worth adding.
- **sibling** — A and B merely share a common ancestor/hub (both are children of the same foundational paper). Triadic closure surfaces them, but a direct A↔B edge would be **noise** (over-densification). Do **not** add.

**Decision rule:** a link-prediction candidate is genuine lineage **iff the candidate's own body explicitly names the anchor** — as a *plain-text* mention (if it were already a markdown link it would show up as a prose edge, not a prediction). This is an *unlinked text mention*: when found, linkify it in the candidate's prose **and** materialize the graph edge. When the candidate does not name the anchor, it is a sibling — skip.

This is the one part of link-prediction that **can** be checked cheaply (`grep <anchor-YYMMDD> <candidate-file>`), so do it for every list-[3] candidate before materializing. Two traps the grep must survive:
- **Temporal reversal** — a predecessor cannot reference a future doc; if the "mention" sits in the *older* doc, it's a coincidence or a later-added forward note, not lineage in that direction.
- **Date-token collision** — two docs can share a `YYMMDD` prefix; confirm the matched mention resolves to the *anchor*, not a same-date sibling.

Pure semantic lineage-vs-sibling judgment (when no explicit mention exists either way) is **not** automatable — that is why this skill keeps a human/agent in the loop rather than auto-applying list [3].

### line membership — `--check-membership`

The **third drift axis**, and the only one that is not about a single document's own record. `prose_not_graph` and `graph_not_prose` compare a doc's body against its `related[]`; both live inside the doc. `### Progression` **membership** does not — it is a bullet inside exactly one `{category}/AGENTS.md`.

That placement is what creates the blind spot this detector covers. **`research-add` never touches AGENTS.md at all**, and this skill is scoped by category: Step 1's Category mode reads `{category}/AGENTS.md` and Step 9.4 writes back to the same file. So when a document's line lives in a *foreign* category, **no routine pass can reach the file that would list it** — it happens by hand or not at all. *(2026-08-26 baseline: only 54 of 3,893 docs were listed as a member in more than one category, while lines whose very prefix means cross-category — `X-CE`, `X-MEM`, `X-VLA` — were declared in one AGENTS.md and not mentioned in the other at all.)*

Counts for this axis also print at the bottom of the **bare `progression_drift.py` summary**, deliberately: nothing else in that summary can hint at this drift (membership lives in a category's AGENTS.md, not in the doc's own record), and a backlog visible only behind a flag you have to know to type is a backlog nobody sees. The summary gives counts; `--check-membership` gives the ranked worklist.

The `related[]` graph already crosses categories freely, so it is the sensor: when a doc's **lineage** edges cluster into one foreign category's progression line, that line is probably missing a cross-category member bullet (`../{category}/stem.md`).

Two kind classes, counted separately, and only the first ranks:
- **lineage** (`successor` · `predecessor` · `peer` · `progression` · `rival_camp` · `empirical_backup` · `synthesis`) — the relation a line is *made of*. `rival_camp` counts: this corpus uses it for the two poles of one dispute (NL-AutoContext is literally described as "a dialectic, not a monotone climb"), which is membership.
- **adjacency** (`see_also` · `disambiguation` · `terminology_collision` · `tool_implementation`) — real, but not evidence that A belongs to B's line.

Output splits two defects that need different actions:
- **`[orphan]`** — the doc is in **no** AGENTS.md line at all. A home-category omission; fix it there first, and only then ask about the foreign line. *(2026-08-26: 166 docs.)*
- **`[cross]`** — listed at home, missing abroad. This axis's actual target. Ranked by **neighbour agreement**: `AA-MA-CostRouting (7/7)` means all 7 lineage edges into that category land in one line, which is a far stronger candidate than 7 edges scattered across it. *(2026-08-26: 635 rows, 216 with ≥2 agreeing.)*

⚠️ **A candidate is not a verdict.** Whether an edge means line membership or mere adjacency is the same genuine-vs-sibling judgment `--candidates` needs, and it is not automatable — the detector only guarantees that a human never has to *find* these by hand. Before adding a bullet, confirm the doc contributes something that line lacks; if it does not, the edge was adjacency and the correct action is to leave it alone.

### temporal reversal — `--check-temporal`

A document citing its own **future** as prior work. Two separable defects:

- **[A] inverted `related[]` kind** — `successor` pointing to an older doc, or `predecessor` to a newer one. Mechanical; `--fix-kinds` rewrites them under the catalog lock. *(2026-07-18: 589 refs across 295 edges corrected; 294 were flipped consistently on both sides, so only the labels were wrong, not the relationship. Now 0.)*
- **[B] prose frames a future doc as an antecedent** — "Building on [X]" where X is published later. **No graph check can see this**: the edge is real, only the *direction of the claim* is wrong. Needs a human/agent rewrite. *(2026-07-18: 2 found and fixed — `251121_memory_isnt_one_thing` building on Evo-Memory 4 days its junior, and a 2023-01 post building on a 2025-07 GPU explainer.)*

Detector shape, so you can trust its silence: it fires only when an **unambiguously backward** cue ("building on", "based on", "following", "where X established", "prior work") sits **before** the link **within the same sentence**. Deliberately excluded as direction-ambiguous — the citing doc is just as often the subject:
`extends` ("[future doc] extends this") · `predecessor` ("this is the direct predecessor of [future doc]") · `origin` ("this is the origin of [future doc]"). Including them yielded ~80% false positives. Forward/lateral markers in the same span ("later", "concurrently", "alongside") exonerate.

⚠️ **Two blind spots it cannot cover** — do not read a clean [B] as "no reversals exist":
1. **Unlinked references.** The 2504 pass found `250423_trends_ai_supercomputers` treating a 2026-03 post as prior work via the plain text "Dylan Patel" — no markdown link, so nothing for a link-based detector to flag. Author-name substitution (a 5-B failure in its own right) hides reversals from tooling.
2. **Recall traded for precision.** The tightened cue list drops real reversals phrased with `extends`. [B] is a high-precision queue, not an exhaustive audit.

### ⚠️ `peer` across different dates is NOT a defect

`--check-temporal` reports these under **[A2] advisory** and **never** auto-fixes them. reference.md defines `peer` as the same-date kind, but **3,764 of the corpus's 4,184 `peer` edges (90%) span dates** — curators use `peer` for *sibling / same-conversation*, and the vocabulary offers no better kind. Rewriting them to `successor` would **fabricate lineage nobody asserted**. Treat as a vocabulary gap. If it ever gets closed, the fix is a new symmetric `sibling` kind plus a deliberate migration — not a date-order sweep.

### `relate` and the `kind` vocabulary

Materialize with `python3 docs/research/scripts/build_catalog.py relate <a_id> <b_id> --kind <kind> --note "<reason>"` (bidirectional + idempotent; rescores graph on save). `kind` by date order: newer doc is the older one's `successor` (inverse `predecessor` auto-applied); same date → `peer`. For non-lineage relations use the symmetric kinds `rival_camp` (opposing remedies to the same problem), `disambiguation`, `see_also`, `terminology_collision`, or the asymmetric `synthesis`↔`synthesis_source`, `empirical_backup`↔`theoretical_motivation`, `tool_implementation`↔`tool_motivation`. After a batch, `build_catalog.py check` catches any dangling id from a mistyped relate.

## AGENTS.md Research Flow Summary Unified Format

The progression at the bottom of AGENTS.md unifies papers and blogs into a single `## Research Flow Summary` section.

### Format

```
## Research Flow Summary

### Progression {ID}: {Theme Name}
- [{type}] {Short Title} ({YYMMDD}) — {1-line role}
- [{type}] {Short Title} ({YYMMDD}) — {1-line role}

### Standalone items
- [{type}] {Short Title} ({YYMMDD}) — {description}
```

- `{type}`: `paper` or `blog`
- Items are sorted by date
- In cross-type progression lines, papers and blogs naturally interleave
- Documents not belonging to any progression line are listed by date under `### Standalone items`

## Known Progression Lines

> **Canonical source note.** The per-category `<category>/AGENTS.md` files (their `## Research Flow Summary` section) are the **canonical, current** record of progression lines. This `## Known Progression Lines` section is a *curated cross-category index* — convenient for spotting lineages that span categories, but it **may lag** the AGENTS.md files. When the two disagree, trust `<category>/AGENTS.md`. (Last refreshed: 2026-06.)

> ⚠️ **Benchmark figures in this file are NOT a citable source — re-read the paper.** The `Key Benchmarks` column and the worked examples below are convenience labels, and they have carried fabricated numbers: a 2026-07-18 audit found MATS credited with "BIRD 66.6%" (its real BIRD dev EX is 64.73%), SQL-Trail with "BIRD 72.1%" (real: 63.6/66.7% dev, greedy/maj@8), and SQL-of-Thought with "Spider 86.2%, BIRD 69.0%" (real Spider 91.59%; it reports **no** BIRD figure at all). Those were corrected, but the lesson stands: a reviewer that copies a figure from this table into a document body launders an unsourced number into the corpus. **Before writing any benchmark figure into a document, grep the cited paper's own file for it.** If the paper does not report the metric, say so and leave the chain leg out — an incomplete chain is correct, a completed one is fabrication. Also check the split (BIRD *dev* vs *test*, greedy vs majority@k) before chaining figures, since mixing them silently invents a trend.

### Paper Progression Lines

#### NL2SQL (Papers)

**NL-1: multi-agent pipeline: 3-agent → 4-agent → industrial KB → 6-agent → multi-expert → planning → SLM RLEF → multi-turn RL → ReCAPAgent → Table QA** (10 documents)

Lineage from multi-agent paradigm origin through pipeline scaling, lifelong KB, multi-expert routing, planning-centric, SLM+RL, multi-turn RL, and cross-domain Table QA.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2023-12-18 | `231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md` | Origin: 3-agent collaborative paradigm (Selector+Decomposer+Refiner) | BIRD 59.59% |
| 2 | 2024-05-27 | `240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md` | Extension: 4-agent + LSH entity retrieval + Unit Tester | BIRD 71.10% |
| 3 | 2025-08-25 | `250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md` | Industrial KB: UKF lifelong-learning KB + 3-agent + TTS cascading | RubikBench |
| 4 | 2025-08-30 | `250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md` | Deepening: 6-agent pipeline, error taxonomy | Spider 91.59% (Claude Opus 3); Spider-only — reports no BIRD |
| 5 | 2025-10-12 | `251012_AGENTIQL_Agent_Inspired_Multi_Expert_Framework.md` | Multi-expert: adaptive routing among role-specialized agents | 14B 86.07% EX |
| 6 | 2025-10-27 | `251027_OraPlan_SQL_Planning_Centric_Framework_Complex_Bilingual_NL2SQL.md` | Planning-centric: 2-stage decomposition + feedback-guided meta-prompting | Archer #1 |
| 7 | 2025-12-21 | `251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md` | Shift: SLM 9B matches GPT-4, RLEF | Spider 87.1%, BIRD dev 64.73% |
| 8 | 2026-01-25 | `260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md` | Deepening: multi-turn RL, composite reward | Spider test 86.8/88.5%, BIRD dev 63.6/66.7% (greedy/maj@8, 14B) |
| ~~9~~ | ~~2026-01-25~~ | ~~`260125_LLM_Based_SQL_Generation_Prompting_Self_Refinement.md`~~ | **REMOVED (verified 2026-07-18): this file does not exist in the corpus** — no catalog entry, no file on disk, and the only repo-wide mentions were these two reference.md rows. Treat the NL-1 chain as ending at SQL-Trail (260125) → DataFactory (260310) | — |
| 10 | 2026-03-10 | `260310_DataFactory_Collaborative_Multi_Agent_Table_QA.md` | Cross-domain: multi-agent Table QA with ReAct Data Leader + DB+KG team | TabFact +20.2% |

**NL-2: NL2SQL evaluation: annotation errors → cost metric → formal verification** (3 documents)

Progression line identifying limitations of existing benchmarks and proposing new evaluation dimensions (Big Data scale, cost, formal verification).

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-01-18 | `260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md` | Origin: BIRD 52.8% / Spider 62.8% annotation error rate | Spider, BIRD (meta-analysis) |
| 2 | 2026-02-25 | `260225_Both_Ends_Count_Text_to_Big_SQL.md` | Extension: Big Data scale + cost metrics VES*/VCES | BigSQL (new) |
| 3 | 2026-03-04 | `260304_SpotIt_Plus_Verification_Based_Text_to_SQL_Evaluation.md` | Deepening: SMT-based bounded equivalence verification, 7-11pp additional errors found vs EX-test | Spider, BIRD (formal verification) |

**NL-3: NL2SQL experience reuse: online knowledge accumulation → autonomous evolution → semantic memory → failure knowledge** (4 documents)

Approaches reusing past experience through online domain-knowledge accumulation, agent autonomous evolution, and semantic memory. Extends from success experience to failure experience correction.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2025-11-02 | `251102_ORANGE_Online_Reflection_And_Generation_With_Domain_Knowledge.md` | Origin: online domain-knowledge accumulation, nested CoT + tuple-semantic tracking | BIRD |
| 2 | 2026-01-03 | `260103_RoboPhD_Self_Improving_Text_to_SQL_Through_Autonomous_Agent_Evolution.md` | Extension: ELO-based autonomous evolution | BIRD |
| 3 | 2026-01-22 | `260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md` | Complement: trajectory-based semantic memory | Spider 2.0 Lite SOTA 44.8% |
| 4 | 2026-02-13 | `260213_Arming_Data_Agents_With_Tribal_Knowledge.md` | Shift: extracting misconception-correction knowledge from failures, bolt-on | Spider 2.0 +16.9% |

**NL-4: NL2SQL active exploration: schema hypothesis-verification → dynamic value linking** (2 documents)

Evolution from static schema representation to hypothesis-verification loop-based active exploration and dynamic value linking.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-02-11 | `260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md` | Origin: hypothesis-verification loop, active exploration, Spider 2.0 51.01% | BIRD, Spider 2.0 |
| 2 | 2026-02-12 | `260212_DIVER_Robust_Text_to_SQL_With_Dynamic_Value_Linking.md` | Deepening: dynamic value linking + automatic evidence reasoning (CoTF) | BIRD, Spider-DK |

**NL-5: SQL error handling: taxonomy-based correction → error-token modeling** (2 documents)

Evolution from error taxonomy-based guided correction to explicit error token modeling.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2025-08-30 | `250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md` | Origin: 9cat/31sub error taxonomy + guided correction | Spider only (see note) |
| 2 | 2026-03-04 | `260304_ErrorLLM_Modeling_SQL_Errors_For_Text_to_SQL_Refinement.md` | Deepening: explicit error token modeling, detection-correction separation, BIRD +18.54% | BIRD, Spider |

> **Benchmark correction (verified 2026-07-18).** SQL-of-Thought (250830) was previously listed here and in NL-1 Order 4 with "BIRD 69.0%". **The paper reports no BIRD figures** — its evaluation is confined to Spider, Spider-Realistic, and Spider-SYN, and the Spider-only scope is its own first stated limitation. The figure was unsourced and has been removed from both tables and from `nl2sql/AGENTS.md`. Consequence for benchmark-chain checks: the NL-1 BIRD chain (MAC-SQL 59.59 test → CHESS 71.10 test → MATS 64.73 dev → SQL-Trail 66.7 dev, 14B maj@8) passes *through* this paper without a datum sourced from it — do not treat 250830 as a BIRD comparison point. The MATS/SQL-Trail legs shown here were themselves wrong (66.6 / 72.1) until the 2026-07-18 audit; note also that the chain mixes BIRD test and dev splits, so it is not a single scale.

**NL-6: benchmark evolution: cross-domain → multi-turn → conversational → real-world → enterprise** (5 documents)

Evolution of NL2SQL benchmarks from academic cross-domain to enterprise-scale real-world workflows.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2018-09-24 | `180924_Spider_Large_Scale_Cross_Domain_Text_to_SQL.md` | Origin: cross-domain benchmark, 200 DB, 10K+ questions | Spider |
| 2 | 2019-06-05 | `190605_SParC_Cross_Domain_Semantic_Parsing_in_Context.md` | Extension: multi-turn question sequences | SParC |
| 3 | 2019-09-11 | `190911_CoSQL_Conversational_Text_to_SQL_Challenge.md` | Deepening: dialog acts + clarification + Wizard-of-Oz | CoSQL |
| 4 | 2023-05-04 | `230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md` | Shift: dirty data + external knowledge + large-scale DB | BIRD |
| 5 | 2024-11-12 | `241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md` | Enterprise: cloud DB workflows, agentic tasks | Spider 2.0 |

**NL-7: ICL decomposition/prompting paradigm: decoupling → decomposition → zero-shot → benchmarking → auto-CoT → refinement → example-selection learning** (7 documents)

Evolution of ICL-based decomposition and prompting strategies for text-to-SQL.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2023-02-12 | `230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md` | Origin: schema linking/skeleton parsing decoupling (fine-tuning) | Spider 79.9% |
| 2 | 2023-04-21 | `230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md` | Paradigm shift: ICL 4-module decomposition, GPT-4 | Spider 85.3% |
| 3 | 2023-07-14 | `230714_C3_Zero_Shot_Text_to_SQL_With_ChatGPT.md` | Alternative: zero-shot competitive approach | Spider 82.3% |
| 4 | 2023-08-29 | `230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md` | Synthesis: 3-dimensional prompt design space benchmark | Spider 86.6% |
| 5 | 2023-10-26 | `231026_ACT_SQL_Auto_CoT_Text_to_SQL.md` | Automation: auto-CoT generation | Spider dev SOTA (ICL) |
| 6 | 2024-03-13 | `240313_PET_SQL_Prompt_Enhanced_Two_Round_Refinement_Text_to_SQL.md` | Extension: 2-round refinement + cross-consistency | Spider 87.6% |
| 7 | 2024-10-17 | `241017_MARLO_Metadata_Agnostic_Representations_Text_to_SQL_ICL_Example_Selection.md` | Deepening: contrastive learning for metadata-agnostic example selection | Spider +2.9%p |

**NL-8: candidate selection/consistency: execution consistency → multi-prompt → SLM critique → DPO selection** (5 documents)

Evolution of SQL candidate selection from execution-based consistency to learned preference selection.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2023-05-26 | `230526_SQL_PaLM_Improved_LLM_Adaptation_Text_to_SQL.md` | Origin: execution-based consistency decoding systematized | Spider 78.2% |
| 2 | 2024-05-13 | `240513_MCS_SQL_Multiple_Prompts_Multiple_Choice_Selection.md` | Extension: 5 prompts × 20 responses = 100 candidates, LLM MCS | BIRD 65.5% |
| 3 | 2024-10-16 | `241016_MSc_SQL_Multi_Sample_Critiquing_Small_Language_Models_Text_to_SQL.md` | Shift: SLM + trainable critique model for candidate selection | Spider, BIRD |
| 4 | 2024-10-02 | `241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md` | Deepening: 3 generators + DPO pairwise selection | BIRD 73.0% |
| 5 | 2025-05-13 | `250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md` | RL integration: corrective self-consistency | Spider, BIRD |

**NL-9: schema linking evolution: graph encoding → decoupling → large-scale routing → reverse → elimination → question enrichment → bidirectional → graph navigation → RL → agent exploration** (11 documents)

Evolution of schema linking approaches from PLM-graph hybrids through decoupling, large-DB routing, reverse linking, elimination debate, graph navigation, RL-based, and agent-based exploration.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2023-01-18 | `230107_Graphix_T5_Mixing_Pre_Trained_Transformers_Graph_Aware.md` | Pre-decoupling: T5 + graph-aware layer, PLM↔graph bridge | Spider 77.1% |
| 2 | 2023-02-12 | `230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md` | Origin: schema linking decoupled from SQL generation | Spider 79.9% |
| 3 | 2023-12-06 | `231206_DBCopilot_Scaling_Natural_Language_Querying_Massive_Databases.md` | Scale precursor: seq2seq 2-stage routing across hundreds of DBs | DBCopilot |
| 4 | 2024-05-15 | `240515_SQL_to_Schema_Enhances_Schema_Linking_Text_to_SQL.md` | Alternative: reverse schema linking (SQL→Schema), order inversion | Spider |
| 5 | 2024-08-14 | `240814_Distillery_Death_of_Schema_Linking.md` | Provocation: schema linking unnecessary for modern LLMs | BIRD 71.83% |
| 6 | 2024-09-25 | `240925_E_SQL_Direct_Schema_Linking_Question_Enrichment.md` | Alternative: question enrichment replaces filtering | BIRD (complex) 66.29% |
| 7 | 2024-10-31 | `241031_RSL_SQL_Robust_Schema_Linking_Text_to_SQL.md` | Response: bidirectional schema linking, 94% recall | BIRD 67.2%, Spider 87.9% |
| 8 | 2025-06-13 | `250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md` | RL training: reasoning-based schema linking | BIRD |
| 9 | 2025-09-23 | `250923_SteinerSQL_Graph_Guided_Mathematical_Reasoning.md` | Graph navigation: Steiner Tree-based schema navigation | LogicCat 36.10%, Spider 2.0-Lite 40.04% |
| 10 | 2025-11-21 | `251121_AutoLink_Autonomous_Schema_Exploration_For_Scalable_Schema_Linking.md` | Scale: agent-based iterative exploration, 3000+ columns | BIRD 97.4% recall |
| 11 | 2026-01-19 | `260119_CORE_T_Coherent_Retrieval_Of_Tables.md` | Specialization: coherent table retrieval, F1 +22.7pp | Spider, BIRD |

**NL-10: SLM/open-source fine-tuning: SLM+LLM hybrid → decomposed FT → pre-training → preference learning → validation → hierarchical self-correction → structured distillation** (8 documents)

Evolution of open-source SLM fine-tuning approaches from SLM-LLM hybrids through decomposed training, preference learning, hierarchical self-correction, and structured CoT distillation.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2023-06-15 | `230615_ZeroNL2SQL_Combining_SLMs_And_LLMs_For_Zero_Shot_NL2SQL.md` | Precursor: SLM sketch + LLM completion hybrid, DB-aware serialization | zero-shot +11.4pp |
| 2 | 2024-01-04 | `240104_Blar_SQL_Faster_Stronger_Smaller_NL2SQL.md` | Origin: 2-model decomposition, QLoRA $20 training | Spider, BIRD |
| 3 | 2024-02-02 | `240202_DTS_SQL_Decomposed_Text_to_SQL_With_Small_LLMs.md` | Extension: 7B 2-stage decomposed fine-tuning | Spider 84.4% |
| 4 | 2024-02-26 | `240226_CodeS_Open_Source_Language_Models_Text_to_SQL.md` | Deepening: SQL-specific incremental pre-training 1B-15B | Spider 85.4% |
| 5 | 2024-08-06 | `240806_SENSE_Synthesizing_Text_to_SQL_Data_Weak_Strong_LLMs.md` | Shift: weak+strong LLM preference learning | Spider test 86.6, BIRD test 63.4 (SENSE-13B; Spider Dev-EX 84.1 / BIRD Dev 55.5) |
| 6 | 2024-09-24 | `240924_DataGpt_SQL_7B_Open_Source_Language_Model_Text_to_SQL.md` | Extension: 7B SFT + preference optimization + code validation | Spider 87.2% |
| 7 | 2025-05-31 | `250531_SHARE_SLM_Hierarchical_Action_Correction.md` | Hierarchical: 3-SLM pipeline + reasoning trajectory transformation + hierarchical self-correction | Spider, BIRD |
| 8 | 2025-12-18 | `251218_Struct_SQL_Knowledge_Distillation_Structured_CoT_Text_to_SQL.md` | Distillation: QP-CoT structured distillation GPT-4o→Qwen3-4B, +8.1pp vs. unstructured CoT | Spider, BIRD |

**NL-11: multi-turn/agentic RL: ReEx → Graph-Reward → CSC → verbal RL → TTS scaling → MCTS → multi-turn → 3-agent → trajectory ATR/CSMR** (12 documents)

> **Where NL-11 lives in the canonical file (verified 2026-07-18).** `nl2sql/AGENTS.md` now carries `### Progression NL-11`, but scoped **narrower than this table**: it holds the multi-turn/agentic members proper, because the category file splits the RL surface by *sub-question* — reward *design* → `### RL Reward design`, search *breadth* → `### Exploration and scaling`, candidate *selection* → NL-8 (CSC-SQL's primary home), and Graph-Reward-SQL → NL-SQLStruct. So members 2, 3, 4, 5 and 9 of this table are indexed under those sibling headings, not under NL-11 there. AGENTS.md remains canonical; this table is the cross-cutting view.

Progression line for multi-turn RL applied to NL2SQL — moves from single-turn execution-based reward to multi-turn MDP, eventually POMDP with unknown schema. Companion to NL-1 multi-agent pipeline but on the optimization axis.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2025-05-12 | `250512_ReEx_SQL_Execution_Aware_RL_For_Text_to_SQL.md` | Origin: execution-aware RL | BIRD |
| 2 | 2025-05-12 | `250512_Graph_Reward_SQL_Execution_Free_RL_Via_Graph_Matching.md` | Alternative: SQL-graph (ROT)-based execution-free reward, 47x faster reward | Spider 88.8% |
| 3 | 2025-05-13 | `250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md` | Extension: corrective self-consistency RL | Spider, BIRD |
| 4 | 2025-09-07 | `250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md` | Verbal RL: partial-match reward + verbal RL dual pipeline | Spider 2.0 SOTA 37.0% |
| 5 | 2025-09-29 | `250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md` | TTS scaling: 3-dimensional (internal+sequential+parallel) + tournament selection | BIRD 81.67% #1 |
| 6 | 2025-10-12 | `251012_MTSQL_R1_Multi_Turn_Text_to_SQL_Via_Agentic_Training.md` | Shift: multi-turn MDP formulation | Spider 2.0 |
| 7 | 2025-11-02 | `251102_MARS_SQL_Multi_Agent_RL_Framework.md` | Deepening: 3-agent role-split RL | BIRD, Spider 2.0 |
| 8 | 2025-12-29 | `251229_AGRO_SQL_Agentic_GRPO_With_Data_Synthesis.md` | Extension: agentic RL extension | Spider 2.0 |
| 9 | 2026-02-05 | `260205_IESR_Efficient_MCTS_Based_Modular_Reasoning.md` | MCTS: Alpha-SQL extension, MCTS + majority voting, no fine-tuning required | BIRD |
| 10 | 2026-02-17 | `260217_Beyond_Static_Pipelines_SquRL.md` | Refinement: refined RL recipe | BIRD |
| 11 | 2026-03-17 | `260317_TRUST_SQL_Tool_Integrated_Multi_Turn_RL_Text_to_SQL.md` | POMDP: schema-unknown POMDP, Dual-Track GRPO + ATR/CSMR | BIRD, Spider 2.0 |
| 12 | 2026-03-20 | `260320_ReViSQL_Achieving_Human_Level_Text_to_SQL.md` | Data quality angle: corrects 61.1% of the errors found in BIRD-Train, then RLVR on 2,500 verified samples | 93.2% EX on the verified **test** set (corrections are what happened on BIRD-Train — do not chain the two splits) |

**NL-15: NL2SQL evaluation framework family: NL2SQL360 → NL2SQL-BUGs → SQLHD → SQLStructEval → NL2SQLBench → ROSE → SQLyzr → SPENCE → DAB** (9 documents)

Distinct from NL-2 (which proposes new evaluation *axes*), NL-15 covers benchmark *frameworks* — multi-axis evaluation harnesses, contamination tests, syntax/structural validation systems.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2024-06-03 | `240603_NL2SQL360_Multi_Axis_Evaluation.md` | Origin: multi-axis evaluation framework | Spider, BIRD |
| 2 | 2025-03-15 | `250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md` | Extension: bug taxonomy in NL2SQL outputs | Spider, BIRD |
| 3 | 2025-12-24 | `251224_SQLHD_Hallucination_Detection_Metamorphic_Testing.md` | Specialization: hallucination detection | BIRD |
| 4 | 2026-04-08 | `260408_SQLStructEval_Structural_Evaluation_LLM_Text_to_SQL.md` | Structural: SQL syntax-level structural evaluation | Spider, BIRD |
| 5 | 2026-04-13 | `260413_NL2SQLBench_Modular_Benchmarking_Framework.md` | Standard: multi-axis evaluation standardization | Spider 2.0, BIRD |
| 6 | 2026-04-14 | `260414_ROSE_Intent_Centered_Evaluation_Metric_NL2SQL.md` | Robust: robust evaluation metrics | Spider, BIRD |
| 7 | 2026-04-23 | `260423_SQLyzr_Comprehensive_Benchmark_Evaluation_Platform_Text_to_SQL.md` | Quantitative syntax: SQL syntax-level quantitative analysis | Spider, BIRD |
| 8 | 2026-04-20 | `260420_SPENCE_Syntactic_Probe_Contamination_NL2SQL_Benchmarks.md` | Contamination: train/test contamination measurement | Spider, BIRD |
| 9 | 2026-03-21 | `260321_Data_Agent_Benchmark_DAB.md` | Data agent benchmark: ELT-pipeline-aware evaluation | Spider 2.0, ELT-Bench |

**NL-PreLLM-Table: Pre-LLM Table-Aware Pretraining lineage** (6 documents)

Pre-LLM era (2020–2023) progression where table representation is jointly trained with text encoders for downstream table QA / Text-to-SQL. Closes around 230522 when *LLM in-context table understanding* supersedes domain-specific pretraining.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2020-04-05 | `200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md` | Origin: table-aware BERT with weak supervision (denotation), no SQL execution | WikiSQL, WikiTQ |
| 2 | 2020-05-17 | `200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md` | Extension: jointly encodes text + table content, content snapshot mechanism | Spider, WikiTQ |
| 3 | 2020-12-18 | `201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md` | Generation-augmented: synthetic question-SQL pretraining for table semantic parsing | Spider |
| 4 | 2020-12-23 | `201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md` | DB content anchoring: lexical anchor between question + table cells | Spider, WikiSQL |
| 5 | 2021-07-16 | `210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md` | Neural SQL execution as pretraining signal — synthetic SQL + forced table learning | WikiTQ, SQA |
| 6 | 2023-05-22 | `230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md` | LLM transition: in-context table understanding capability of LLMs, formal probing — implicit end of pretraining era | LLM probing |

**NL-PreLLM-Graph: Pre-LLM Graph/Relational Schema Encoding lineage** (6 documents)

Pre-LLM (2019–2022) progression of graph-based schema linking and structural encoders. Closes when 230107 Graphix-T5 (NL-9 Order 1) bridges to LLM era.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2019-05-20 | `190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md` | Origin: schema linking + intermediate representation (SemQL) for complex SQL | Spider 61.9% |
| 2 | 2020-11-05 | `201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md` | Context-dependent: interaction graph across turns | SParC, CoSQL |
| 3 | 2021-06-02 | `210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md` | Line graph: edge-as-node enhancement for relational encoding | Spider |
| 4 | 2021-11-01 | `211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md` | Dual graph: question graph + schema graph + cross-aggregation | Spider |
| 5 | 2022-05-14 | `220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md` | Integrating relational structure into pretrained seq2seq — tail end of the pre-LLM era | Spider, SParC |
| 6 | 2022-06-28 | `220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md` | Probing: analysis of how PLMs learn schema linking — closing analytical piece | Spider |

**NL-Self-Correction: SQL self-correction paradigm evolution** (5 documents)

Evolution of the *re-examination/correction* stage after SQL generation. Self-Debugging is the origin that introduced the LLM self-reflection pattern, and MAGIC extends it with automatic guideline extraction. ORANGE/Reflective Reasoning/Self-Refinement then diversify the prompting patterns.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2023-04-11 | `230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md` | Origin: paradigm teaching LLMs to debug their own code — rubber duck + execution-based | Spider, WikiTQ |
| 2 | 2024-06-18 | `240618_MAGIC_Generating_Self_Correction_Guideline_For_In_Context_Text_to_SQL.md` | Extension: automatic self-correction guideline generation (injected into ICL) | Spider, BIRD |
| 3 | 2025-11-02 | `251102_ORANGE_Online_Reflection_And_Generation_With_Domain_Knowledge.md` | Online reflection: reflection-generation loop combined with domain knowledge | BIRD, Spider |
| 4 | 2026-01-10 | `260110_Reflective_Reasoning_SQL_Generation.md` | Reflective reasoning: explicit reflection step in the reasoning trace | Spider, BIRD |
| ~~5~~ | ~~2026-01-25~~ | ~~`260125_LLM_Based_SQL_Generation_Prompting_Self_Refinement.md`~~ | **REMOVED (verified 2026-07-18): file does not exist** (see the NL-1 note above). NL-Self-Correction's live tail is Reflective Reasoning (260110); `nl2sql/AGENTS.md` — canonical — never listed this entry | — |

**NL-PreSpider-Seq: Pre-Spider-era sequence-level SQL gen** (5 documents)

Evolution of sequence-to-sequence SQL generation in single-DB settings around the emergence of Spider (2018-09). The single-DB model lineage before cross-domain generalization became the standard.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2018-07-09 | `180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md` | Origin: first attempt to bring execution feedback into decoding | WikiSQL |
| 2 | 2019-02-04 | `190204_SQLOVA_Table_Aware_Word_Contextualization.md` | Table-aware contextualization: column type + value as word context | WikiSQL 90% |
| 3 | 2019-09-02 | `190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md` | Editing paradigm: generating new SQL by editing existing SQL — origin of multi-turn | SParC, CoSQL |
| 4 | 2020-06-01 | `200601_ValueNet_Natural_Language_to_SQL_Database_Information.md` | Using DB values: directly matching cell values to the question — pre-RAG retrieval | Spider |
| 5 | 2021-09-11 | `210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md` | Intermediate representation: training by converting SQL into NL-friendly NatSQL — the last advance of the IRNet/SemQL lineage | Spider |

**NL-EHR: clinical NL2SQL specialization: EHR benchmark → patient cohort → CBR templates → feedback loop** (4 documents)

Clinical/EHR-specialized NL2SQL progression — from the answerability-aware benchmark through patient-similarity cohort reasoning, case-based reasoning for sparse data, and feedback-driven exemplar improvement.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2023-01-16 | `230116_EHRSQL_Practical_Text_to_SQL_Electronic_Health_Records.md` | Origin: EHR-specialized benchmark, answerable+unanswerable, 24,411 pairs | EHRSQL |
| 2 | 2026-01-14 | `260114_CLINSQL_Patient_Similarity_Cohort_Reasoning.md` | Cohort: patient-similarity cohort reasoning | MIMIC-IV |
| 3 | 2026-03-05 | `260305_CBR_to_SQL_Case_Based_Reasoning_Healthcare_Text_to_SQL.md` | Sparse: CBR-based abstract template retrieval + 2-stage entity resolution | MIMICSQL LF SOTA 0.828 |
| 4 | 2026-04-17 | `260417_FD_NL2SQL_Feedback_Driven_Clinical_NL2SQL_Improves_With_Use.md` | Feedback loop: exemplar bank + predicate decomposition for production improvement | Clinical (custom) |

**NL-Robustness: NL2SQL robustness evolution: diagnosis → ICL robust schema linking → schema evolution → surface vs linguistic** (4 documents)

Robustness as an independent axis distinct from accuracy — diagnostic perturbation, ICL-based robust schema linking, schema-evolution robustness, and surface-noise vs linguistic-variation decomposition.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2023-01-21 | `230121_Dr_Spider_Diagnostic_Evaluation_Text_to_SQL_Robustness.md` | Origin: 17 perturbation types, 3-axis robustness diagnosis | Dr.Spider |
| 2 | 2024-12-17 | `241217_Solid_SQL_Enhanced_Schema_Linking_ICL_Robust_Text_to_SQL.md` | Extension: ICL + two-round example retrieval for adversarial robustness | BIRD |
| 3 | 2026-03-11 | `260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md` | Schema evolution: 10 perturbation types, table-level >> column-level | EvoSchema |
| 4 | 2026-03-17 | `260317_NL2SQL_Robustness_Surface_Noise_Vs_Linguistic_Variation.md` | Decomposition: surface noise vs linguistic variation × traditional vs agentic | 10 perturbation types |

#### LLM (Papers)

**LLM-1: context window limits: extension → mid-position loss → degradation quantification → systematic framework** (4 documents)

Progression line from context extension techniques to uncovering long-context utilization limits, culminating in a systematic framework.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2023-06-27 | `230627_position_interpolation.md` | Origin: context window extension via position interpolation |
| 2 | 2023-07-06 | `230706_lost_in_the_middle.md` | Problem discovery: degraded utilization of mid-context information |
| 3 | 2025-07-14 | `250714_context_rot.md` | Deepening: quantifying performance degradation as input tokens increase |
| 4 | 2025-10-30 | `251030_context_engineering.md` | Synthesis: systematic context engineering framework |

**LLM-2: agent memory: architecture design → benchmark → general-purpose impossibility** (3 documents)

Progression from agent memory architecture design to benchmarking, and finally the impossibility of general-purpose memory.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2023-04-01 | `230401_generative_agents.md` | Origin: retrieval/importance/recency-based memory architecture |
| 2 | 2025-11-25 | `251125_evo_memory.md` | Benchmark: self-evolving memory test-time learning evaluation |
| 3 | 2025-11-21 | `251121_memory_isnt_one_thing.md` | Reflection: general-purpose memory impossible, task-specific specialization needed |

**LLM-3: tool-use scaling: multi-agent mixing → 1M-step execution** (2 documents)

Progression from multi-agent test-time scaling to 1M-step error-free execution.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-10-01 | `251001_tumix.md` | Origin: multi-agent test-time scaling + tool mixing |
| 2 | 2025-11-12 | `251112_maker.md` | Extreme: 1M-step error-free task execution |

**LLM-4: agent continual learning: early experience → nested architecture** (2 documents)

Progression from early-experience agent learning to nested learning architectures.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-10-01 | `251001_agent_learning_early_experience.md` | Origin: early-experience agent learning |
| 2 | 2025-11-07 | `251107_nested_learning.md` | Deepening: continual learning via nested architecture |

**LLM-5 (CE-8): production memory architecture: governed → byte-rover → mesh protocol → typed semantic → industrial → schema-grounded** (6 documents)

Production-grade memory architectures with typed schemas, governance, multi-agent semantic infrastructure, and industrial deployment. Mirror to LLM-2 but on the production-engineering axis.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-03-18 | `260318_Governed_Memory_Production_Architecture_Multi_Agent.md` (in agent_orchestration) | Origin: governance-aware memory primitive | LongMemEval |
| 2 | 2026-04-02 | `260402_ByteRover_Agent_Native_Memory_LLM_Curated_Hierarchical_Context.md` | Extension: LLM-curated hierarchical context as agent-native primitive | LongMemEval, LoCoMo |
| 3 | 2026-04-21 | `260421_Mesh_Memory_Protocol_Semantic_Infrastructure_Multi_Agent.md` | Multi-agent semantic infra: MMP as semantic layer above tool/task-delegation, lineage tracking + remix | — |
| 4 | 2026-04-23 | `260423_Memanto_Typed_Semantic_Memory_Information_Theoretic_Retrieval_Long_Horizon_Agents.md` | Standardization: 13 typed categories as universal memory layer, sub-90ms retrieval | LongMemEval 89.8%, LoCoMo 87.1% |
| 5 | 2026-04-29 | `260429_HLTM_Hierarchical_Long_Term_Semantic_Memory_LinkedIn_Hiring_Agent.md` | Industrial: LinkedIn Hiring Agent production deployment | Internal LinkedIn metrics |
| 6 | 2026-04-30 | `260430_Schema_Grounded_Memory_Reliable_AI_Memory_via_Iterative_Schema_Aware_Extraction.md` | Reliability: 3-stage decomposition + validation gate, accuracy 90.42% / F1 97.10% | LongMemEval, LoCoMo |

#### Context/Memory — context_memory (Papers)

> Note: context/memory paper progression lines are managed mainly in `context_memory/AGENTS.md`'s `## Research Flow Summary` (CE-8~CE-11, LLM-7/8, etc.). Below are the newer lines also cataloged in reference.md.

**CE-11: adaptive context compression ratio (controlling summarization information loss): information-density-based → importance+coherence+budget combination** (2 documents)

A progression line that controls information loss during summarization/compression with a *content-adaptive ratio* rather than a *uniform ratio*. Preserving high-density spans and maintaining the logical chain are the core.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-03-26 | `260326_Density_Aware_Soft_Context_Compression_Semi_Dynamic_Ratio.md` | Origin: information-density-based Discrete Ratio Selector, semi-dynamic compression ratio | mean-pooling backbone |
| 2 | 2026-03-31 | `260331_Developing_Adaptive_Context_Compression_LLMs_Long_Running_Interactions.md` | Extension: importance-aware selection + coherence-sensitive filtering + dynamic budget — 3-axis combination | LOCOMO, LongBench |

> Enhancement target: 260331 names 260326 (Density-aware) in plain text without a markdown link — linkify it in 260331's `## Progression` prose and materialize the edge. (Originally written as "add a sentence to the Abstract + a differentiation-table row"; both surfaces are retired — the Abstract is now the source abstract and is read-only.)

#### Agent Architecture (Papers)

**AA(paper)-1: agent reasoning patterns: ReAct → memory simulation → skill library** (3 documents)

Evolution from single reasoning loops to memory/skill-accumulating agents.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2022-10-06 | `221006_ReAct_Reasoning_And_Acting.md` | Origin: Thought-Action-Observation pattern |
| 2 | 2023-04-01 | `230401_generative_agents.md` | Extension: memory-based agent simulation |
| 3 | 2023-05-25 | `230525_Voyager_Open_Ended_Embodied_Agent.md` | Deepening: skill library + autonomous exploration |

**AA(paper)-2: tool-use evolution: self-learning → declarative programming → reliability analysis** (5 documents)

Maturation from tool usage capabilities through reliability analysis, formal protocol semantics, to multi-step orchestration training.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2023-02-09 | `230209_Toolformer_Language_Models_Teach_Themselves_To_Use_Tools.md` | Origin: self-supervised tool learning |
| 2 | 2023-10-05 | `231005_DSPy_Compiling_Declarative_Language_Model_Calls.md` | Extension: declarative programming |
| 3 | 2026-02-10 | `260210_Information_Fidelity_Tool_Using_LLM_Agents.md` | Analysis: MCP tool call error propagation |
| 4 | 2026-03-25 | `260325_Formal_Semantics_Agentic_Tool_Protocols_Process_Calculus.md` | Formalization: process calculus for SGD/MCP bisimilarity, MCP+ extension |

**AA(paper)-3: agent scale limits: test-time scaling → 1M-step → infinite horizon** (3 documents)

Architecture designs pushing scaling limits.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-10-01 | `251001_tumix.md` | Origin: multi-agent test-time scaling |
| 2 | 2025-11-12 | `251112_maker.md` | Extreme: 1M-step error-free execution |
| 3 | 2026-01-03 | `260103_InfiAgent_Infinite_Horizon_Framework.md` | Extension: infinite horizon framework |

**AA(paper)-4: agent evaluation: general protocol → personal-context tool use** (2 documents)

From general evaluation to real-use context-aware assessment.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-02-26 | `260226_General_Agent_Evaluation.md` | Origin: unified protocol, model>architecture 85x |
| 2 | 2026-03-02 | `260302_ASTRA_Bench_Tool_Use_Agent_Reasoning.md` | Deepening: personal context tool use evaluation |

**AA(paper)-5: agent skill acquisition: early experience → nested learning → step-level experience augmentation → fleet skill distillation** (4 documents)

From experience-based learning to automatic skill discovery, cross-model transferable skill distillation, and step-level experience retrieval within an episode.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-10-01 | `251001_agent_learning_early_experience.md` | Origin: early-experience agent learning |
| 2 | 2025-11-07 | `251107_nested_learning.md` | Deepening: nested learning architecture |
| 3 | 2026-03-18 | `260318_SLEA_RL_Step_Level_Experience_Augmented_RL.md` | Step-level: per-step experience retrieval + observation clustering + multi-level credit assignment |
| 4 | 2026-03-26 | `260326_Trace2Skill_Distill_Trajectory_Local_Lessons_Transferable_Agent_Skills.md` | Scale: parallel fleet distillation, cross-model skill transfer +57.65pp |

**AA(paper)-Runtime-Interception: runtime tool-call interception gate: pre-execution contract → tool-call boundary enforcement → graduated verdict generalization** (3 documents)

Runtime "intercept-before-execution" gate lineage — verify or score a tool call at its boundary *before* real-world side effects occur. Distinct from AA(paper)-Skill-Sec (which scopes to the Agent Skills threat surface); this line is the single execution-boundary gate generalizing from narrow (prompt-injection / robot-actuation) to all tool-call side effects. **260413 ClawGuard is cross-listed here and in AA(paper)-Skill-Sec** (bridge node).

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 2 | 2026-04-13 | `260413_ClawGuard_Runtime_Security_Framework_Tool_Augmented_Agents.md` | Bridge: deterministic tool-call boundary enforcement (also AA(paper)-Skill-Sec) | AgentDojo |

**AA(paper)-MA-failure-extended (extends AA(paper)-MAfail): attribution → trace contamination → consensus paradox → preserving disagreement** (4 documents)

Multi-agent system failure modes — diagnosis, structural causes, and mitigation.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-03-26 | `260326_Rethinking_Failure_Attribution_Multi_Agent_Systems.md` | Origin: multi-perspective failure attribution | GAIA |
| 2 | 2026-04-30 | `260430_Trace_Level_Information_Contamination_Multi_Agent_Systems.md` | Quantification: trace divergence in multi-agent traces | Multi-Challenge |
| 3 | 2026-04-30 | `260430_Inverse_Wisdom_Law_Architectural_Tribalism_Consensus_Paradox_Agentic_Swarms.md` | Mechanistic law: Tribalism Coefficient + Sycophantic Weight, 12,804 trajectories | GAIA, SWE-bench |
| 4 | 2026-04-29 | `260429_Preserving_Disagreement_Architectural_Heterogeneity_Coherence_Validation_Multi_Agent.md` | Mitigation: architectural heterogeneity + coherence validation | Multi-Challenge |

**AA(paper)-MA-Collapse (sister of AA(paper)-MA-failure-extended): multi-agent structural collapse — execution tracing → governance corruption → role consistency → representational collapse → diversity collapse → superficial success** (6 documents)

Multi-agent structural-failure cluster crystallizing in 2026-Q2: how role-prompted MAS systematically lose perspective diversity, role boundaries, and external-vs-internal correctness alignment. Companion to MA-failure-extended (which focuses on attribution/contamination); this line focuses on collapse mechanisms and their measurement.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-03-18 | `260318_Implicit_Execution_Tracing_Multi_Agent_Attribution.md` | Attribution primitive: token-level watermarking + transition-aware scoring for post-hoc attribution when only final text survives | Custom IET corpus |
| 2 | 2026-03-19 | `260319_I_Cant_Believe_Its_Corrupt_Multi_Agent_Governance.md` | Governance: 28K transcripts, institutional structure > model identity as outcome determinant | Custom corruption sim |
| 3 | 2026-04-03 | `260403_Improving_Role_Consistency_Multi_Agent_Quantitative_Role_Clarity.md` | Role clarity matrix: Frobenius norm regularizer, ChatDev overstepping rate 46.4%→8.4% (Qwen), 43.4%→0.2% (Llama) | ChatDev |
| 4 | 2026-04-04 | `260404_Representational_Collapse_Multi_Agent_LLM_Committees.md` | Measurement: role-prompted committees converge to mean cosine 0.888; DALC diversity-weighted consensus +3pp / -26% cost | GSM8K |
| 5 | 2026-04-20 | `260420_Diversity_Collapse_Multi_Agent_LLM_Systems.md` | Structural cause: 3-level (model/cognition/system) analysis, compute-efficiency paradox + authority-driven suppression + dense-topology premature convergence | Open-ended ideation |
| 6 | 2026-04-21 | `260421_Superficial_Success_Internal_Breakdown_Adaptive_MAS.md` | Generalization failure: topological overfitting + illusory coordination; surface-success vs internal-correctness gap | Custom adaptive MAS bench |

**AA(paper)-Harness-Theory: NLAH portable → architectural design decisions empirical** (2 documents)

Theoretical maturation of agent harnesses from blog-side practice (X-AA-1) to formal artifact / empirical pattern catalogue.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-03-26 | `260326_Natural_Language_Agent_Harnesses.md` | Origin: portable NLAH artifact + IHR runtime | Terminal Bench |
| 2 | 2026-04-20 | `260420_Architectural_Design_Decisions_AI_Agent_Harnesses.md` | Empirical map: 70 projects → 5 design dimensions × 5 architectural patterns | — |

#### Ontology (Papers)

**ON(paper)-1: ontology AI governance: Toulmin argumentation → SHACL graph constraints** (2 documents)

Inspectable semantic layers and graph constraints for safe agentic AI.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-12-04 | `251204_Enabling_Ethical_AI_Ontological_Context_Agentic_Decisions.md` | Origin: OntoKai, Toulmin argumentation |
| 2 | 2025-12-23 | `251223_G_SPEC_Graph_Symbolic_Policy_Enforcement_Safe_Agentic_AI.md` | Deepening: SHACL, zero violation |

**ON(paper)-2: enterprise neuro-symbolic: deterministic process → runtime negotiation** (2 documents)

LLM + predicate logic + enterprise KG integration.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-01-22 | `260122_AUTOBUS_Autonomous_Business_System_Neuro_Symbolic_AI.md` | Origin: deterministic business process execution |
| 2 | 2026-01-29 | `260129_Liquid_Interfaces_Dynamic_Ontology_Autonomous_Systems.md` | Shift: runtime semantic negotiation |

**ON(paper)-3: ontology safety/curation: verifiable logic → agent curation benchmark** (2 documents)

Safety ontology patterns and automated ontology curation benchmarking.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-02-09 | `260209_VIRF_Grounding_Planners_Verifiable_Logic.md` | Origin: tutor-apprentice, 0% hazard rate |
| 2 | 2026-02-09 | `260209_FlyAOC_Evaluating_Agentic_Ontology_Curation.md` | Benchmark: first agentic ontology curation eval |

**ON(paper)-4: GraphRAG efficiency: HyperNode acceleration → core-based hierarchy** (2 documents)

Efficiency innovations in graph-based retrieval augmented generation.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-02-24 | `260224_HELP_HyperNode_Expansion_Logical_Path_GraphRAG.md` | Origin: HyperNode, 28.8x speedup |
| 2 | 2026-03-05 | `260305_Core_Based_Hierarchies_Efficient_GraphRAG.md` | Extension: deterministic k-core, Leiden replacement |

**ON(paper)-5: KG reasoning agent: autonomous graph exploration → enterprise RL search** (2 documents)

Training agents for autonomous knowledge graph exploration and reasoning.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-02 | `260302_GraphScout_Intrinsic_Exploration_Agentic_Graph_Reasoning.md` | Origin: autonomous KG exploration, 4B > Qwen-Max |
| 2 | 2026-03-05 | `260305_KARL_Knowledge_Agents_Via_Reinforcement_Learning.md` (now in `../model_training/`) | Extension: enterprise search RL, Pareto-optimal |

**ON(paper)-6: LLM-based KG Completion: token fusion → structural clustering verification** (2 documents)

A progression line of competing approaches that leverage LLMs for KG completion.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-02-26 | `260226_KGT_Tokenization_Fusion_Decoupling_LLM_KG_Granularity.md` | Origin: entity-level tokenization, relation-guided gating | KGC standard |
| 2 | 2026-03-12 | `260312_OMNIA_LLM_Knowledge_Graph_Completion.md` | Alternative: semantic clustering + LLM verification | KGC standard |

**ON(paper)-7: Temporal KG: ontology-guided extrapolation → emerging entities → continuous phase → adaptive decay** (4 documents)

Temporal knowledge graph reasoning chain — from ontology-guided TKG extrapolation through inductive reasoning on emerging entities, continuous phase rotation, and velocity-volatility adaptive decay.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-07 | `260407_OntoTKGE_Ontology_Enhanced_Temporal_Knowledge_Graph_Extrapolation.md` | Origin: ontology-guided TKG extrapolation |
| 2 | 2026-04-11 | `260411_TransFIR_Inductive_Reasoning_Temporal_KG_Emerging_Entities.md` | Extension: inductive reasoning over emerging entities |
| 3 | 2026-04-13 | `260413_Time_Not_Label_Phase_Rotation_Temporal_KG_Agentic_Memory.md` | Shift: continuous phase rotation, time decoupled from explicit labels |
| 4 | 2026-04-22 | `260422_Not_All_Memories_Age_The_Same_Adaptive_Decay_Knowledge_Graphs.md` | Deepening: velocity-volatility analysis for dynamic decay |

**ON(paper)-8: Ontology-guided KG construction: OntoKG → DIAL → Frugal → TRACE → AutoPKG → Methods → Automatic** (7 documents)

Automated ontology-guided KG construction with cost, traceability, and personal-KG variants.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-03 | `260403_OntoKG_Ontology_Oriented_KG_Construction_Intrinsic_Relational_Routing.md` | Origin: ontology-guided KG construction |
| 2 | 2026-03-20 | `260320_DIAL_KG_Schema_Free_Incremental_Knowledge_Graph_Construction.md` | Extension: dialogue-driven incremental construction |
| 3 | 2026-04-13 | `260413_Frugal_KG_Construction_Local_LLMs_Zero_Shot.md` | Cost: cost-efficient KG construction |
| 4 | 2026-04-03 | `260403_TRACE_KG_Text_Driven_Schema_Context_Enriched_Knowledge_Graphs.md` | Traceability: traceable KG construction |
| 5 | 2026-04-18 | `260418_AutoPKG_Automated_Dynamic_E_Commerce_Product_Attribute_Knowledge_Graph.md` | Personal: automated personal KG construction |
| 6 | 2026-03-26 | `260326_Methods_For_Knowledge_Graph_Construction_From_Text_Collections.md` | Method survey: methods catalogue |
| 7 | 2026-04-22 | `260422_Automatic_Ontology_Construction_LLMs_External_Memory_Verification_Planning.md` | Automation: automatic ontology construction |

**ON(paper)-9: Enterprise KG-RAG agent: SHARP → GroundedKG-RAG → EvoRAG → CacheRAG** (4 documents)

Enterprise KG-RAG agent progression. Companion line to ON(paper)-4 efficiency thread.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-05 | `260405_SHARP_Schema_Aware_Planning_Hybrid_Knowledge_KG_Triple_Verification.md` | Origin: enterprise KG-RAG agent |
| 2 | 2026-04-06 | `260406_GroundedKG_RAG_Grounded_Knowledge_Graph_Index_Long_Document_QA.md` | Hallucination reduction: grounded KG-RAG |
| 3 | 2026-04-17 | `260417_EvoRAG_KG_RAG_Automatic_Evolve_Feedback_Backpropagation.md` | Adaptation: evolution-based RAG adaptation |
| 4 | 2026-04-28 | `260428_CacheRAG_Semantic_Caching_System_RAG_Knowledge_Graph_QA.md` | Operations: RAG cache strategy |

**ON(paper)-11 (extends ON(paper)-5): KG reasoning agent — GraphScout → KARL → KG-Hopper → RALP → Topology-Aware → KG-Reasoner → GLOW** (7 documents)

Extends ON-5 to a 7-document chain.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-02 | `260302_GraphScout_Intrinsic_Exploration_Agentic_Graph_Reasoning.md` | Origin: autonomous KG exploration |
| 2 | 2026-03-05 | `260305_KARL_Knowledge_Agents_Via_Reinforcement_Learning.md` (now in `../model_training/`) | Enterprise: enterprise RL search |
| 3 | 2026-03-22 | `260322_KG_Hopper_Compact_Open_LLMs_Knowledge_Graph_Reasoning_RL.md` | RL multi-hop: 7B open LLM, single-round multi-hop traversal |
| 4 | 2026-04-14 | `260414_RALP_Learning_CoT_Prompts_Knowledge_Graph_Link_Prediction.md` | Routing: relation-aware path routing |
| 5 | 2026-04-14 | `260414_Topology_Aware_Reasoning_Incomplete_KG_Soft_Prompting.md` | Structure: topology-aware KG reasoning |
| 6 | 2026-04-15 | `260415_GLOW_LLM_GNN_Open_World_QA_Knowledge_Graphs.md` | Light-weight: efficient KG reasoning |
| 7 | 2026-04-14 | `260414_KG_Reasoner_Reinforced_End_to_End_Multi_Hop_Knowledge_Graph_Reasoning.md` | Synthesis: unified KG reasoner |

**ON(paper)-12: Foundational ontology lineage (decadal): Construction Engineering → gUFO → IDEA2 → WiseOWL → OWL Active Learning** (5 documents)

Multi-decade progression line connecting foundational ontology theory (1997 construction-engineering methodology) to LLM-era ontology engineering.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 1997-09-05 | `970905_Construction_Of_Engineering_Ontologies_For_Knowledge_Sharing_And_Reuse.md` | Methodology: construction engineering |
| 2 | 2026-03-21 | `260321_gUFO_Gentle_Foundational_Ontology_Semantic_Web_Knowledge_Graphs.md` | LLM-era foundation: UFO-based ontology model |
| 3 | 2026-04-01 | `260401_IDEA2_Expert_In_The_Loop_Competency_Question_Ontology_Engineering.md` | Competency: competency questions |
| 4 | 2026-04-13 | `260413_WiseOWL_Evaluating_Ontological_Descriptiveness_Semantic_Correctness.md` | Evaluation: foundational ontology evaluation |
| 5 | 2026-04-17 | `260417_From_Subsumption_To_Satisfiability_LLM_Assisted_Active_Learning_OWL.md` | Active learning: AL-based OWL ontology learning |

**ON(paper)-14: KG for code generation/exploration: domain code retrieval → codebase memory** (2 documents)

Knowledge-graph-augmented code agents — from domain-specific API knowledge to project-scale persistent codebase memory.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-03-22 | `260322_DomAgent_Knowledge_Graphs_Case_Based_Reasoning_Code_Generation.md` | Origin: top-down KG (API hierarchy) + bottom-up case retrieval, small open model closes gap to large proprietary LLM | DS-1000, real truck SW |
| 2 | 2026-03-28 | `260328_Codebase_Memory_Tree_Sitter_Knowledge_Graphs_LLM_Code_Exploration_MCP.md` | Extension: Tree-Sitter persistent KG via MCP, 66 langs, 10x token reduction, 92% answer quality | 31 real repos |

**ON(paper)-15: logic-theoretic ontology: active learning OWL → Horn DL fitting → algebraic projection** (5 documents)

Formal logic / description logic foundations for LLM-era ontology engineering — distinct from ON-12 (which is the broader foundational lineage).

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-04-17 | `260417_From_Subsumption_To_Satisfiability_LLM_Assisted_Active_Learning_OWL.md` | LLM-assisted active learning for OWL ontologies, Type II error guarantee | 13 commercial LLMs |
| 2 | 2026-04-28 | `260428_Fitting_Horn_DL_Ontologies_ABox_Query_Examples_Simulation_Quantifiers.md` | Horn DL fitting from ABox query examples with simulation quantifiers | — |
| 3 | 2026-05-09 | `260509_Open_Ontologies_Tool_Augmented_Engineering_Stable_Matching.md` | Tool-augmented ontology engineering via stable matching | — |
| 4 | 2026-05-13 | `260513_Paper_AOP_Algebraic_Ontology_Projection_F2_Logical_Collapse_LLM.md` | F2 algebraic projection, logical collapse analysis | — |
| 5 | 2026-05-13 | `260513_Paper_Horn_Extension_DL_Lite_NL_Data_Complexity.md` | Horn extension of DL-Lite NL, data complexity analysis | — |

#### Model Training (Papers)

**MT(paper)-1: MoE architecture scaling: sparse gating → distributed training → routing simplification → open-source** (4 documents)

Progression from pioneering sparse MoE through distributed training to simplified routing and open-source release.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2017-01-23 | `170123_Outrageously_Large_Neural_Networks_Sparsely_Gated_MoE.md` | Origin: Sparsely-Gated MoE, 137B, conditional computation |
| 2 | 2020-06-30 | `200630_GShard_Scaling_Giant_Models_Conditional_Computation.md` | Scale: 600B, 2048 TPU, automatic sharding |
| 3 | 2021-01-11 | `210111_Switch_Transformers_Scaling_Trillion_Parameter_Models.md` | Simplification: top-1 routing, 1.6T, 7x pretraining speed |
| 4 | 2024-01-08 | `240108_Mixtral_Of_Experts.md` | Open-source: 8x7B, Llama 2 70B surpassed, Apache 2.0 |

**MT(paper)-2: RL algorithm efficiency: critic-free → instability resolution → minimalism → DPO equivalence → dynamic clipping** (10 documents)

RL algorithm efficiency evolution from removing the critic network through stabilization to theoretical unification with DPO, dynamic clipping, distributional reasoning, rollout pruning, prompt selection, and multilingual extension.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2024-02-05 | `240205_DeepSeekMath_Pushing_Limits_Mathematical_Reasoning.md` | Origin: GRPO, critic-free RL, PPO memory halved |
| 2 | 2025-01-22 | `250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md` | Leap: pure RL emergent reasoning, SFT unnecessary |
| 3 | 2025-03-18 | `250318_DAPO_Open_Source_LLM_Reinforcement_Learning_System_At_Scale.md` | Stabilization: 4 instability factors resolved, fully reproducible |
| 4 | 2025-04-15 | `250415_Minimalist_LLM_Reasoning_Rejection_Sampling_To_Reinforce.md` | Minimization: rejection sampling ≈ GRPO/PPO |
| 5 | 2025-10-01 | `251001_It_Takes_Two_GRPO_Is_Secretly_DPO.md` | Equivalence: GRPO ≈ DPO proof, 2-rollout 98.1% |
| 6 | 2026-03-05 | `260305_BandPO_Bridging_Trust_Regions_And_Ratio_Clipping.md` | Theory: Band operator, probability-aware dynamic clipping |
| 7 | 2026-03-25 | `260325_Reaching_Beyond_Mode_RL_Distributional_Reasoning_Language_Models.md` | Extension: distributional reasoning beyond mode-seeking RL |
| 8 | 2026-03-25 | `260325_ARRoL_Online_Rollout_Pruning_Faster_Better_RLVR.md` | Efficiency: online rollout pruning, 1.7x training speedup |
| 9 | 2026-03-26 | `260326_HIVE_Online_Verified_Prompt_Selection_Efficient_RL_Training.md` | Efficiency: prompt selection at learning edge, complementary to ARRoL |
| 10 | 2026-03-26 | `260326_TAPO_Translation_Augmented_Policy_Optimization_Multilingual_Mathematical_Reasoning.md` | Extension: GRPO multilingual expansion, translation-reasoning reward separation |

**MT(paper)-3: fine-tuning efficiency: low-rank → quantization combination** (2 documents)

Parameter-efficient fine-tuning from low-rank adaptation to quantized training.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2021-06-17 | `210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md` | Origin: low-rank decomposition, 10,000x parameter reduction |
| 2 | 2023-05-23 | `230523_QLoRA_Efficient_Finetuning_Of_Quantized_LLMs.md` | Deepening: 4-bit NF4 + LoRA, 65B on single 48GB GPU |

**MT(paper)-4: synthetic data efficiency: automatic generation → selection → zero-prompt** (3 documents)

Data efficiency evolution from automated instruction generation through gradient-based selection to zero-prompt synthesis.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2022-12-20 | `221220_Self_Instruct_Aligning_LMs_With_Self_Generated_Instructions.md` | Origin: API $600 for 52K instructions |
| 2 | 2024-02-06 | `240206_LESS_Selecting_Influential_Data_For_Targeted_Instruction_Tuning.md` | Selection: gradient-based 5% data beats full dataset |
| 3 | 2024-06-12 | `240612_Magpie_Alignment_Data_Synthesis_From_Scratch.md` | Extreme: zero-prompt 4M pair generation, alignment data cost 0 |

**MT(paper)-5: agent training: trajectory SFT → tool-use RL → autonomous fine-tuning** (3 documents)

Agent training evolution from trajectory-based SFT through RL-based tool learning to autonomous fine-tuning by agents.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2023-10-19 | `231019_AgentTuning_Enabling_Generalized_Agent_Abilities.md` | Origin: agent trajectory + general data hybrid SFT, 70B ≈ GPT-3.5 |
| 2 | 2025-04-16 | `250416_ToolRL_Reward_Is_All_Tool_Learning_Needs.md` | RL shift: GRPO + multi-dimensional reward for tool use |
| 3 | 2026-03-02 | `260302_FT_Dojo_Autonomous_LLM_Fine_Tuning_With_Language_Agents.md` | Direction reversal: LLM agents autonomously conduct fine-tuning, 10/13 tasks won |

**MT(paper)-6: continual fine-tuning forgetting: replay → module addition → low-rank → parameter isolation → calibration** (8 documents)

Continual fine-tuning forgetting mitigation cluster — 8 papers in 6 weeks (260305→260427) covering replay, weight-additive modules, low-rank PEFT analysis, evolutionary parameter isolation, and the new failure mode of coverage collapse.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-05 | `260305_Replaying_Pre_Training_Data_Improves_Fine_Tuning.md` | Origin: replay-based forgetting mitigation |
| 2 | 2026-03-09 | `260309_Grow_Dont_Overwrite_Fine_Tuning_Without_Forgetting.md` | Module add: weight-frozen module addition |
| 3 | 2026-03-10 | `260310_MSSR_Memory_Aware_Adaptive_Replay_Continual_LLM_Fine_Tuning.md` | Replay variant: multi-stage skill replay |
| 4 | 2026-03-10 | `260310_Catastrophic_Forgetting_Low_Rank_PEFT.md` | Quantification: forgetting in low-rank PEFT |
| 5 | 2026-03-29 | `260329_Low_Rank_Adaptation_Reduces_Catastrophic_Forgetting.md` | Mechanism: why low-rank reduces forgetting |
| 6 | 2026-04-15 | `260415_Evolving_Parameter_Isolation_Supervised_Fine_Tuning.md` | Auto-decision: evolution-based parameter isolation |
| 7 | 2026-04-23 | `260423_Fine_Tuning_Regimes_Define_Distinct_Continual_Learning_Problems.md` | Survey: regime taxonomy |
| 8 | 2026-04-27 | `260427_Continual_Calibration_Coverage_Collapse_Lifelong_LLM_Fine_Tuning.md` | New failure mode: calibration → coverage collapse |

**MT(paper)-7: RL critic revival: critic-free GRPO → distillation → kernel advantage → value model revival** (4 documents)

Reversal arc — papers questioning the GRPO-style critic-free trend and re-introducing value models.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2024-02-05 | `240205_DeepSeekMath_Pushing_Limits_Mathematical_Reasoning.md` | Origin: critic-free GRPO baseline |
| 2 | 2026-03-26 | `260326_Revisiting_On_Policy_Distillation_Empirical_Failure_Modes_Simple_Fixes.md` | Bridge: re-examining distillation in RL |
| 3 | 2026-04-12 | `260412_Bringing_Value_Models_Back_Generative_Critics_RL.md` | Critic revival: when value models help RL |
| 4 | 2026-04-30 | `260430_Kernelized_Advantage_Estimation_Nonparametric_Statistics_LLM_Reasoning.md` | Compromise: kernel smoothing for advantage estimation without value network |

**MT(paper)-8: SFT mechanisms/failure modes: convergence analysis → ILP classification → hallucination mechanism → diversity collapse → SAE diagnosis → InfoSFT mitigation** (7 documents)

A diagnostic cluster asking SFT's "why doesn't it learn" / "what changes and why." 260411 ILP establishes a 5-cause behavioral taxonomy, 260416 the hallucination mechanism, and 260430 measures diversity collapse, after which 260512 adds an SAE-based mechanistic layer and 260514 a token-weighting mitigation. 260410·260425 are the framing axes of convergence theory and ICL comparison.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-10 | `260410_Hybrid_Fine_Tuning_Paradigm_Convergence_Analysis.md` | Theory: hybrid-smoothness convergence framework combining zeroth+first-order |
| 2 | 2026-04-11 | `260411_Why_SFT_Fails_To_Learn_Incomplete_Learning.md` | Diagnostic origin: ILP definition + 5-cause classification (missing prior / pre-train conflict / intra-SFT inconsistency / left-side forgetting / rare pattern) |
| 3 | 2026-04-16 | `260416_Why_Fine_Tuning_Encourages_Hallucinations_And_How_To_Fix_It.md` | Mechanism: localized semantic interference, self-distillation SFT remedy |
| 4 | 2026-04-25 | `260425_Fine_tuning_vs_In_context_Learning_Formal_Language_Perspective.md` | Comparative: quantitative FT vs ICL comparison on a contamination-free formal-language testbed |
| 5 | 2026-04-30 | `260430_Diversity_LLMs_Under_Supervised_Fine_Tuning.md` | Symptom: diagnosing the cause of diversity collapse + TOFU (tempered focal) loss |
| 6 | 2026-05-12 | `260512_Paper_Mechanistic_Investigation_Supervised_Fine_Tuning.md` | Microscopy: analyzing per-layer/per-task sparse feature deformation via pretrained SAE projection |
| 7 | 2026-05-14 | `260514_Paper_InfoSFT_Learn_More_Forget_Less_Information_Aware_Token_Weighting.md` | Mitigation: concentrating the SFT signal on medium-confidence tokens, a one-line loss change |

**MT(paper)-9: rethinking PEFT init/rank/structure (extends MT-3): central refinement → MoE pruning → Fisher init → rank threshold theory → isometric → low-rank rotation** (6 documents)

A cluster rethinking the PEFT-efficiency progression (MT-3) opened by LoRA·QLoRA from the init·rank·structure angles. ShadowPEFT delivers a paradigm shift with a depth-shared central module, and subsequent papers enter the concrete geometric design of PEFT — Fisher-init, theoretical rank threshold, isometric mapping, rotation chain, etc.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-21 | `260421_ShadowPEFT_Shadow_Network_Parameter_Efficient_Fine_Tuning.md` | Paradigm shift: per-weight low-rank → depth-shared centralized refinement, detached inference possible |
| 2 | 2026-04-29 | `260429_DMEP_Adaptive_Module_wise_Expert_Pruning_LoRA_MoE.md` | LoRA-MoE: per-module dynamic expert pruning + heterogeneous count |
| 3 | 2026-05-01 | `260501_Learning_Fisher_Subspace_Guided_Initialization_LoRA_Fine_Tuning.md` | Init: aligning LoRA A/B to a downstream-sensitive subspace via Fisher information |
| 4 | 2026-05-05 | `260505_Rethinking_Rank_Threshold_LoRA_Fine_Tuning.md` | Theory: revisiting the sufficient condition for the recommended r≥12 via asymmetric manifold dim + PL inequality + Rademacher |
| 5 | 2026-05-14 | `260514_Paper_GPart_End_to_End_Isometric_Fine_Tuning_Global_Parameter_Partitioning.md` | Storage extreme: isometric mapping of a d-dim trained vector to full weights via a random-seed partition matrix, storage `d+1` |
| 6 | 2026-05-15 | `260515_LoCO_Low_Rank_Compositional_Rotation_Fine_Tuning.md` | Compositional: skew-symmetric low-rank rotation chain + parallel truncated-exponential approximation |

**MT(paper)-10: RL + LLM-as-Judge / RLAIF revival: regression-aware → online refiner → rollout service → label-free RL → KD via judge → knowledge guidance → production RLAIF → reward search** (8 documents + 1 blog)

An RLAIF-revival cluster that uses LLM-as-judge as the reward to extend RL into domains lacking a verifiable reward. After 260317 REAL formalizes a regression-aware reward and 260403 formalizes KD via judge, 260417 Snowflake produces a production case where a 1.7B surpasses 235B. The progression simultaneously expands both the form of the reward (binary→regression→search) and its source (verifiable→judge→knowledge graph→reward generator).

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-17 | `260317_REAL_Regression_Aware_RL_LLM_As_A_Judge.md` | Origin: binary RL reward → regression-aware (Pearson/Spearman optimal) |
| 2 | 2026-03-18 | `260318_Enhancing_RL_Fine_Tuning_With_Online_Refiner.md` | Dynamic constraint: using the reference model as an online refiner, static KL → automatic response-quality adjustment |
| 3 | 2026-03-19 | `260319_ProRL_Agent_Rollout_As_A_Service_For_RL_Training.md` | Infra: separating rollout into an HTTP service, rootless Singularity, 3-stage async pipeline |
| 4 | 2026-03-30 | `260330_SARL_Label_Free_RL_Rewarding_Reasoning_Topology.md` | Label-free: using the small-world topology of the reasoning graph as reward, extending RLVR to open-ended tasks |
| 5 | 2026-04-03 | `260403_RL_Knowledge_Distillation_LLM_As_A_Judge.md` | KD via judge: RL-based KD with unlabeled data in domains lacking a verifiable reward |
| 6 | 2026-04-14 | `260414_KnowRL_Boosting_LLM_Reasoning_RL_Minimal_Sufficient_Knowledge_Guidance.md` | Knowledge framing: redefining the RLVR hint as minimal-sufficient knowledge-point selection |
| 7 | 2026-04-17 | `260417_blog_snowflake_1_7B_outperform_235B_RLAIF_GRPO.md` | Production: deterministic format check + 8B judge so a 1.7B surpasses 235B, full Snowpark/FSDP/Ray stack (blog) |
| 8 | 2026-05-03 | `260503_Enhanced_LLM_Reasoning_Optimizing_Reward_Functions_Search_Driven_RL.md` | Reward search: making the reward function itself a search target, LM generates candidate rewards + proxy GRPO + ensemble |

**MT(paper)-11: GRPO advantage decomposition (extends MT-2): online refiner → entropy polarity → CIPO failure recycling → LamPO pairwise → PACZero sign-quantization** (5 documents)

A branch of the MT-2 efficiency progression: a cluster trying to recover the information lost when the GRPO group-relative advantage is reduced to a scalar statistic. 260512 discovers token-level entropy polarity, 260514 CIPO recycles failed trajectories, and 260520 LamPO recovers credit assignment via pairwise decomposition. 260507 PACZero handles a sign-quantization advantage update from the privacy angle.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-18 | `260318_Enhancing_RL_Fine_Tuning_With_Online_Refiner.md` | Cross from MT-10: dynamic constraint as advantage shaping |
| 2 | 2026-05-07 | `260507_Paper_PACZero_PAC_Private_Fine_Tuning_Sign_Quantization.md` | Privacy: sign-quantized gradient, releasing only unanimous coordinates for zero mutual information |
| 3 | 2026-05-12 | `260512_Paper_Entropy_Polarity_Reinforcement_Fine_Tuning_Direction_Asymmetry_Control.md` | Token-level: exposing contraction/expansion asymmetry via signed entropy polarity, PAPO weight correction |
| 4 | 2026-05-14 | `260514_Paper_CIPO_Learning_From_Failures_Correction_Oriented_Policy_Optimization.md` | Failure recycling: turning failed trajectories into correction-oriented signals via verifier-only joint loss, pass@K extension |
| 5 | 2026-05-20 | `260520_Paper_LamPO_Lambda_Style_Policy_Optimization_Reasoning_Language_Models.md` | Pairwise decomposition: log-prob-difference confidence weighting, PPO-style critic-free + ROUGE-L auxiliary |

**MT(paper)-12: Fine-tuning audit·safety·private: calibration collapse → noise sensitivity → behavioral canaries → adversarial refusal → parameter risk → robust failure mgmt → safety anchor → acceptance cards** (8 documents)

A cluster that diagnoses and defends against fine-tuning side effects. Starting from 260412 sycophancy-driven calibration collapse, through 260414 noise sensitivity, 260424 audit primitive (behavioral canaries), and 260429 refusal-geometry analysis, the two papers 260506·260507 present sample-level risk scoring and geometric bottleneck defense, and 260511 presents 4-diagnostic standardization. Cross-cite relationship with the AA(paper)-Skill-Sec progression.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-12 | `260412_Calibration_Collapse_Sycophancy_Fine_Tuning.md` | Origin: sycophancy-inducing GRPO collapses ECE/MCE, residual remains even after post-hoc matrix scaling |
| 2 | 2026-04-14 | `260414_Analyzing_Effect_Of_Noise_In_LLM_Fine_Tuning.md` | Noise: label noise dominates — grammatical/typographical noise acts as a mild regularizer, damage localizes to task-specific layers |
| 3 | 2026-04-24 | `260424_Behavioral_Canaries_Auditing_Private_Retrieved_Context_RL_Fine_Tuning.md` | Audit primitive: auditing retrieved-context use in RL post-training via trigger-conditioned stylistic-preference pairs, AUROC 0.756 |
| 4 | 2026-04-29 | `260429_Dynamic_Adversarial_Fine_Tuning_Reorganizes_Refusal_Geometry.md` | Mechanism: how refusal geometry is reorganized under adversarial FT |
| 5 | 2026-05-06 | `260506_Parameter_Dynamics_Risk_Scoring_Sample_Level_Safety_Degradation.md` | Sample-level: per-sample safety-degradation risk score based on parameter dynamics |
| 6 | 2026-05-06 | `260506_Robust_LLM_Post_Training_Automatic_Failure_Management_RFT.md` | Robustness: framework for automatic management of post-training failures |
| 7 | 2026-05-07 | `260507_Paper_Safety_Anchor_Defending_Harmful_Fine_Tuning_Geometric_Bottleneck.md` | Defense: SBR that anchors the pre-unembedding hidden state to a safety-aligned reference, a single anchor suffices |
| 8 | 2026-05-11 | `260511_Paper_Acceptance_Cards_Four_Diagnostic_Standard_Safe_Fine_Tuning_Defense.md` | Standardization: unifying safe-fine-tuning-defense evaluation via a 4-diagnostic standard |

**MT(paper)-13: domain last-mile / tool-internalization SLM: AgenticAI dialog gen → IAP personalized QA → LIFT table → PRISM personalised → tool QLoRA** (5 documents)

A cluster that last-mile fine-tunes SLMs to a specific domain·tool·user. Starting with 260414 AgenticAI's topic-guided dialog generation, 260512 IAP does intent-aware personalization, 260513 LIFT splits work into two stages (frozen large + fine-tuned small), 260513 PRISM does human-simulated-user-based personalization, and 260518 internalizes the tool description into the model via QLoRA so it uses tools without the description at inference.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-14 | `260414_AgenticAI_DialogGen_Topic_Guided_Conversation_Generation.md` | Origin: synthesizing agent SFT data via topic-guided dialog generation |
| 2 | 2026-05-12 | `260512_Paper_IAP_RL_Intent_Aware_Personalized_Question_Answering.md` | Personalization: applying RL to intent-aware personalized QA |
| 3 | 2026-05-13 | `260513_Paper_LIFT_Last_Mile_Fine_Tuning_Table_Explicitation.md` | Two-stage: frozen large-LM extraction + fine-tuned 1B-24B SLM last-mile correction, 1000 examples |
| 4 | 2026-05-13 | `260513_Paper_PRISM_X_Personalised_Fine_Tuning_Human_Simulated_Users.md` | User-simulated: personalised FT based on human-simulated users |
| 5 | 2026-05-18 | `260518_Internalizing_Tool_Knowledge_Small_Language_Models_QLoRA.md` | Tool internalization: internalizing the tool description into the model via QLoRA, description-free inference cuts input tokens 82.6% |

**MT(paper)-14: fine-grained RL algorithm variants (extends MT-2/10/11): verifier reward → RAG RL → hierarchical step RL → group-advantage SFT-as-policy → PER → distributional alignment games → quality reward → curriculum internalization → team self-play** (11 documents)

A cluster that further subdivides the RL recipe by one more step — verifier types, RAG/multimodal application, hierarchical credit assignment, distributional formulation, infrastructure, etc. — on top of the major axes covered by MT-2 (critic-free efficiency)·MT-10 (judge reward)·MT-11 (advantage decomposition).

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-01 | `260401_Execution_Verified_RL_Optimization_Modeling.md` | Verifier form: a math-optimization solver as a deterministic verifier, no process supervision needed, cross-solver transfer possible |
| 2 | 2026-04-01 | `260401_RefineRL_Competitive_Programming_Self_Refinement_RL.md` | Self-refinement: a skeptical validation agent adds edge-case tests, iterative self-correction RL (4B > 32B) |
| 3 | 2026-04-02 | `260402_RRPO_Optimizing_RAG_Rerankers_LLM_Feedback_RL.md` | RAG application: downstream LLM answer accuracy as RL reward, stabilized with a reference-anchored baseline |
| 4 | 2026-04-07 | `260407_STEP_HRL_Hierarchical_RL_Augmented_Step_Level_Transitions.md` | Hierarchical: step-level RL that compresses full history into global-progress + local summary |
| 5 | 2026-04-15 | `260415_GFT_Imitation_to_Reward_Fine_Tuning_Unbiased_Group_Advantages.md` | Bridge: reinterpreting SFT as a policy gradient of a sparse implicit reward, group-advantage contrastive + dynamic coefficient |
| 6 | 2026-04-18 | `260418_Freshness_Aware_Prioritized_Experience_Replay_LLM_VLM_RL.md` | PER correction: solving priority staleness in fast-policy-drift settings via exponential age-decay |
| 7 | 2026-04-29 | `260429_Distributional_Alignment_Games_Answer_Level_Fine_Tuning.md` | Game-theoretic: lifting answer-level alignment into a Policy-vs-Target two-player game, Nash equilibrium ≡ the original solution (Coherence-GRPO) |
| 8 | 2026-05-04 | `260504_Generalized_Distributional_Alignment_Games_Unbiased_Answer_Level_Fine_Tuning.md` | Generalization: extending DAG with arbitrary Bregman divergence, U-statistic minimax estimator Θ(1/K²) bias, AQP zero online overhead |
| 9 | 2026-05-09 | `260509_Forge_Quality_Aware_RL_NP_Hard_Optimization_LLMs.md` | Continuous reward: binary RLVR → Quality Ratio, 7B > GPT-4o, cross-task transfer |
| 10 | 2026-05-11 | `260511_Paper_Internalizing_Curriculum_Judgment_LLM_Reinforcement_Fine_Tuning.md` | Curriculum internalization: the policy directly predicts within-prompt reward variance, task + self-judgment joint reward (~67% faster convergence) |
| 11 | 2026-05-11 | `260511_Team_Based_Self_Play_Dual_Adaptive_Weighting_Fine_Tuning.md` | Self-play extension: multiple historical checkpoints as a team, dual weighting of target response + per-member contribution |

**MT(paper)-15: SFT recipe variants: WSO pretraining → CoT filtering → memory-efficient layer sampling → noisy annotation → depth profile → bilevel FocuSFT → optimizer mismatch → mixture optimization → early data exposure → program memory → alignment dynamics → ChunkFT** (12 documents)

A recipe-level variant cluster on *how* and what SFT learns. Adjacent camp to MT-3 (PEFT)·MT-8 (SFT mechanisms). Covers the entire SFT pipeline — the effect of pretraining choice on SFT performance, optimizer mismatch, working-set/byte-stream memory optimization, mixture·curriculum recipes, etc.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-17 | `260317_Pretraining_Without_LR_Decay_Enhances_SFT.md` | Pretraining choice: decay-free WSO takes a val-loss hit but reaches flatter minima → better post-SFT (sharpness-vs-SFT r=−0.709) |
| 2 | 2026-04-02 | `260402_Reasoning_Patterns_Long_CoT_SFT_Generalization.md` | Data filtering: divergent/branch-heavy CoT lowers train loss but hurts generalization; filtering to convergent/deductive gives +5.1% AIME25 |
| 3 | 2026-04-19 | `260419_REALM_Reliable_Expertise_Aware_Fine_Tuning_Noisy_Annotations.md` | Annotation noise: unsupervised joint learning of model + per-annotator expertise, mixture (model+uniform) + multi-task expertise matrix |
| 4 | 2026-05-11 | `260511_FocuSFT_Bilevel_Optimization_Long_Context_Fine_Tuning.md` | Bilevel: inner fast-weight adapts to context, outer SFT is conditional; bidirectional context attention reduces the training attention sink 529x |
| 5 | 2026-05-11 | `260511_Paper_Can_Muon_Fine_Tune_Adam_Pretrained_Models.md` | Optimizer mismatch: diagnosing the Adam-pretrained → Muon-finetune mismatch as disruption proportional to update strength, mitigated by a LoRA constraint |
| 6 | 2026-05-11 | `260511_DynaMiCS_Fine_Tuning_LLMs_Performance_Constraints_Dynamic_Mixtures.md` | Mixture optimization: dynamically reweighting the domain mixture via the slope matrix of a short probing run, constrained optimization without a reference model |
| 7 | 2026-05-12 | `260512_Paper_Early_Data_Exposure_Improves_Robustness_Subsequent_Fine_Tuning.md` | Pretraining curriculum: immediate post-training metrics fail to predict post-FT retention, pre-mix post-training data into pretraining |
| 8 | 2026-05-13 | `260513_Paper_Continual_Fine_Tuning_LLMs_Program_Memory.md` | Continual: organizing LoRA adapters as attention-retrieved program-memory slots, zero inference overhead + parameter isolation |
| 9 | 2026-05-18 | `260518_Alignment_Dynamics_in_LLM_Fine_Tuning.md` | Theory: decomposing the closed-form SGD update of the alignment score into Rebound + Driving, predicting the Rehearsal Priming Effect |
| 10 | 2026-05-20 | `260520_Paper_ChunkFT_Byte_Streamed_Optimization_Memory_Efficient_Full_Fine_Tuning.md` | Memory extreme: Llama-3-8B full FT on a single RTX 4090 via dynamic working set + byte-streamed sub-tensor gradient (13.72GB / 7B / 1K) |

**MT(paper)-16: Multimodal·Code domain RL/SFT: adversarial co-evolution → VLM reasoning tax → multi-turn vision RAG → multilingual code pivot → floor-plan RLVR → code execution-trace consistency** (6 documents)

Domain-specialized — a cluster that settles the RL/SFT recipe into code generation, vision-language, and structured generation. It applies MT-2's general RL recipe to specific modalities·structured outputs and adds domain-specific techniques such as separable reward, IR pivot, and execution-trace verifier.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-16 | `260316_Code_A1_Adversarial_Evolving_Code_LLM_Test_LLM_Via_RL.md` | Code adversarial: separated adversarial co-evolution of Code-LLM and Test-LLM (preventing the self-collusion of single-model self-play) + Mistake Book replay |
| 2 | 2026-03-27 | `260327_Mitigating_Reasoning_Tax_Vision_Language_Fine_Tuning_IADA.md` | VLM reasoning tax: mitigating the cross-depth-access loss of VLM-SFT via input-adaptive modality-aware depth aggregation (0.14M params, +9.5 reasoning) |
| 3 | 2026-04-15 | `260415_MM_Doc_R1_Multi_Turn_RL_Document_VQA.md` | Multi-turn vision RAG: replacing GRPO's mean baseline with similarity-weighted averaging (Similarity-based Policy Optimization, +5~6%) |
| 4 | 2026-04-20 | `260420_CodePivot_Bootstrapping_Multilingual_Transpilation_LLMs_RL.md` | Multilingual code: bootstrapping transpilation without a parallel corpus using Python as an IR pivot + Aggressive-Partial-Functional dense reward (7B > 235B) |
| 5 | 2026-05-13 | `260513_Generative_Floor_Plan_Design_LLMs_RLVR.md` | Structured output: RLVR for constrained floor-plan generation — separable verifiable reward (numerical area + topological connectivity + validity), 94% fewer compatibility violations |
| 6 | 2026-05-18 | `260518_CodeThinker_Consistency_Based_RL_Code_Reasoning.md` | Stepwise consistency: reward comparing predicted execution trace vs ground-truth trace + branching-uncertainty-based dynamic beam |

#### Foundations (Papers)

**AF(paper)-1: scaling-law evolution: power-law discovery → compute-optimal correction → open-source validation** (3 documents)

Progression where Kaplan's scaling laws are corrected by Chinchilla's equal allocation finding, then LLaMA validates compute-optimal principles in open-source.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2020-01-23 | `200123_Scaling_Laws_For_Neural_Language_Models.md` | Origin: power-law discovery, large model short training |
| 2 | 2022-03-29 | `220329_Training_Compute_Optimal_Large_Language_Models.md` | Correction: 1:1 equal allocation of model and data |
| 3 | 2023-02-27 | `230227_LLaMA_Open_And_Efficient_Foundation_Language_Models.md` | Validation: compute-optimal open-source reproduction |

**AF(paper)-2: vision-architecture evolution: CNN origin → benchmark → CNN revolution → efficient deepening → residual → Transformer transition → multimodal integration** (7 documents)

Progression from CNN origin (LeNet-5) through large-scale benchmark (ImageNet), deep CNN revolution (AlexNet), efficient deepening (GoogLeNet), residual learning (ResNet), Vision Transformer, to language-vision contrastive pre-training.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 1998-11-01 | `981101_Gradient_Based_Learning_Applied_To_Document_Recognition.md` | Origin: LeNet-5, CNN principles (weight sharing, subsampling, end-to-end) |
| 2 | 2014-09-01 | `140901_ImageNet_Large_Scale_Visual_Recognition_Challenge.md` | Benchmark: 1000 categories, 1.2M images, deep learning arena |
| 3 | 2012-01-01 | `120101_ImageNet_Classification_With_Deep_Convolutional_Neural_Networks.md` | Revolution: AlexNet, deep CNN + GPU training |
| 4 | 2014-09-17 | `140917_Going_Deeper_With_Convolutions.md` | Efficiency: GoogLeNet/Inception, multi-scale parallel, 5M params |
| 5 | 2015-12-10 | `151210_Deep_Residual_Learning_For_Image_Recognition.md` | Deepening: residual connections, 152-layer networks |
| 6 | 2020-10-22 | `201022_An_Image_Is_Worth_16x16_Words_Transformers_For_Image_Recognition.md` | Paradigm shift: CNN → Transformer for vision |
| 7 | 2021-02-26 | `210226_Learning_Transferable_Visual_Models_From_Natural_Language_Supervision.md` | Integration: text-image contrastive pre-training |

**AF(paper)-3: alignment-paradigm evolution: RLHF establishment → AI feedback → RL-free → failure-mode discovery** (4 documents)

Progression from RLHF establishment through AI-feedback-based alignment to RL-free direct preference, with alignment faking as empirical failure evidence.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2022-03-04 | `220304_Training_Language_Models_To_Follow_Instructions_With_Human_Feedback.md` | Origin: InstructGPT, RLHF pipeline establishment |
| 2 | 2022-12-15 | `221215_Constitutional_AI_Harmlessness_From_AI_Feedback.md` | Evolution: replace human labelers with AI feedback |
| 3 | 2023-05-29 | `230529_DPO_Direct_Preference_Optimization.md` (now in `model_training/`) | Simplification: eliminate reward model entirely |
| 4 | 2024-12-18 | `241218_Alignment_Faking_In_Large_Language_Models.md` | Failure: empirical evidence of alignment circumvention |

**AF(paper)-4: generative-model evolution: adversarial generation → diffusion-based generation** (2 documents)

Progression from adversarial generation to diffusion-based generation as a stable alternative.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2014-06-10 | `140610_Generative_Adversarial_Networks.md` | Origin: GAN, adversarial training framework |
| 2 | 2020-06-19 | `200619_Denoising_Diffusion_Probabilistic_Models.md` | Alternative: diffusion process, stable training |

**AF(paper)-5: attention-mechanism evolution: alignment attention → universal self-attention** (2 documents)

Progression from alignment-based attention in seq2seq to universal self-attention architecture.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2014-09-01 | `140901_Neural_Machine_Translation_By_Jointly_Learning_To_Align_And_Translate.md` | Origin: Bahdanau attention, alignment mechanism |
| 2 | 2017-06-12 | `170612_Attention_Is_All_You_Need.md` | Universalization: self-attention only, Transformer |

**AF(paper)-6: emergence debate: emergent-ability discovery → AGI taxonomy → archipelago-of-experts critique → institutional punctuated equilibrium** (4 documents)

Progression from discovering emergent abilities through operationalizing AGI progress to critiquing emergence as measurement artifact.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2022-06-15 | `220615_Emergent_Abilities_Of_Large_Language_Models.md` | Discovery: emergent abilities, phase transitions |
| 2 | 2023-11-04 | `231104_Levels_Of_AGI_Operationalizing_Progress.md` | Framework: 6-level AGI taxonomy |
| 3 | 2026-03-09 | `260309_Emergence_Is_Overrated_AGI_As_Archipelago_Of_Experts.md` | Critique: mirage thesis, archipelago model |
| 4 | 2026-03-15 | `260315_Punctuated_Equilibria_In_Artificial_Intelligence.md` | Meta-critique: institutional fitness manifold, non-monotonic progress |

**AF(paper)-7: reasoning-capability evolution: prompt-based CoT → search-based → process reward → test-time compute → pure RL training** (7 documents)

Progression from prompt-based chain-of-thought through search-based reasoning and process reward verification to pure RL-trained reasoning.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2022-01-28 | `220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md` | Origin: few-shot CoT prompting |
| 2 | 2022-03-21 | `220321_Self_Consistency_Improves_Chain_Of_Thought_Reasoning.md` | Robustness: sampling + majority voting |
| 3 | 2022-05-24 | `220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md` | Simplification: "Let's think step by step" |
| 4 | 2023-05-17 | `230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md` | Search: tree-structured exploration |
| 5 | 2023-05-31 | `230531_Lets_Verify_Step_By_Step.md` | Verification: process reward model, step-level supervision |
| 6 | 2024-08-06 | `240806_Scaling_LLM_Test_Time_Compute.md` | Paradigm: test-time compute > model scaling, 4x efficiency |
| 7 | 2025-01-22 | `250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md` | Training: pure RL without SFT |

**AF(paper)-8: NN theoretical foundations: limitation proof → backpropagation → universal approximation** (3 documents)

Progression from single-layer perceptron limitation proof through backpropagation to universal approximation theorem.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 1969-01-01 | `690101_Perceptrons_An_Introduction_To_Computational_Geometry.md` | Origin: XOR impossibility, single-layer limits, AI Winter trigger |
| 2 | 1986-10-09 | `861009_Learning_Representations_By_Back_Propagating_Errors.md` | Solution: backpropagation enables multi-layer learning |
| 3 | 1989-12-01 | `891201_Approximation_By_Superpositions_Of_A_Sigmoidal_Function.md` | Completion: single hidden layer can approximate any continuous function |

**AF(paper)-9: word-representation evolution: neural LM → dense vector → global integration → contextualization** (4 documents)

Progression from neural language model concept through dense vector arithmetic and global statistics integration to contextualized embeddings.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2003-01-01 | `030101_A_Neural_Probabilistic_Language_Model.md` | Origin: distributed representation, word embedding concept |
| 2 | 2013-01-16 | `130116_Efficient_Estimation_Of_Word_Representations_In_Vector_Space.md` | Scaling: Word2Vec, vector arithmetic (king-man+woman=queen) |
| 3 | 2014-10-25 | `141025_GloVe_Global_Vectors_For_Word_Representation.md` | Integration: count + prediction, analogy 75% |
| 4 | 2018-02-15 | `180215_Deep_Contextualized_Word_Representations.md` | Contextualization: ELMo, biLSTM-based contextual embeddings |

**AF(paper)-10: open-source LLM evolution: open pretraining → open chat** (2 documents)

Progression from open-source pretraining to open-source chat with RLHF.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2023-02-27 | `230227_LLaMA_Open_And_Efficient_Foundation_Language_Models.md` | Origin: open-data pretraining, 13B > GPT-3 175B (shared with AF(paper)-1) |
| 2 | 2023-07-18 | `230718_Llama_2_Open_Foundation_And_Fine_Tuned_Chat_Models.md` | Chat: RLHF + safety training, open-source chat alternative |

**AF(paper)-11: multimodal-model evolution: native multimodal → long-context extension** (2 documents)

Progression from native multimodal architecture to long-context extension with sparse MoE.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2023-12-06 | `231206_Gemini_A_Family_Of_Highly_Capable_Multimodal_Models.md` | Origin: native multimodal, MMLU 90% exceeding human expert |
| 2 | 2024-03-08 | `240308_Gemini_1_5_Unlocking_Multimodal_Understanding_Across_Millions_Of_Tokens.md` | Extension: 10M token context, sparse MoE |

**AF(paper)-12: LeCun world-model vision: JEPA blueprint → experience-based frame → A-B-M integration** (3 documents)

LeCun's evolving world model architecture from JEPA blueprint through experience-based paradigm to A-B-M unified architecture.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2022-06-27 | `220627_A_Path_Towards_Autonomous_Machine_Intelligence.md` | Origin: JEPA blueprint, hierarchical planning, configurable world model |
| 2 | 2025-04-26 | `250426_welcome_to_the_era_of_experience.md` | Extension: 4-dimension experience framework (Streams/Actions/Rewards/World Models) |
| 3 | 2026-03-16 | `260316_Why_AI_Systems_Dont_Learn_And_What_To_Do_About_It.md` | Synthesis: System A/B/M unified architecture, cognitive science foundation |

**AF(paper)-13: empirical LLM limitations: reasoning pattern-matching → hallucination inevitability** (3 documents)

Empirical demonstration of fundamental LLM limitations from reasoning to hallucination to uncertainty decomposition.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2024-10-07 | `241007_GSM_Symbolic_Understanding_Limitations_Mathematical_Reasoning_LLMs.md` | Origin: symbolic template reveals pattern matching, 65% drop from irrelevant sentence |
| 2 | 2025-09-04 | `250904_Why_Language_Models_Hallucinate.md` | Deepening: computational learning theory proof, hallucination inevitable from statistical pressure |
| 3 | 2026-03-26 | `260326_The_Anatomy_Of_Uncertainty_In_LLMs.md` | Decomposition: 3-component uncertainty anatomy (ambiguity/gaps/randomness), actionable intervention |

---

### Blog Progression Lines

#### Context/Memory — context_memory (Blogs)

**CE-1: filesystem context: adoption → quantitative comparison vs RAG** (2 documents)

Progression from adopting filesystems as a context source to a RAG vs filesystem comparative analysis.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-11-21 | `251121_Agents_Filesystems_Context_Engineering.md` | Origin: filesystem as context source |
| 2 | 2026-01-13 | `260113_Did_Filesystem_Tools_Kill_Vector_Search.md` | Synthesis: RAG vs filesystem comparative analysis |

**CE-2: establishing context engineering: strategy definition → production validation → Anthropic guide** (3 documents)

Progression where LangChain defines "context engineering" in July 2025, Manus validates it in production, and Anthropic systematizes it in an official guide.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-07-02 | `250702_Context_Engineering_LangChain.md` | Origin: 4 strategies (write/select/compress/isolate) |
| 2 | 2025-07-18 | `250718_Context_Engineering_Manus.md` | Validation: KV-cache optimization, production lessons |
| 3 | 2025-09-29 | `250929_Effective_Context_Engineering_For_AI_Agents.md` | Formalization: Anthropic official guide |

**CE-3: agent memory in practice: forgetting principle → usage guide → COALA system implementation** (3 documents)

Progression from the "forgetting" principle to practical memory usage and production memory system implementation.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-02-04 | `260204_Limit_In_The_Loop.md` | Origin: "forgetting" principle, memory maintenance |
| 2 | 2026-02-19 | `260219_How_To_Use_Memory_In_Agent_Builder.md` | Application: practical memory usage guide |
| 3 | 2026-02-22 | `260222_Agent_Builder_Memory_System.md` | Implementation: COALA-based filesystem memory |

**CE-4: RAG validity debate: re-validation → faceted design → grep empirics → architecture redefinition → quantitative comparison** (5 documents)

Progression from the RAG validity debate through empirical evidence for alternative context retrieval methods to hybrid architecture redesign and quantitative comparison.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-07-12 | `250712_Stop_Saying_RAG_Is_Dead.md` | Origin: defending RAG validity |
| 2 | 2025-08-27 | `250827_Facets_Context_Engineering.md` | Analysis: multi-faceted context retrieval approaches |
| 3 | 2025-09-11 | `250911_Why_Grep_Beat_Embeddings.md` | Empirical: why grep beat embeddings |
| 4 | 2025-09-11 | `250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md` | Synthesis: RAG architecture redesign for the agent era |
| 5 | 2026-01-13 | `260113_Did_Filesystem_Tools_Kill_Vector_Search.md` | Comparison: RAG vs filesystem quantitative benchmark (shared with CE-1) |

**CE-5: context compression/learning: compaction → token-space learning → SDK solution** (3 documents)

Progression from context compression through token-space continual learning to long-running context management.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-08-30 | `250830_Context_Engineering_Compaction.md` | Origin: context compaction strategies |
| 2 | 2025-12-11 | `251211_Continual_Learning_In_Token_Space.md` | Theory: continual learning in token space |
| 3 | 2026-01-28 | `260128_Context_Management_For_DeepAgents.md` | Application: long-running agent context management |

**CE-6: LLM data-format experiments: table comparison → nested-data comparison** (2 documents)

Progression experimentally verifying optimal formats for delivering structured data to LLMs.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-09-30 | `250930_Which_Table_Format_LLMs_Understand_Best.md` | Origin: table format comparison experiment |
| 2 | 2025-10-14 | `251014_Which_Nested_Data_Format_LLMs_Understand_Best.md` | Extension: nested data format comparison experiment |

**CE-7: agent memory architecture taxonomy: semantic vs working memory** (1 document)

Theoretical foundation distinguishing semantic memory (user personalization) from working memory (agent execution state) — pre-CE-3 anchor for memory architecture taxonomy.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-11-21 | `251121_memory_isnt_one_thing.md` | Origin: the "absence of general-purpose LLM memory" thesis, MemBench, memory taxonomy |

#### Agent Architecture (Blogs)

**AA-1: harness engineering: concept → Codex application → pluggable → long-running → benchmark empirics** (5 documents)

Progression from the emergence of the agent execution environment (harness) concept to systematization and advanced engineering.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-08-01 | `250801_Harness_Engineering.md` | Origin: harness concept definition |
| 2 | 2025-09-01 | `250901_Unlocking_The_Codex_Harness.md` | Application: Codex harness implementation |
| 3 | 2025-10-28 | `251028_Doubling_Down_On_DeepAgents.md` | Extension: DeepAgents pluggable harness |
| 4 | 2025-11-26 | `251126_Effective_Harnesses_For_Long_Running_Agents.md` | Deepening: long-running harness patterns |
| 5 | 2026-02-17 | `260217_Improving_Deep_Agents_With_Harness_Engineering.md` | Synthesis: Terminal Bench, Self-Verification |

**AA-2: multi-agent patterns: definition → benchmark → real-world → selection guide → failure analysis** (5 documents)

Progression from foundational pattern definition through benchmarking, real-world application, selection guide, to failure analysis.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2024-12-19 | `241219_Building_Effective_Agents.md` | Origin: 5 workflow pattern definitions |
| 2 | 2025-06-10 | `250610_Benchmarking_Multi_Agent_Architectures.md` | Measurement: tau-bench quantitative comparison |
| 3 | 2025-06-13 | `250613_Multi_Agent_Research_System.md` | Application: orchestrator-worker in practice |
| 4 | 2026-01-14 | `260114_Choosing_The_Right_Multi_Agent_Architecture.md` | Guide: 4-pattern selection criteria |
| 5 | 2026-02-24 | `260224_Multi_Agent_Workflows_Often_Fail.md` | Reflection: failure analysis and lessons |

**AA-3: RL agent learning: outlook → code-change-free GRPO framework** (2 documents)

RL-based autonomous agent learning -- from theoretical outlook to RL application without code rewrites.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-03-11 | `250311_Actual_LLM_Agents_Are_Coming.md` | Origin: RL-based agent learning outlook |
| 2 | 2025-12-11 | `251211_Agent_Lightning_RL_Without_Code_Rewrites.md` | Realization: RL framework without code rewrites |

**AA-4: Anthropic agent building: pattern establishment → MCP standard → Skill layer → Skill tips → connectivity stack synthesis** (5 documents)

Anthropic Applied AI team's progressive agent building guidance -- from conceptual patterns through MCP standardization to skill-based procedural memory and the unified connectivity stack synthesis.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2024-12-19 | `241219_Building_Effective_Agents.md` | Origin: 5 workflow patterns, augmented LLM, ACI principle |
| 2 | 2025-03-01 | `250301_blog_building_agents_model_context_protocol_anthropic.md` | Standard: MCP 3 interfaces (Tools/Resources/Prompts), sampling |
| 3 | 2026-03-01 | `260301_blog_equipping_agents_agent_skills_anthropic.md` | Layer: procedural memory packaging, 3-stage progressive disclosure |
| 4 | 2026-03-05 | `260305_blog_tips_for_using_agent_skills_anthropic.md` | Tips: evaluation-driven development, 500-line principle, security |
| 5 | 2026-04-19 | `260419_blog_future_of_mcp_david_soria_parra_anthropic.md` | Synthesis: 2026 connectivity stack (Skills + MCP + CLI), progressive discovery, programmatic tool calling, MCP protocol roadmap |

**AA-MCP: MCP protocol evolution: standard establishment → selection criteria → token optimization → large-scale operations → unified synthesis** (5 documents)

Cross-organization progression tracing the evolution of the Model Context Protocol itself -- from Anthropic's initial standard, through community-derived decision criteria, optimization patterns, large-scale operational lessons, to the unified roadmap. Distinct from AA-4 (Anthropic's own agent-building series) by spanning multiple authoring organizations and focusing on the protocol's trajectory rather than Anthropic's best-practice cadence.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-03-01 | `250301_blog_building_agents_model_context_protocol_anthropic.md` | Standard: 3 interfaces (Tools/Resources/Prompts), sampling, composability |
| 2 | 2026-02-03 | `260203_blog_skills_vs_mcp_tools_for_agents_llamaindex.md` | Decision: Skills vs MCP tools selection criteria (LlamaIndex) |
| 3 | 2026-02-20 | `260220_Code_Mode_MCP.md` | Optimization: API integration via Code Mode for token reduction |
| 4 | 2026-04-15 | `260415_blog_notion_token_town_mcp_tools_software_factory.md` | Operations: 100+ tools at scale, MCP vs CLI empirical lessons (Notion) |
| 5 | 2026-04-19 | `260419_blog_future_of_mcp_david_soria_parra_anthropic.md` | Synthesis: connectivity stack + protocol roadmap (stateless transport, skills over MCP, server discovery) |

**AA-5: production deployment synthesis: operational patterns from 1200 cases** (1 document)

Synthesis of production deployment lessons across context engineering, tool design, observability, and durable execution.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-12-19 | `251219_What_1200_Production_Deployments_Reveal_About_LLMOps.md` | Origin: synthesis of 1200 deployments — context engineering, tool simplification, durable execution |

**AA-6: agent identity & authorization: OAuth-based identity layer** (1 document)

Identity and authorization fabric for agents — OAuth-as-identity-fabric foundation for agent security architecture.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-01-14 | `260114_identity_for_ai_agents_auth0.md` | Origin: 4 pillars (authentication / delegation / CIBA / FGA), MCP server authorization |

#### NL2SQL (Blogs)

**NL(blog)-2: semantic-layer NL2SQL: general-purpose pipeline → domain specialization** (2 documents)

Progression where mapping business terms to DB schemas via semantic models evolves from general-purpose to domain-specialized.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2024-08-14 | `240814_Snowflake_Cortex_Analyst_Behind_The_Scenes.md` | Origin: multi-LLM pipeline, semantic model, VQR |
| 2 | 2025-12-01 | `251201_Bloomberg_PEXA_Framework.md` | Specialization: software-testing-inspired multi-agent |

**NL(blog)-3: metadata RAG + institutional knowledge: table selection → 6-layer context grounding** (2 documents)

Progression from RAG-based table selection over metadata to multi-layer context grounding integrating institutional knowledge.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2024-04-02 | `240402_Pinterest_Text2SQL.md` | Origin: OpenSearch vector search for table/query summary embedding |
| 2 | 2025-10-01 | `251001_Inside_Our_In_House_Data_Agent.md` | Extension: 6-layer context architecture + Slack/Docs institutional knowledge integration |

#### Ontology (Blogs)

**ON(blog)-1: Palantir ontology platform: concept → search/mining → OAG → OOSD/OSDK → cybernetic** (10 documents)

Palantir's ontology-first AI platform evolution from concept definition through data infrastructure to decision-centric architecture.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2023-04-14 | `230414_Ontology_Finding_Meaning_In_Data.md` | Origin: 3-layer ontology, primitives |
| 2 | 2023-11-29 | `231129_Building_With_AIP_Semantic_Search.md` | Application: semantic search |
| 3 | 2024-02-07 | `240207_Building_With_AIP_Data_Tools_RAG_OAG.md` | Infrastructure: OAG data layer |
| 4 | 2025-08-06 | `250806_Reducing_Hallucinations_With_Ontology.md` | Pattern: OAG hallucination reduction |
| 5 | 2025-11-24 | `251124_Connecting_AI_To_Decisions_With_Ontology.md` | Architecture: decision lineage |
| 6 | 2025-11-24 | `251124_Building_With_AIP_Logic_Tools_RAG_OAG.md` | Application: Logic Tools |
| 7 | 2025-11-24 | `251124_Ontology_Oriented_Software_Development.md` | Paradigm: OOSD |
| 8 | 2025-11-25 | `251125_Building_With_AIP_Ontology_SDK.md` | SDK: type-safe OSDK |
| 9 | 2025-11-26 | `251126_AIP_Enables_UNS_For_Industry_AI.md` | Extension: industrial UNS |
| 10 | 2025-12-03 | `251203_The_Cybernetic_Enterprise.md` | Vision: process-centric architecture |

**ON(blog)-2: Palantir Customer Service Engine: digital twin → action primitives** (2 documents)

Palantir CSE implementation documenting digital twin approach and action primitives.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-11-26 | `251126_Customer_Service_Engine_Pt1.md` | Origin: digital twin, 50 tools |
| 2 | 2025-11-26 | `251126_Customer_Service_Engine_Pt2.md` | Deepening: Action primitives, feedback loops |

**ON(blog)-3: Palantir Responsible AI: governance → security → explainability → T&E evaluation** (3 documents)

Cross-type progression connecting ontology governance papers with responsible AI blog series. *(All three members now live under `agent_engineering/` (2) and `agent_evaluation/` (1), not `ontology/` — retained here as a cross-category line.)*

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-01-22 | `260122_Securing_Agents_In_Production_Agentic_Runtime.md` (in `agent_engineering/`) | Security: 5-dimension runtime |
| 2 | 2026-02-01 | `260201_Thinking_Outside_The_Black_Box.md` (in `agent_engineering/`) | Explainability: CoT, Logic Debugger |
| 3 | 2026-02-01 | `260201_From_Prototype_To_Production_Responsible_AI.md` (in `agent_evaluation/`) | Evaluation: AIP Evals |

**ON(blog)-4: Foundry infrastructure architecture: backend → query → pipeline → indexing** (8 documents)

Palantir Foundry documentation covering ontology backend architecture, query compute, data pipeline scheduling, incremental processing, and object indexing. *(Now lives under `competitors/palantir/` — product-doc snapshots, not research progressions; retained here for historical reference.)*

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-01 | `competitors/palantir/260301_foundry_object_backend_architecture.md` | Origin: 6 services, V1→V2, Object Data Funnel |
| 2 | 2026-03-01 | `competitors/palantir/260301_foundry_ontology_query_compute_usage.md` | Deepening: query cost model, pruning, Spark handoff |
| 3 | 2026-03-01 | `competitors/palantir/260301_foundry_virtual_tables_architecture.md` | Infrastructure: compute pushdown, cross-source join |
| 4 | 2026-03-01 | `competitors/palantir/260301_foundry_pipeline_trigger_types.md` | Scheduling: Time/Event/Compound triggers |
| 5 | 2026-03-01 | `competitors/palantir/260301_foundry_incremental_pipelines_overview.md` | Processing: APPEND/SNAPSHOT incremental model |
| 6 | 2026-03-01 | `competitors/palantir/260301_foundry_incremental_transforms_code_patterns.md` | Implementation: @incremental() code patterns |
| 7 | 2026-03-01 | `competitors/palantir/260301_foundry_funnel_batch_pipelines.md` | Indexing: 4-stage batch pipeline, 80% threshold |
| 8 | 2026-03-01 | `competitors/palantir/260301_foundry_funnel_streaming_pipelines.md` | Indexing: 15s streaming, exactly-once/at-least-once |

**ON(blog)-5: GraphRAG in practice: definition → hands-on → efficiency → enterprise → context engineering** (7 documents)

GraphRAG practitioner progression from concept definition through implementation, efficiency optimization, enterprise deployment, to context engineering integration.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2024-08-28 | `240828_blog_graphrag_marriage_knowledge_graphs_rag_emil_eifrem.md` | Origin: GraphRAG pattern definition |
| 2 | 2024-11-01 | `241101_blog_knowledge_graphs_graphrag_techniques_genai_applications.md` | Implementation: Neo4j hands-on, FastRP |
| 3 | 2024-11-15 | `241115_GraphRAG_Improving_Global_Search_Dynamic_Community_Selection.md` | Efficiency: dynamic community, 77% token reduction |
| 4 | 2025-04-07 | `250407_blog_anchoring_enterprise_genai_knowledge_graphs_pfizer_neo4j.md` | Deployment: enterprise adoption |
| 5 | 2025-06-27 | `250627_blog_graph_intelligence_enhance_reasoning_retrieval_neo4j.md` | Analytics: graph analytics pipeline, diversity reranking |
| 6 | 2025-06-27 | `250627_blog_graphrag_optimized_context_windows_retrieval_microsoft.md` | Optimization: LazyGraphRAG, Benchmark QED |
| 7 | 2025-11-24 | `251124_neo4j_context_engineering_connecting_dots_graphs.md` | Integration: context engineering framework |

#### Production Engineering (Blogs)

**PE-1: agent observability: evaluation-convergence thesis → production monitoring** (2 documents)

Progression from observability-evaluation convergence to production monitoring in practice.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-02-22 | `260222_Agent_Observability_Powers_Evaluation.md` | Origin: observability-evaluation convergence |
| 2 | 2026-02-26 | `260226_Agent_Observability_In_Production.md` | Application: production monitoring in practice |

**PE-2: AI product improvement: real-world lessons → systematic improvement guide** (2 documents)

Progression from sharing practical lessons to systematic product improvement methodology.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-03-24 | `250324_blog_hamel_field_guide_rapidly_improving_ai_products.md` | Origin: systematic AI product improvement guide |

**PE-3: agent security: Rule of Two → red team → blue team → CoT monitoring** (4 documents)

Progression from runtime security principles through red-blue team attack/defense evaluation to reasoning process monitoring.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-10-31 | `251031_Agents_Rule_Of_Two_Practical_AI_Agent_Security.md` | Origin: Rule of Two security principle |
| 2 | 2025-11-04 | `251104_RedCodeAgent_Red_Teaming_Code_Agents.md` | Attack: red team code agent evaluation |
| 3 | 2025-11-11 | `251111_BlueCodeAgent_Blue_Teaming_CodeGen.md` | Defense: blue team code generation security |

**PE-4: vLLM serving: large-model setup → memory-leak debugging** (2 documents)

Progression from vLLM large model serving setup to production memory leak debugging.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-12-16 | `251216_vLLM_Large_Model_Inference.md` | Origin: vLLM large model serving setup |
| 2 | 2026-01-21 | `260121_Debugging_Memory_Leak_In_vLLM.md` | Diagnosis: vLLM memory leak debugging |

#### Model Training (Blogs)

**MT(blog)-JD: Jeff Dean's AI vision: Google AI history → MoE economics → radical future → NeurIPS co-design → distillation·energy** (5 documents)

A progression line where Jeff Dean's AI vision evolves over 17 months from historical retrospective to a radical future vision.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2024-09-11 | `240911_jeff_dean_decoding_gemini_google_deepmind.md` | Origin: 1-million-fold neural-network scaling, Gemini native multimodal design |
| 2 | 2025-02-12 | `250212_jeff_dean_noam_shazeer_25_years_google_pagerank_to_agi.md` | Extension: TPU evolution, modular MoE, inference scaling economics |
| 3 | 2025-05-12 | `250512_jeff_dean_coming_transformations_ai_sequoia.md` | Deepening: irregular sparsity, 10K-50K-fold inference efficiency |
| 4 | 2025-12-11 | `251211_jeff_dean_ai_biggest_opportunity_laude_neurips.md` | Concretization: TPUv7, hardware-model co-design 2.5-6 year forecast |
| 5 | 2026-02-12 | `260212_jeff_dean_ai_frontier_gemini_deep_think_distillation_latent_space.md` | Synthesis: distillation history, picojoules energy, trillion-scale token illusion |

**MT(blog)-RLI: RL agent infrastructure evolution: GPU/sandbox separation → Environment-as-a-Service** (2 documents)

Progression from physical separation of GPU and sandbox compute to commodified environment infrastructure (EaaS).

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-05-23 | `250523_Sandbox_Infrastructure_For_RL_Agents.md` | Origin: principles of GPU/sandbox separation, operating a managed sandbox (Daytona) |
| 2 | 2025-11-18 | `251118_RL_Infrastructure_Environment_As_A_Service.md` | Extension: hyperscaler data/control plane pattern, EaaS abstraction |

**MT(blog)-Composer: Cursor Composer training evolution: frontier-model announcement → construction → v2 → real-time RL → environment synthesis → 2.5 (Muon + distillation)** (7 documents)

A series where an agent builder (Cursor) trains its own coding model with RL·continued pretraining·distillation. Transferred from coding_agent — its core contribution is the model-training stack rather than the harness, so it maps directly to the model_training theme.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-10-29 | `251029_Composer_Fast_Frontier_Model_With_RL.md` | Starting point: announcement of a MoE+RL frontier coding model |
| 2 | 2026-03-26 | `260326_blog_cursor_real_time_rl_for_composer.md` | Training loop: production-feedback online RL, reward hacking, 5h deployment cycle |
| 3 | 2026-03-27 | `260327_blog_cursor_composer_2_technical_report.md` | Technical report: continued pretraining + RL + MoE, Blackwell GPU |
| 4 | 2026-05-06 | `260506_blog_cursor_bootstrapping_composer_autoinstall.md` | Environment synthesis: RL environment synthesis, self-improving flywheel |
| 5 | 2026-05-18 | `260518_blog_cursor_composer_2_5.md` | Training stack: Sharded Muon + Dual-Mesh HSDP, on-policy distillation, 25× synthetic data, Kimi K2.5 base |

#### Inference (Blogs)

**IF(blog)-DP: semiconductors·infrastructure: DeepSeek empirics → ecosystem differentiation → 3 bottlenecks → coding-assistant token economics → roofline lecture** (5 documents)

A progression line where the semiconductor·token-economics analysis of the Dylan Patel (SemiAnalysis)·Dwarkesh Podcast line evolves over 14 months from empirics → ecosystem differentiation → macro ceiling → harness-layer token economics → first-principles roofline.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-02-02 | `250202_deepseek_china_nvidia_megaclusters_lex_fridman.md` | Validation: DeepSeek MoE+MLA empirics, Jevons Paradox |
| 2 | 2025-08-14 | `250814_dylan_patel_semianalysis_chips_infra_no_priors.md` | Update: NeoCloud consolidation, AI-chip startup failures, ecosystem differentiation |
| 3 | 2026-03-13 | `260313_dylan_patel_single_biggest_bottleneck_scaling_ai_compute_dwarkesh.md` | Macro ceiling: EUV/HBM/GW limits, 2030 200GW, Blackwell vs Hopper 20× |
| 4 | 2026-04-24 | `260424_Blog_The_Coding_Assistant_Breakdown_More_Tokens_Please_SemiAnalysis.md` | Harness economics: Codex 80:1 vs Claude 100:1 I/O ratio, tokenizer +35% hidden cost |
| 5 | 2026-04-29 | `260429_blog_dwarkesh_reiner_pope_math_llm_training_serving.md` | First-principles: roofline analysis, `300 × sparsity` batch, prefill 5× decode |

**IF(blog)-IC: shift in the LLM inference-cost landscape: macro trend** (1 document)

Cross-type with paper line tracking inference cost economics — the macro cost-decline trend and the GPU price reversal.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2024-11-12 | `241112_blog_llmflation_inference_cost_going_down_fast.md` | Origin: the 4-axis mechanism of 10x annual inference-cost decline (GPU/algorithm/efficiency/competition) |

#### Inference (Papers)

**INF(paper)-KV: KV cache compression evolution: MQA → GQA → SWA+GQA → MLA → Comparative → IceCache → KV-Packet → MoE-nD → MAC-Attention** (9 documents)

Evolution of KV cache compression from single-head sharing through grouped heads, sliding window, and latent compression to a 2026 Q2 operational wave covering comparative evaluation, semantic clustering, context-independent reuse, multi-axis per-layer compression, and pre-RoPE attention reuse.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2019-11-06 | `191106_Fast_Transformer_Decoding_One_Write_Head.md` | Origin: MQA, single KV head sharing |
| 2 | 2023-05-22 | `230522_GQA_Training_Generalized_Multi_Query_Transformer.md` | Extension: grouped KV heads, MHA-quality + MQA-speed |
| 3 | 2023-10-10 | `231010_Mistral_7B.md` | Application: GQA + SWA for fixed-memory long-context |
| 4 | 2024-05-07 | `240507_DeepSeek_V2_Strong_Economical_Efficient_MoE.md` | Leap: MLA, low-rank latent compression, 93.3% KV cache reduction |
| 5 | 2026-04-06 | `260406_Comparative_Characterization_KV_Cache_Management_Strategies_LLM_Inference.md` | Comparison: vLLM (PagedAttention) vs InfiniGen vs H2O trade-off mapping |
| 6 | 2026-04-12 | `260412_IceCache_Memory_Efficient_KV_Cache_Long_Sequence_LLMs.md` | Cluster: semantic clustering + PagedAttention, 99% accuracy on 256-token budget |
| 7 | 2026-04-14 | `260414_KV_Packet_Recomputation_Free_Context_Independent_KV_Caching_LLMs.md` | Reuse: context-independent KV reuse via soft-token adapter |
| 8 | 2026-04-20 | `260420_MoE_nD_Per_Layer_Mixture_Of_Experts_Routing_Multi_Axis_KV_Cache_Compression.md` | Multi-axis: per-layer heterogeneous (eviction%, K-bits, V-bits), 14× compression |
| 9 | 2026-03-31 | `260331_MAC_Attention_Match_Amend_Complete_Fast_Accurate_Attention.md` | Reuse-via-matching: pre-RoPE L2 attention reuse, 60%+ latency reduction on 128K |

**INF(paper)-MXFP4: MXFP4 quantization accuracy: block rotation → OAS+MBS** (2 documents)

MXFP4 format-specific accuracy improvement techniques bridging the gap with NVFP4.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-11-06 | `251106_Block_Rotation_All_You_Need_MXFP4_Quantization.md` | Origin: block rotation for MXFP4 compatibility |
| 2 | 2026-01-30 | `260130_Unveiling_Potential_Quantization_MXFP4.md` | Extension: OAS + MBS, MXFP4-NVFP4 gap <1% |

**INF(paper)-Quant2: PTQ workflow (orthogonal to MXFP4): low-rank correction → ternary CPU → multi-scale dequant → HW-aware per-layer** (4 documents + 1 blog cross-type) ★new

Format-agnostic PTQ algorithms and deployment workflows beyond MXFP4 — post-training low-rank correction, multiplication-free CPU kernels, dequantization bottleneck removal, and hardware-aware per-layer precision dispatch.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-26 | `260326_GlowQ_Group_Shared_Low_Rank_Approximation_Quantized_LLMs.md` | Origin: group-shared low-rank correction over AWQ, -5.6% TTFB |
| 2 | 2026-04-22 | `260422_FairyFuse_Multiplication_Free_LLM_Inference_CPUs_Fused_Ternary_Kernels.md` | CPU: AVX-512 fused ternary, 29.6× kernel speedup |
| 3 | 2026-05-13 | `260513_Paper_Multi_Scale_Dequant_Eliminating_Dequantization_Bottleneck_Activation_Decomposition_LLM_Inference.md` | Bottleneck: activation decomposition removes dequant bottleneck |
| 4 | 2026-05-14 | `260514_Paper_SOP_Hardware_Aware_Per_Layer_Post_Training_Quantization_LLMs.md` | HW-aware: per-layer precision dispatch |

Cross-type companion: `260507_blog_nvidia_modelopt_post_training_quantization.md` — NVIDIA Modelopt 6-step PTQ workflow, vLLM `--quantization modelopt`.

**INF(paper)-1: agent LLM serving 1st wave (P/D disaggregation → KV → bandwidth → SLO)** (4 documents)

First wave of agentic inference — multi-round agent inference disaggregation through edge KV cache optimization and storage bandwidth solutions to SLO-aware resource allocation. Followed by INF(paper)-AgServ as 2nd wave covering cost/policy/workflow.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-02-16 | `260216_AMPD_Efficient_Multi_Round_Disaggregated_Serving.md` | Origin: multi-round agent inference P/D disaggregation |
| 2 | 2026-02-17 | `260217_Agent_Memory_Below_The_Prompt_Persistent_KV_Cache.md` | Extension: KV cache quantization for edge multi-agent |
| 3 | 2026-02-25 | `260225_DualPath_Breaking_Storage_Bandwidth_Bottleneck_Agentic_LLM_Inference.md` | Extension: storage bandwidth bottleneck solution |
| 4 | 2026-03-05 | `260305_SLO_Aware_PD_Disaggregated_LLM_Inference.md` | Deepening: SLO-aware optimal P/D resource allocation |

**INF(paper)-AgServ: agent serving 2nd wave (cost control → multi-turn SLM → workflow DAG)** (7 documents) ★new

Second wave of agent serving extending INF(paper)-1 — per-token early exit, compile-and-execute, self-evolving runtime, search budget control, multi-turn SLM substitution, heterogeneous goodput, graph-based workflow KV sharing.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-22 | `260322_TIDE_Token_Informed_Depth_Execution_Per_Token_Early_Exit.md` | Origin: per-token early exit, 98-99% early-exit rate |
| 2 | 2026-04-08 | `260408_Agentic_Compilation_Minimized_Inference_Cost_Web_Automation.md` | Cost: compile-and-execute, $150→$0.10 per web-agent run |
| 3 | 2026-04-08 | `260408_Autopoiesis_Self_Evolving_LLM_Serving_Runtime_Dynamics.md` | Policy: LLM-synthesized self-evolving serving policy, 34-53% gain |
| 4 | 2026-05-07 | `260507_Paper_Inference_Time_Budget_Control_LLM_Search_Agents.md` | Budget: VoI-based step-by-step budget for search agents |
| 5 | 2026-05-11 | `260511_Paper_SOMA_Efficient_Multi_turn_LLM_Serving_Small_Language_Model.md` | Multi-turn: local response manifold + SLM substitution mid-session |
| 6 | 2026-05-16 | `260516_GoodServe_High_Goodput_Agentic_LLM_Heterogeneous_Resources.md` | Heterogeneous: high-goodput agentic serving on heterogeneous GPUs |
| 7 | 2026-05-22 | `260522_Paper_GraphFlow_Graph_Based_Workflow_Management_Efficient_LLM_Agent_Serving.md` | Workflow: DAG workflow + cross-agent KV cache reuse |

**INF(paper)-Sched: LLM serving scheduling: uncertainty → admission → prefix-homogeneous → heterogeneous fleet** (6 documents) ★new

A new line that exploded to 6 papers within 6 weeks in 2026 Q1-Q2 — output-length uncertainty, admission/flow control, prefix-homogeneous RL batching, heterogeneous fleet allocation.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-22 | `260322_CALVO_Serving_Efficiency_LLM_Intense_Network_Demands.md` | Network: distributed KV cache network bandwidth bottleneck, +61.67% SLO |
| 2 | 2026-03-22 | `260322_Workload_Router_Pool_Architecture_LLM_Inference_Optimization.md` | Vision: vLLM Semantic Router 3D framework |
| 3 | 2026-04-01 | `260401_Scheduling_LLM_Inference_Uncertainty_Aware_Output_Length_Predictions.md` | Uncertainty: log-t + TIE + CVaR, 4.73× per-token latency vs FCFS |
| 4 | 2026-04-08 | `260408_Fast_Heterogeneous_Serving_Scalable_Mixed_Scale_LLM_Allocation_SLO_Constrained_Inference.md` | Fleet: Adaptive Greedy mixed-scale GPU allocation under SLO |
| 5 | 2026-04-13 | `260413_Flow_Controlled_Scheduling_LLM_Inference_Stability.md` | Stability: admission control + provable stability against KV cache overflow |
| 6 | 2026-05-07 | `260507_Paper_Requests_Of_A_Feather_Batch_Size_Prefix_Homogeneity_Feather.md` | Prefix: RL scheduler for prefix-homogeneous batching, 2-10× throughput |

**INF(paper)-Sim: Inference profiling·simulation: load-time profile → native emulation → taint-aware → observability → comprehensive sim** (5 documents) ★new

A self-serving operations-tooling line — load-time Monte Carlo profiling, vLLM-native emulation, taint-propagation-based selective profiling, model-internal observability, comprehensive multi-backend simulator. All are direct levers for operating our own vLLM.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-22 | `260422_MCAP_Deployment_Time_Layer_Profiling_Memory_Constrained_LLM_Inference.md` | Load-time: Monte Carlo activation profiling, per-layer precision dispatch, T4 1.5-1.8× decode |
| 2 | 2026-05-01 | `260501_LLM_Emu_Native_Runtime_Emulation_LLM_Inference_Profile_Driven_Sampling.md` | Emulation: serving-native vLLM emulation, profile-sampled latency, ≤5.3% error |
| 3 | 2026-05-08 | `260508_Paper_Dooly_Configuration_Agnostic_Redundancy_Aware_Profiling_LLM_Inference_Simulation.md` | Taint: taint propagation reduces profiling GPU-time by 56.4% |
| 4 | 2026-05-11 | `260511_Paper_DMI_Lib_Performant_Flexible_Model_Internal_Observability_LLM_Inference.md` | Observability: Ring² async GPU-CPU buffer, 0.4-6.8% overhead |
| 5 | 2026-05-20 | `260520_Paper_Frontier_Comprehensive_Accurate_LLM_Inference_Simulation.md` | Comprehensive: multi-backend accurate inference simulator |

**INF(paper)-Judge: LLM judge efficiency: routing → self-assess → step-verdict alignment** (3 documents) ★new

LLM-as-judge inference efficiency — predicting external judge scores from small models for selective escalation, repeated-sampling vote accuracy moment analysis, single-call confidence estimation via step-verdict alignment.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-14 | `260414_RPRA_Predicting_LLM_Judge_Efficient_Inference.md` | Origin: SLM predicts external LLM-judge scores, 55% improvement, selective escalation |
| 2 | 2026-05-05 | `260505_Two_Calls_Two_Moments_Vote_Accuracy_Curve_Repeated_LLM_Inference.md` | Analysis: latent success probability moments, 3-vote closed-form accuracy interval |
| 3 | 2026-05-11 | `260511_Paper_VERDI_Single_Call_Confidence_Estimation_Verification_Based_LLM_Judges.md` | Single-call: step-verdict alignment + claim margin, AUROC 0.66-0.91 |

**INF(paper)-2: Multi-agent KV cache: KVCOMM → LRAgent → SideQuest → KEEP → ForkKV → Transactional Attention → PolyKV → OBF** (8 documents)

Multi-tenant agent KV cache evolution — from cross-context sharing through model-driven agentic variants to multi-LoRA copy-on-write disaggregation, transactional semantics, and orthogonal backfill for latent multi-agent communication.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-10-14 | `251014_KVCOMM_Online_Cross_Context_KV_Cache_Multi_Agent.md` | Origin: cross-context KV cache sharing online |
| 2 | 2026-02-01 | `260201_LRAgent_Efficient_KV_Cache_Sharing_Multi_LoRA.md` | Multi-LoRA: KV cache sharing across LoRA adapters |
| 3 | 2026-02-26 | `260226_SideQuest_Model_Driven_KV_Cache_Management_Agentic_Reasoning.md` | Agentic variant: model-driven cache mgmt for agentic workloads |
| 4 | 2026-02-27 | `260227_KEEP.md` | Domain extension: persistent KV cache for embodied planning |
| 5 | 2026-04-07 | `260407_ForkKV_Scaling_Multi_LoRA_Agent_Serving_Copy_On_Write_Disaggregated_KV_Cache.md` | Copy-on-write: multi-LoRA disaggregated KV cache |
| 6 | 2026-04-13 | `260413_Transactional_Attention_Semantic_Sponsorship_KV_Cache_Retention.md` | Semantics: transactional attention semantics |
| 7 | 2026-04-27 | `260427_PolyKV_Shared_Asymmetrically_Compressed_KV_Cache_Pool_Multi_Agent.md` | Polymorphic: polymorphic KV management |
| 8 | 2026-04-14 | `260414_When_Less_Latent_Leads_To_Better_Relay_Information_Preserving_Compression.md` | Compression: orthogonal backfill OBF, 79.8-89.4% transmission reduction |

**INF(paper)-3: speculative-decoding acceleration evolution: SD → Medusa → EAGLE → WANSpec → ToolSpec → SpecMoE → ELMoE → SMC-SD → AHASD → SPECTRE → CATS → Interpretable-Lat** (12 documents)

Specdec progression — from base SD through self-spec, then specializations to wide-area, diffusion, edge-cloud, tool-calling, MoE, 3D-stack on-prem, importance-weighted resampling, mobile NPU, multi-tenant cluster, cascaded edge, latency modeling, and multi-hop retrieval agents. 2026 Q2 added 8 new specializations in 6 weeks.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2022-11-30 | `221130_Fast_Inference_Transformers_Speculative_Decoding.md` | Origin: SD baseline |
| 2 | 2024-01-19 | `240119_Medusa_Simple_LLM_Inference_Acceleration_Multiple_Decoding_Heads.md` | Self-spec: Medusa heads |
| 3 | 2024-01-26 | `240126_EAGLE_Speculative_Sampling_Rethinking_Feature_Uncertainty.md` | Refinement: EAGLE method |
| 4 | 2026-02-21 | `260221_WANSpec.md` | Wide-area: WAN-distributed SD |
| 5 | 2026-04-15 | `260415_ToolSpec_Accelerating_Tool_Calling_Schema_Aware_Retrieval_Augmented_Speculative_Decoding.md` | Tool calling: schema-aware FSM + retrieval-augmented drafting, 4.2× |
| 6 | 2026-04-11 | `260411_SpecMoE_Fast_Efficient_MoE_Inference_Self_Assisted_Speculative_Decoding.md` | MoE: expert-subset self-assisted draft, 4.30× throughput, no training |
| 7 | 2026-04-16 | `260416_ELMoE_3D_Hybrid_Bonding_Self_Speculative_Decoding_MoE_On_Premises.md` | 3D-stack: HW-SW co-design, on-prem MoE, 6.6× |
| 8 | 2026-04-17 | `260417_Faster_LLM_Inference_Via_Sequential_Monte_Carlo.md` | SMC: importance-weighted resampling replaces rejection, 5.2× |
| 9 | 2026-04-28 | `260428_AHASD_Asynchronous_Heterogeneous_Architecture_LLM_Adaptive_Drafting_Speculative_Decoding.md` | Mobile: NPU + LPDDR5-PIM async, entropy-aware drafting, 4.2× / 5.6× energy |
| 10 | 2026-05-04 | `260504_SPECTRE_Hybrid_Ordinary_Parallel_Speculative_Serving.md` | Multi-tenant: ordinary-parallel hybrid, remote drafter on idle GPU, 2.28× |
| 11 | 2026-05-11 | `260511_Paper_CATS_Cascaded_Adaptive_Tree_Speculation_Memory_Limited_LLM_Inference.md` | Memory-limited: cascaded adaptive tree on edge devices, 5.08× |
| 12 | 2026-05-14 | `260514_Paper_Interpretable_Latency_Model_Speculative_Decoding_LLM_Serving.md` | Theory: interpretable latency model for SD serving |

#### Physical AI (Papers)

**PA(paper)-1: VLA learning: alignment regularization → cross-embodiment → feature observation·control** (1 documents)

VLA scaling principles through cross-embodiment transfer to internal representation interpretability.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-05 | `260305_Observing_Controlling_Features_VLA_Models.md` | Deepening: VLA feature observability/controllability |

**PA(paper)-5: robot benchmark: task diversity → memory-capability evaluation** (2 documents)

Task diversity benchmarking extending to memory capability evaluation.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-04 | `260304_RoboCasa365_Large_Scale_Simulation_Generalist_Robots.md` | Origin: 365 tasks, 2500 environments |

**PA(paper)-8: VLA memory architecture: multi-scale → temporal KV memory** (1 documents)

Multi-scale embodied memory architecture to lightweight parameter-free temporal KV caching for long-horizon VLA tasks.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-04 | `260304_MEM_Multi_Scale_Embodied_Memory_VLA.md` | Origin: text long-term + video short-term dual-scale memory |

**PA(paper)-6: LLM-robot planning: affordance → replanning → code generation → domain knowledge → hierarchical VLA** (8 documents) ★core

Evolution of grounding the LLM's world knowledge into robot planning — from affordance scoring through closed-loop replanning, code generation, domain-knowledge grounding, 3D spatial reasoning, hierarchical VLA integration, to systematic benchmarking.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2022-04-04 | `220404_Do_As_I_Can_Not_As_I_Say_SayCan.md` | Origin: LLM task decomposition + affordance grounding |
| 2 | 2022-07-12 | `220712_Inner_Monologue_Embodied_Reasoning_Planning_Language_Models.md` | Extension: closed-loop replanning via environment feedback |
| 3 | 2022-09-16 | `220916_Code_As_Policies_Language_Model_Programs_Embodied_Control.md` | Shift: LLM generates executable code, not skill selection |
| 4 | 2023-05-09 | `230509_TidyBot_Personalized_Robot_Assistance_LLM.md` | Application: domain knowledge grounding via few-shot preference |
| 5 | 2023-07-12 | `230712_VoxPoser_Composable_3D_Value_Maps_Robotic_Manipulation.md` | Extension: 3D value map synthesis, zero-shot trajectory |
| 6 | 2024-11-29 | `241129_RoboMatrix_Skill_Centric_Hierarchical_Robot_Task_Planning.md` | Scale: LLM scheduler + unified VLA, 3-layer hierarchy |
| 7 | 2026-01-27 | `260127_ALRM_Agentic_LLM_Robotic_Manipulation.md` | Synthesis: ReAct loop, 10 LLM systematic benchmark |
| 8 | 2026-03-26 | `260326_SafeGuard_ASF_Agentic_Humanoid_Robot_Autonomous_Industrial_Safety.md` | Application: ReAct reasoning + tool orchestration for industrial safety on humanoid |

**PA(paper)-7: multi-robot KG planning: warehouse analysis → event replanning → PDDL → adaptive KG** (4 documents) ★core

Evolution of improving multi-robot planning accuracy by structuring domain knowledge (KG) — from warehouse-operations analysis through event-based replanning, PDDL cascade, to KG-guided adaptive planning.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-11-27 | `251127_CoMuRoS_Hierarchical_Task_Planning_Heterogeneous_Robot_Teams.md` | Origin: centralized-decentralized multi-robot, VLM event detection |
| 2 | 2026-01-16 | `260116_EmboTeam_LLM_PDDL_Behavior_Trees_Multi_Robot.md` | Formalization: LLM → PDDL → Behavior Tree cascade |
| 3 | 2026-02-04 | `260204_KGLAMP_Knowledge_Graph_Guided_Adaptive_Multi_Robot_Planning.md` | Deepening: KG as structural mediator for PDDL + adaptive replanning |
| 4 | 2026-02-25 | `260225_Hierarchical_LLM_Based_Multi_Agent_Framework_Prompt_Optimization_Multi_Robot_Task_Planning.md` | Scale: hierarchical multi-agent LLM→PDDL + TextGrad prompt optimization |

**PA(paper)-9: VLA Continual Learning: replay-based → replay-free** (2 documents)

A progression line of approaches to preventing catastrophic forgetting in VLA continual learning.

| Order | Date | File | Role | Key Benchmarks |
|-------|------|------|------|----------------|
| 1 | 2026-03-04 | `260304_VLA_Continual_Learning_Resistant_To_Forgetting.md` | Origin: Experience Replay zero forgetting | Lifelong RL VLA |
| 2 | 2026-03-12 | `260312_Simple_Recipe_VLA_Continual_Learners_RL.md` | Deepening: Seq. FT + LoRA removes the need for replay | Lifelong RL VLA |

**PA(paper)-10: World Model quality: data → real-time → executability → physics alignment → stabilization** (3 documents)

World model quality improvement from training data to real-time inference to physics alignment to rollout stability.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-09 | `260309_PlayWorld_Learning_Robot_World_Models_Autonomous_Play.md` | Origin: autonomous play data, +65% real-world success |
| 2 | 2026-03-09 | `260309_Interactive_World_Simulator_Robot_Policy_Training_Evaluation.md` | Extension: consistency model, 15 FPS, 10+ min stability |
| 3 | 2026-03-26 | `260326_Persistent_Robot_World_Models_Stabilizing_Multi_Step_Rollouts_RL.md` | Deepening: contrastive RL for autoregressive rollout stability |

**PA(paper)-11: World Model → Policy integration: imagination RL → online adaptation → offline reward** (1 documents)

Using world models as RL environments or reward signals for policy improvement.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-09 | `260309_AtomVLA_Scalable_Post_Training_Predictive_Latent_World_Models.md` | Deepening: WM as GRPO reward signal, atomic subtask decomposition |

**PA(paper)-12: VLA Reasoning/CoT: symbolic → progress-aware → recurrent → dual CoT → visual prompting** (4 documents) ★core

Explicit reasoning layer emergence within VLA models — from symbolic solving to progress-aware to recurrent to dual CoT to visual prompting.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-10 | `260310_See_Plan_Rewind_Progress_Aware_VLA_Robust_Robotic_Manipulation.md` | Extension: spatial subgoal progress tracking + rewind recovery |
| 2 | 2026-03-18 | `260318_Recurrent_Reasoning_VLMs_Long_Horizon_Task_Progress.md` | Extension: recurrent snippet-by-snippet CoT for long-horizon |
| 3 | 2026-03-23 | `260323_DualCoT_VLA_Visual_Linguistic_Chain_Of_Thought_Parallel_Reasoning.md` | Deepening: visual+linguistic dual CoT in single forward pass, 38x faster |
| 4 | 2026-03-23 | `260323_VP_VLA_Visual_Prompting_Interface_Vision_Language_Action.md` | Synthesis: System 2 planner + System 1 controller via visual prompting interface |

**PA(paper)-13: VLA Modality extension: tactile → auditory → thermal sensing** (1 documents)

Extending VLA beyond vision+language+action to new sensor modalities.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-26 | `260326_ThermoAct_Thermal_Aware_VLA_Robotic_Perception_Decision_Making.md` | Extension: thermal-aware safety-oriented VLA planning |

**PA(paper)-14: VLA lightweighting: one-step → quantization → SSM** (2 documents)

VLA inference efficiency from one-step generation to dynamic quantization to state space models to capability vector merging.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-16 | `260316_AnoleVLA_Lightweight_VLA_Deep_State_Space_Models.md` | Deepening: Mamba SSM, 467M beats pi0.5 3B, 3x faster |
| 2 | 2026-03-26 | `260326_Fast_dVLA_Accelerating_Discrete_Diffusion_VLA_Real_Time.md` | Alternative: capability vector merging, auxiliary FT cost → SFT cost |

**PA(paper)-15: LLM Multi-Robot formal verification: LTL → PDDL+safety → industrial scheduling** (4 documents)

Formal verification approaches for safe LLM-based multi-robot planning.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-02-10 | `260210_LLM_Grounded_Dynamic_Task_Planning_Hierarchical_Temporal_Logic_Human_Aware_Multi_Robot.md` | Origin: LLM→hierarchical LTL, STAP, human-aware |
| 2 | 2026-02-25 | `260225_Hierarchical_LLM_Based_Multi_Agent_Framework_Prompt_Optimization_Multi_Robot_Task_Planning.md` | Extension: hierarchical multi-agent LLM→PDDL + TextGrad (also PA-7) |
| 3 | 2026-02-27 | `260227_SafeGen_LLM_Safety_Generalization_Task_Planning_Robotic.md` | Deepening: PDDL3 safety constraints + GRPO + curriculum |
| 4 | 2026-03-03 | `260303_IMR_LLM_Industrial_Multi_Robot_Task_Planning.md` | Scale: industrial scheduling via disjunctive graph + process tree |

**PA(paper)-17: VLA security/red-teaming: SABER → backdoor → DAERT → JailWAM → HazardArena → holistic threat** (6 documents)

VLA security/red-teaming progression — adversarial robustness, backdoors, jailbreak in world models, environmental hazards, semantic DoS, and holistic threat modeling.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-03-26 | `260326_SABER_Adversarial_Robustness_VLA.md` | Origin: adversarial robustness eval for VLA |
| 2 | 2026-04-04 | `260404_From_Prompt_To_Physical_Action_Structured_Backdoor_Attacks_LLM_Robotic_Control.md` | Extension: VLA backdoor attacks |
| 4 | 2026-04-07 | `260407_JailWAM.md` | Jailbreak: jailbreak in world models |
| 5 | 2026-04-14 | `260414_HazardArena.md` | Environment: hazard arena benchmark |
| 6 | 2026-04-29 | `260429_Holistic_Threat_Modeling.md` | Synthesis: holistic threat modeling framework |

#### Simulation Infrastructure (Papers)

**SI-1: Generative simulation for HRI: quantitative design → automatic synthesis → digital cousins** (2 documents)

Generative simulation for human-robot interaction — from musculoskeletal predictive surrogate through LLM/VLM scenario synthesis to video-derived high-fidelity simulation.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-09 | `260409_Generative_Simulation_Policy_Learning_HRI.md` | Automation: LLM/VLM auto-synthesis of pHRI scenarios |
| 2 | 2026-04-17 | `260417_From_Seeing_To_Simulating_Digital_Cousins.md` | Generalization: video-to-high-fidelity simulation |

#### GPU (Papers)

**GPU-paper-1: Energy-efficient on-prem LLM inference: SHIELD → ELMoE → LUT → Voxel** (2 documents)

Brand-new line — 4 papers in 3 weeks (260408→260429) on energy/3D-stack/quantization for edge/on-prem LLM inference. Cross-type with INF(paper)-MXFP4 quantization papers.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2026-04-08 | `260408_SHIELD_Segmented_Hierarchical_Memory.md` | Origin: segmented hierarchical memory for on-prem efficient inference |
| 2 | 2026-04-16 | `260416_ELMoE_3D_Hybrid_Bonding_MoE.md` | Extension: 3D hybrid bonding for MoE inference |

#### Physical AI (Blogs)

**PA(blog)-1: VLA foundation models: RT-2 → open-source → generalist → efficiency → industrial adoption** (8 documents)

RT-2's VLA paradigm through cross-embodiment data, open-source democratization, generalist policies, System 1/2 architecture convergence, to industrial adoption. Includes founder interviews providing empirical lessons and roadmap.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2023-07-28 | `230728_RT2_Vision_Language_Into_Action.md` | Origin: VLA paradigm, VLM→action |
| 2 | 2025-02-20 | `250220_Figure_Helix_Humanoid_VLA.md` | Architecture: System 1/2, 200Hz humanoid |
| 3 | 2025-03-12 | `250312_Gemini_Robotics_Physical_World.md` | Reasoning: VLA + embodied reasoning split |
| 4 | 2025-03-18 | `250318_NVIDIA_Isaac_GR00T_N1.md` | Open: 2B open foundation model |
| 5 | 2025-03-20 | `250320_chelsea_finn_physical_intelligence_no_priors.md` | Empirical: cross-embodiment evidence, memory gap identified |
| 6 | 2025-04-22 | `250422_Pi05_Open_World_Generalization.md` | Generalization: hierarchical inference, 94% OOD |
| 7 | 2025-08-20 | `250820_Large_Behavior_Models_Atlas.md` | Adoption: Boston Dynamics, industrial VLA |
| 8 | 2025-09-12 | `250912_Sergey_Levine_Autonomous_Robots_Dwarkesh.md` | Roadmap: π0 architecture, SL→RL trajectory, data flywheel |

**PA(blog)-2: world-model platform: learning-based simulation → industrial-scale foundation** (1 documents)

From learning-based robot simulation to industrial-scale world foundation model platform.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-01-09 | `250109_NVIDIA_Cosmos_World_Foundation_Models.md` | Scale: 9,000T tokens, industrial platform |

**PA(blog)-3: NVIDIA R2D2: perception → TAMP → integrated pipeline** (1 documents)

NVIDIA R2D2 research series from perception stack to TAMP integration to full pipeline.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-11-04 | `251104_blog_nvidia_r2d2_tamp_long_horizon_manipulation.md` | Extension: VLM+TAMP 5 frameworks on perception foundation |

#### Foundations (Blogs)

**AF(blog)-1: AGI skepticism: continual learning bottleneck → march of nines** (2 documents)

Progression from identifying continual learning absence as AGI's core bottleneck to the "march of nines" framework.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-08-01 | `250801_why_i_dont_think_agi_is_right_around_corner.md` | Origin: continual learning bottleneck, lognormal timeline |
| 2 | 2025-10-17 | `251017_andrej_karpathy_summoning_ghosts_not_building_animals.md` | Deepening: cognitive core, march of nines |

**AF(blog)-2: LLM training limits: experience-based → research era → reasoning-model rebuttal → neuroscience alternative** (4 documents)

Progression from LLM paradigm critique through scaling age end to neuroscience-based alternatives.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2025-09-26 | `250926_richard_sutton_rl_llms_dead_end_dwarkesh.md` | Origin: experiential paradigm, 4-part agent model |
| 2 | 2025-11-25 | `251125_ilya_sutskever_age_of_scaling_to_age_of_research.md` | Shift: scaling age ends, value function importance |
| 3 | 2025-12-18 | `251218_lukasz_kaiser_transformer_reasoning_models_openai.md` | Rebuttal: reasoning model as fundamentally different class, RL-based self-correction |
| 4 | 2025-12-30 | `251230_adam_marblestone_ai_missing_something_fundamental_brain.md` | Alternative: Steering Subsystem, omnidirectional inference |

**AF(blog)-K: Karpathy Software paradigm: Software 2.0 declaration → Software 3.0 extension** (2 documents)

Progression from declaring the Software 2.0 paradigm shift to extending it to LLM prompt-based Software 3.0.

| Order | Date | File | Role |
|-------|------|------|------|
| 1 | 2017-11-11 | `171111_blog_software_2_0_andrej_karpathy.md` | Origin: neural network weights replace code |
| 2 | 2025-06-17 | `250617_andrej_karpathy_software_is_changing_again.md` | Extension: English prompts as Software 3.0 |

**AF(blog)-SCIENCE: AI for Science trajectory: AlphaFold paper → Nobel Lecture → 10-year retrospective (cross-type)** (3 documents)

Cross-type progression connecting AlphaFold paper to Nobel Lecture culmination and AlphaGo→AlphaFold→AlphaProof retrospective.

| Order | Date | File | Type | Role |
|-------|------|------|------|------|
| 1 | 2021-07-15 | `foundations/210715_Highly_Accurate_Protein_Structure_Prediction_With_AlphaFold.md` | Paper | Origin: Evoformer architecture, protein-folding breakthrough |
| 2 | 2024-12-08 | `foundations/241208_Demis_Hassabis_Nobel_Lecture_Protein_Structure_Prediction.md` | Blog | Culmination: Nobel Prize in Chemistry lecture, 2M+ researchers adopting |
| 3 | 2026-03-10 | `foundations/260310_blog_alphago_at_10_how_ai_innovation_paving_path_to_agi.md` | Blog | Retrospective: AlphaGo→AlphaFold→AlphaProof→AGI 10-year synthesis |

---

### Cross-type Progression Line Examples

Representative patterns of paper-blog cross-type progression lines:

**X-CE: context engineering: paper window limits ↔ blog practical strategy (Paper LLM-1 <-> Blog CE-2)**

Paper research on context window limitations leading to blog practical guides on context engineering.

| Type | File | Role |
|------|------|------|
| Paper | `251030_context_engineering.md` | Theory: systematic context engineering framework |
| Blog | `250702_Context_Engineering_LangChain.md` | Practice: 4-strategy presentation |
| Blog | `250718_Context_Engineering_Manus.md` | Validation: production application |
| Blog | `250929_Effective_Context_Engineering_For_AI_Agents.md` | Formalization: Anthropic guide |

**X-MEM: agent memory: paper architecture ↔ blog production implementation (Paper LLM-2 <-> Blog CE-3)**

Paper memory architecture research leading to blog production memory system implementation.

| Type | File | Role |
|------|------|------|
| Paper | `230401_generative_agents.md` | Theory: foundational memory architecture |
| Paper | `251121_memory_isnt_one_thing.md` | Reflection: task-specific specialization needed |
| Blog | `260204_Limit_In_The_Loop.md` | Practice: "forgetting" principle |
| Blog | `260222_Agent_Builder_Memory_System.md` | Implementation: COALA-based memory system |

**AF(cross)-1: scaling discourse: paper empirical laws ↔ blog ideological interpretation (Paper AF(paper)-1 <-> Blog)**

Paper scaling laws empirical findings leading to blog philosophical interpretation and extrapolation.

| Type | File | Role |
|------|------|------|
| Paper | `200123_Scaling_Laws_For_Neural_Language_Models.md` | Theory: power-law scaling discovery |
| Blog | `200528_blog_the_scaling_hypothesis_gwern.md` | Interpretation: scaling hypothesis philosophical framework |

**X-AA-1: harness engineering: blog concept establishment → paper formalization** (AA-1 blog + 1 paper)

Blog AA-1 harness engineering concept formalized as portable natural-language artifacts in a paper.

| Order | Date | File | Type | Role |
|-------|------|------|------|------|
| 1-5 | (AA-1 blog line) | (see AA-1) | Blog | Harness concept → Codex → pluggable → long-running → benchmark |
| 6 | 2026-03-26 | `260326_Natural_Language_Agent_Harnesses.md` | Paper | Formalization: NLAH portable artifacts, IHR runtime, formal contracts |

**KB-MAINT: derived-knowledge maintenance: incremental view upkeep → claim-level review·selective human → demand-driven gap queue (cross-type, cross-category ontology ↔ context_memory)**

A progression line that solves the synchronization of data-lake/source-of-truth ↔ derived wiki not with *full re-summarization* but with *change-set/claim-level re-verification*. It starts from DB-side materialized-view maintenance, generalizes to claim-level supervisory correction (selective human escalation), and is concretized into an enterprise operations cycle. The line's own open question, sharpened by orders 4–5, is **what announces that a repair is due** — a change-set, a broken claim closure, an agent's declaration, an attributable trajectory, or nothing at all. `260422 IMPACT-CYCLE` is also cross-listed in context_memory CE-9 (multi-agent context coordination).

| Order | Date | File | Type | Role |
|-------|------|------|------|------|
| 1 | 2026-03-04 | `ontology/260304_Publication_Maintenance_Relational_Data_Enterprise_Knowledge_Graphs.md` | Paper | Origin (data-level): incremental maintenance of a materialized RDB2RDF view, propagating only the change-set O(\|ΔR\|×\|M\|) |
| 2 | 2026-04-22 | `context_memory/260422_IMPACT_CYCLE_Contract_Based_Multi_Agent_Long_Video_Semantic_Memory.md` | Paper | Generalization (claim-level): typed claim graph + dependency-closure re-verification + authority-contract-based selective human escalation, arbitration cost 4.8x↓ |
| 3 | 2026-05-05 | `context_memory/260505_Blog_Demand_Driven_Context_Coherent_Knowledge_Bases_Through_Agent_Failure.md` | Blog | Operationalization: agent failure → gap surface → human answer → GitHub markdown curate, Context Gap Scanner batch reconciliation |
| 4 | 2026-08-10 | `context_memory/260810_Paper_TRACE_Trajectory_Attribution_For_Automated_Context_Engineering.md` | Paper | Credit assignment: mines historical trajectories to attribute failure to the specific context source, repairing with **no explicit feedback collection** — post-hoc attribution where order 3 needs a declaration |

---

## Progression Prose Writing Rules

One set of rules, for papers and blogs alike — since 2026-09-01 they carry the identical section. The prose is the paragraph directly under `## Progression`, above the generated edge list.

1. **Placement**: directly under the `## Progression` heading, above the first `- **prev**` bullet. There is exactly one `## Progression` per document; never open a second one, and never modify `## Abstract` / `## Summary` — those carry the source's own framing, so a hand-written lineage sentence spliced into them reads as source drift. All lineage goes in the `## Progression` prose. Bold lineage sentences already sitting inside an Abstract are left alone; do not add to them and do not sweep them out.
2. **Say what the bullets cannot.** The generated list already names every neighbour and its kind. Prose earns its place by giving the line its *shape* — what the dispute is, what changed hands at each step, which position had no owner until this document. Prose that re-lists the bullets is `NEEDS_REVISION`.
3. **Temporal constraint (CRITICAL)**: only reference documents published BEFORE this document's date as antecedents. A document cannot build upon work that does not yet exist. Verify dates via `build_catalog.py list`. (Successors may be named, but as what follows *from* it.)
4. **Collection constraint**: only reference documents that exist in the collection. Check via `build_catalog.py exists`.
5. **Describe the full line**: from the beginning. Specify what each prior document covered and how this one advances upon it.
6. **Reference by document title, as a markdown link**: full titles in angle-bracket quotation marks with the link and date — `[「Building Effective Agents」(241219)](241219_Building_Effective_Agents.md)`. Do NOT abbreviate titles (「BroRL」is not acceptable). Do NOT substitute author/speaker names for titles. Plain `「Title」` with no link is `NEEDS_REVISION`.
7. **No range notation**: do not use 「A」~「B」 to cover several documents. List each individually.
8. **Standalone consistency**: if the document is standalone, say so and describe its own contribution — then do NOT compare it with other documents.
9. **No peer positioning**: describe sequential advancement from predecessors, not contemporaneous convergence ("forms one of the three major axes" is incorrect).
10. **Specific advancement**: "continuing the previous discussion" is insufficient. Say what advanced and how, at each step.
11. **Terminology**: keep technical terms, component/benchmark/model names and proper nouns in standard English form.
12. **Length**: proportional to the number of documents in the line. 2-3 sentences for 2-3 predecessors; for 4+, step through them but stay concise. There is no character cap on the section — a hub with 20 neighbours is the graph working — but the prose itself is a paragraph, not an essay.
13. **Never point at a section that no longer exists** ("see Key Results below", "as the Methodology section shows"). If the fact carried the argument, state it inline; otherwise drop the clause. Re-creating the section is never the fix.

### Edge notes (what renders after the em dash)

A bullet's trailing note comes from `build_catalog.py relate --note`, so it is written **there**, not in the document. Rules:

1. **State the relation**, in the reader's terms: `"MAC-SQL splits DIN-SQL's 4 modules into 3 agents"`. One clause, ~80 char is the corpus norm.
2. **Never write tool provenance** — `prose-link materialized`, `progression_drift`, `common-neighbour`, `linkified`, `backfill`, `auto-linked`. A note like that is a tool's log to itself, not information for a reader. The renderer suppresses the known phrases; a newly-invented one goes straight onto the reading path.
3. **A benchmark chain lives here or in the prose, nowhere else.** Format when it earns a note: `Spider EX 86.6% → 87.2%`.


## Good Progression Prose Examples

### Paper Examples

#### Example 1: NL-1 progression line -- MATS paper

The lineage that used to be pushed into the Abstract now opens the `## Progression` section, above the generated bullets:

```markdown
## Progression
Where [「SQL-of-Thought」(250830)](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) ran a 6-agent pipeline on large proprietary models, MATS moves that pipeline onto a 9B SLM trained with execution-feedback RL: Spider EX 87.1% against SQL-of-Thought's 91.59% (Claude Opus 3), on a single GPU. The line's question shifts from "how many agents" to "how small a model the pipeline tolerates".

- **prev** [SQL-of-Thought](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830 — 6-agent pipeline MATS reproduces on an SLM at −4.49pp
```

#### Example 2: NL-1 progression line -- SQL-Trail paper

```markdown
## Progression
[「MATS」(251221)](251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md) established that a 9B SLM can carry the pipeline under single-turn execution-feedback RL; SQL-Trail extends that reward to multi-turn with per-step feedback from six composite rewards, lifting BIRD dev EX 64.73% → 66.7% (14B, majority@8). The open leg the line still lacks is a Spider figure comparable at the same model size.
```

#### Example 3: LLM-1 progression line -- Context Rot paper

```markdown
## Progression
[「Lost in the Middle」(230706)](../context_memory/230706_lost_in_the_middle.md) showed that information in the *middle* of a context is used worst; this paper drops the positional framing and quantifies the effect of input *length* itself across a broader task spectrum — the same degradation, attributed to a different variable.
```

#### Example 4: an edge note carrying a benchmark chain

The chain that used to be a `Key Results` row is now distributed across the edges that make it:

```bash
python3 docs/research/scripts/build_catalog.py relate nl2sql/260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL nl2sql/251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback \
  --kind predecessor --note "single-turn RLEF extended to multi-turn; BIRD dev EX 64.73% → 66.7%"
```

Note what is *not* asserted: SQL-of-Thought reports no BIRD figure, so it has no leg in the BIRD chain. Leaving the leg out is correct; inventing one to complete the chain is the failure this skill exists to prevent.

### Prose Examples

> ⚠️ Examples 6–12 predate the linking rule and show bare `「Title」` with no markdown link. They are here for the **shape of the sentence**, not the citation form — every title must be a link (`[「Title」(YYMMDD)](path.md)`, rule 6), or the prose is `NEEDS_REVISION`. They also predate the heading change; the section is `## Progression` and the generated bullets follow the paragraph.

#### Example 6: CE-1 progression line (1 predecessor) -- Filesystem -> Hybrid

```markdown
## Progression
In the context where 「Agents Filesystems Context Engineering」 presented a structural approach using the filesystem as a context source and raised the possibility of replacing vector search, this work validates the trade-offs of both RAG and filesystem agents with a quantitative benchmark.
```

#### Example 7: AA-1 progression line (4 predecessors) -- Harness engineering synthesis

```markdown
## Progression
Starting from 「Harness Engineering」's conceptual definition, passing through Codex's harness application and DeepAgents' pluggable extension, and synthesizing the progression line that 「Effective Harnesses for Long-Running Agents」 augmented with multi-session patterns, this work demonstrates a +13.7p performance gain on Terminal Bench from the harness alone.
```

#### Example 8: CE-3 progression line (2 predecessors) -- COALA memory system

```markdown
## Progression
On the foundation where 「Limit in the Loop」 presented the memory-maintenance perspective of "what to forget" and 「How to Use Memory in Agent Builder」 covered short-/long-term memory utilization strategies from the user's perspective, this work unveils a system implementation with three memory types based on the COALA framework and a filesystem-exposing architecture.
```

#### Example 9: AA-2 progression line (4 predecessors) -- Multi-agent failure analysis

```markdown
## Progression
On the accumulation passing through 「Building Effective Agents」's pattern definitions, tau-bench quantitative comparison, and orchestrator-worker real-world application, up to 「Choosing the Right Multi-Agent Architecture」's guide for choosing among four patterns, GitHub structurally analyzes the causes of repeated real-world failures based on type-safe schemas and MCP.
```

#### Foundations (Blogs)

#### Example 10: AF(blog)-SA progression line (1 predecessor) -- Intelligence Age

```markdown
## Progression
An essay in which Altman -- who in 「Planning for AGI and beyond」 presented the "gradually then suddenly" deployment philosophy and a strategy for reaching AGI within a short period -- broadens the vision one year and seven months later into the civilizational frame of the "Intelligence Age". Behind this scaling optimism lies the conviction Sutskever presented in 「Ilya Sutskever — Why next-token prediction could surpass human intelligence」 that "deep learning improves predictably with scale". While retaining 「Planning for AGI and beyond」's gradual-deployment thesis, it expands into a concrete vision of a superintelligence timeline ("a few thousand days") and personal AI teams.
```

#### Example 11: AF(blog)-K progression line (1 predecessor) -- Software 3.0

```markdown
## Progression
Karpathy -- who in 「Software 2.0」 declared a paradigm shift in which learned weights replace explicit code -- expands the paradigm again eight years later into LLM-prompt-based Software 3.0. After presenting the Software 2.0 concept and the Transformer-as-general-purpose-computer thesis to a broad audience in 「Andrej Karpathy: Tesla AI, Self-Driving, Optimus, Aliens, and AGI」, and mechanically dissecting the GPT training pipeline and prompting strategies in 「State of GPT」, in this talk he expands the frame to Software 3.0.
```
