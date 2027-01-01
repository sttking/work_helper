# Curation Reference — Classification Signals, Calibration Examples, Edge Cases

This file is **supplementary** to [SKILL.md](SKILL.md), which is the canonical source for difficulty levels, fitness criteria, and assessment matrices. This file contains:

- Section 1-2: 5×4 classification signal matrices (for tie-breaking borderline difficulty cases) + calibration examples
- Section 3: foundations calibration examples
- Section 4: Theme-keyword mapping tables (used when Theme Fit is ambiguous)
- Section 5: Known edge cases (special handling rules beyond the basic matrices)
- Section 6: Reading balance within a category

> **Reading surface (2026-09-01).** Every signal below is read from the document's `## Abstract` / `## Summary` and `## Progression` — the only two things a document holds ([docs/research/AGENTS.md](../../../docs/research/AGENTS.md) `### Document Shape`) — plus catalog fields, falling back to the `[original]` link when a signal cannot be settled from those. A signal name below (`Key Results`, `Differentiation`, `Architecture/Approach`, `Key Insights`) denotes **what to look for**, never a place it is written down.

---

## 1. Paper Difficulty — Signals and Calibration

### Classification Signals (5 × 4 Matrix)

When difficulty is ambiguous, synthesize the following structurally observable signals.

| Signal | L1 | L2 | L3 | L4 |
|--------|----|----|----|----|
| **Methodology Depth** | Applying existing techniques | Multi-agent/pipeline | RL, reward design, algorithm improvements | New learning paradigm |
| **Experimental Scale** | 1-2 benchmarks, limited comparison | 2-3 benchmarks, baseline comparison | 3+ benchmarks, ablation, statistical validation | Proposes benchmarks themselves, meta-analysis |
| **Result character** | Observational findings | Quantitative comparison, improvement metrics | Per-ablation contribution decomposition | Paradigm-level discoveries |
| **Math/Algorithm** | None or citing existing work | Flowcharts, pseudo-code | Custom functions, algorithm variants | New theorems/proofs, optimization theory |
| **Differentiation** (Progression + `related[]`) | 1-2 prior works, qualitative | 3-4, includes quantitative | 5+, systematic positioning | Paradigm-level comparison |

### Calibration Examples

#### NL2SQL

| Paper | Level | Rationale |
|-------|-------|-----------|
| `260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md` | **L3** | 6 composite rewards, modified GRPO, 2-stage SFT->RL. 3+ benchmarks (Spider/BIRD/Dr.Spider), ablation with per-reward contribution decomposition. Not L4 because: improvement on top of the existing GRPO framework, not a new paradigm |
| [`260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md`](../../../docs/research/nl2sql/260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) | **L4** | Benchmark meta-analysis itself is a new problem definition, proposes SAR-Agent automated verification system, quantifies ranking inconsistency across benchmarks via Spearman correlation. Reveals fundamental limitations of existing Spider/BIRD |
| `251016_Agentic_NL2SQL_to_Reduce_Computational_Costs.md` | **L1** | Simple loop-based agent, single model (GPT-4o-mini), no standard benchmark comparison. Focused on observational cost analysis |

#### LLM / Context

| Paper | Level | Rationale |
|-------|-------|-----------|
| `260205_Structured_Context_Engineering_File_Native_Agentic_Systems.md` | **L3** | 9,600+ experiments, 11 models x 4 formats, chi-squared statistical validation. Systematic ablation with per-format contribution decomposition. Not L4 because: experimental design is large-scale but it is an empirical study, not a new paradigm/theory |
| `231012_MemGPT_Towards_LLMs_As_Operating_Systems.md` | **L2** | OS analogy-based system design, evaluation on 2 domains (conversation/QA), includes baseline comparison. No RL, standard pipeline level |

#### Coding Agent

| Paper | Level | Rationale |
|-------|-------|-----------|
| `260218_Hybrid_Gym_Training_Coding_Agents.md` | **L3** | Synthetic task generation pipeline, 3 benchmarks (SWE-bench Verified/Lite/Full), synthetic + downstream ablation. Includes RL-based training |
| `260713_Paper_Inference_Economics_Of_Enterprise_Coding_Agents_A_Case_Study_Of_Cloud_Vs_On_Premise_LLMs.md` | **L1** | Single-deployment cost case study. Measured numbers exist, but no method, architecture or algorithm is proposed — the contribution is the observation |
| `260212_Evaluating_AGENTS_md.md` | **L2** | 2 benchmarks (SWE-bench Verified/Lite), 3-condition comparison (no/random/real AGENTS.md), evaluation study. Pipeline design level, no RL |

---

## 2. Blog Difficulty — Signals and Calibration

### Classification Signals (5 × 4 Matrix)

| Signal | L1 | L2 | L3 | L4 |
|--------|----|----|----|----|
| **Approach depth** | None | Simple flowcharts/steps | Middleware stacks, system diagrams | Formulas, algorithms, experimental design |
| **Insight character** | Analogies, worldview, philosophical | Practical tips, configuration guides | Quantitative results, system trade-offs | Ablation, baseline comparison, theoretical contribution |
| **Code/System detail** | None | Configuration snippets, CLI examples | Middleware code, API design | Algorithm implementation, model architecture |
| **Quantitative results** | None | Comparison tables at most | Benchmark scores, performance metrics | Per-condition comparison, statistical significance |
| **Topics keywords** | General (AI, LLM, team) | Tool/framework names | Architecture patterns, benchmark names | Paper-specific concepts, RL/training terms |

### Calibration Examples

#### Agent Architecture

| Post | Level | Rationale |
|------|-------|-----------|
| `250801_Harness_Engineering.md` | **L3** | Names the execution environment as the deliverable and designs it — context, constraints, feedback loops — with production-scale quantities behind it (~1M lines / ~1,500 PRs in five months). Not L4 because there is no baseline or ablation, only the shipped result |
| `241219_Building_Effective_Agents.md` | **L2** | Practical guide of 5 workflow patterns, presents per-pattern application scenarios, includes code snippets but no benchmarks |
*(No L1 example in this domain: an agent-architecture post that stays at vision/narrative with no system or code is L1, and the collection currently holds none at CORE/STAR — the level is defined here by the criterion, not by an entry.)*

#### Coding Agent

| Post | Level | Rationale |
|------|-------|-----------|
| `251211_Agent_Lightning_RL_Without_Code_Rewrites.md` | **L4** | RL training attached to an existing agent, stated in training terms — state-action-transition interface, decoupled execution/training, framework-agnostic rollout. Research conventions, not a usage guide |
| `250905_SemTools_Coding_Agents.md` | **L3** | SemTools benchmark quantitative comparison, system architecture, includes performance metrics |
| `260301_blog_equipping_agents_agent_skills_anthropic.md` | **L2** | Official mechanism guide — directory layout, YAML frontmatter, progressive disclosure. Concrete and runnable, but the unit is configuration, not system design |
*(Same here: a worldview essay with no code or architecture is L1.)*

#### Context/Memory (context_memory)

| Post | Level | Rationale |
|------|-------|-----------|
| `250718_Context_Engineering_Manus.md` | **L3** | KV-cache optimization, filesystem memory, token economics quantitative analysis, production system design |
| `250929_Effective_Context_Engineering_For_AI_Agents.md` | **L2** | Official guide, practical strategies (compression/note-taking/sub-agents), configuration-level examples |
| `250830_Context_Engineering_Compaction.md` | **L3** | 2 quantitative experiments, agent trajectory analysis, in-context learning measurement |

#### Production Engineering

| Post | Level | Rationale |
|------|-------|-----------|
| `251222_We_Removed_80_Percent_Of_Tools.md` | **L3** | 80->100% success rate, 3.5x speed improvement quantitative results, architecture redesign |
| `260728_Blog_Forward_Deployed_Engineering_101.md` | **L1** | Whether a company should hold the function at all, argued as a 2×2 of what-you-sell × who-buys. Organizational reasoning, no code or system |

---

## 3. Foundations — Calibration Examples

(Difficulty levels and Conceptual Impact criteria are in [SKILL.md](SKILL.md) Step 5.)

| Post | Level | Rationale |
|------|-------|-----------|
| Richard Sutton "LLMs are a dead end" | **L4** | Proposes a new paradigm (experiential), reinterprets the Bitter Lesson, 4-part agent model |
| Chollet "AI can't solve simple puzzles" | **L3** | skill vs intelligence distinction, ARC benchmark, System 1+2 hybrid → multi-framework comparison |
| Karpathy Tesla AI talk | **L2** | Software 2.0 concept, Transformer generality, includes concrete Tesla cases but a single viewpoint |

---

## 4. Theme-Keyword Mapping (Tie-Breaking)

When Theme Fit is ambiguous, use these representative-keyword tables to check whether a document's topics map to a theme. SKILL.md's Theme Fit rule ("if document's keywords/topics map to at least one research theme in [RESEARCH_THEMES.md](../../../docs/research/RESEARCH_THEMES.md)") is implemented via these mappings.

### Paper Themes

| # | Theme | Representative Keywords |
|---|-------|------------------------|
| 1 | NL2SQL | text-to-sql, nl2sql, schema linking, query generation, sql generation, semantic parsing, database question answering, Spider, BIRD |
| 2 | LLM | context engineering, agent memory, tool use, test-time scaling, continual learning, long context, retrieval augmented, context window |
| 3 | Foundations | AGI, paradigm shift, Bitter Lesson, scaling laws, intelligence, generalization, world model, continual learning, cognitive architecture, alignment, interpretability |

### Blog Themes

| # | Theme | Representative Keywords (search in Topics) |
|---|-------|---------------------------------------------|
| 1 | Agent Architectures & Engineering Patterns | agent, orchestration, harness, multi-agent, planning loop, tool use, execution, controller, worker, reflexive, supervision |
| 2 | Context & Memory Engineering | context engineering, memory, retrieval, RAG, filesystem, compression, context rot, KV-cache, attention, token |
| 3 | Safety, Hallucination Reduction, and Reliability | hallucination, safety, grounding, verification, uncertainty, self-checking, red team, blue team, sandboxing |
| 4 | Productionization of Agents | deployment, monitoring, observability, eval, guardrails, production, migration, infrastructure, scaling |
| 5 | Foundations | AGI, paradigm shift, Bitter Lesson, scaling laws, intelligence, generalization, world model, continual learning, cognitive architecture, alignment, interpretability |

Coding-agent keywords grant no Theme Fit: a document about a coding agent's internals is off-axis ([docs/research/AGENTS.md](../../../docs/research/AGENTS.md) *We consume coding agents*).

---

## 5. Known Edge Cases

### Legacy Foundational Papers (ReAct, Toolformer, etc.)

Foundational papers cited by 3+ papers in a progression line receive a lenient Research Rigor assessment. These papers were rigorous by the standards of their time and serve as methodological lineage anchors for the current collection.

- Examples: `ReAct`, `Toolformer`, `Voyager` — maintain KEEP or above as progression line origin papers
- Verdict: If referenced 3+ times within progression lines, treat as Rigor = Y

### Legacy Foundational Blogs (Berners-Lee Semantic Web, Google Knowledge Graph, etc.)

Foundational blog-type documents that serve as intellectual origin points for a category receive a lenient Eng. Depth assessment — the blog equivalent of the Legacy Foundational Papers rule above.

These documents defined the field's vocabulary, vision, or conceptual framework, and were not intended to contain engineering detail. Applying the Eng. Depth axis (code, architecture, benchmarks) to a 2001 Scientific American vision essay or a 2012 product launch manifesto is a category error.

**Trigger condition** (either path):

1. **Reference count**: Referenced by 3+ documents in the collection (inbound catalog `related[]` edges, i.e. `## Progression` lines — `Related Posts` no longer exists)
2. **Progression origin**: Listed as a conceptual origin point in the category's AGENTS.md `## Research Flow Summary` section

- Verdict: If triggered, treat as **Eng. Depth = Y** (for foundations: **Conceptual Impact = Y**)
- This rule applies across all categories — it is not category-specific
- Examples: `Berners-Lee Semantic Web` (ontology), `Google Knowledge Graph` (ontology), `Karpathy Unreasonable Effectiveness of RNNs` (foundations)

### Cross-Category Papers

When a single paper spans two categories, determine the category based on its **primary contribution**.

- Primary contribution: which category does the core problem the paper aims to solve belong to?
- Test domain is NOT a category determinant (e.g., even if tested on NL2SQL benchmarks, if the core contribution is RL memory, it belongs in the LLM category)

### Empirical Studies (Observational research without methodology proposals)

Studies that observe phenomena without proposing systems/algorithms must meet the following conditions for Rigor = Y:

- Large-scale data analysis with statistical validation (simple frequency counts excluded)
- System design implications derived from observational results

### NL2SQL RL Reward Variant Cluster

Paper cluster with only reward composition variations on the same GRPO-based framework:

- `Reasoning-SQL`, `Reward-SQL`, `ReEx-SQL`, `Graph-Reward-SQL`, `CSC-SQL`, `Arctic-Text2SQL-R1`, `PaVeRL-SQL`
- Incremental variants within the same progression line are **Novelty = N** → verdict is KEEP
- However, if the reward design involves a fundamental approach change (e.g., execution-free → graph matching), then Novelty = Y

### Benchmark/Evaluation Papers

Papers that evaluate existing methods without a "system" contribution:

- Systematic meta-analysis (3+ systems compared, statistical validation) yields **Rigor = Y**
- Proposing a new evaluation dimension/benchmark yields **Novelty = Y**
- Example: [Pervasive Annotation Errors (260118)](../../../docs/research/nl2sql/260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) — benchmark meta-analysis + SAR-Agent proposal → Rigor = Y, Novelty = Y → CORE

### Vendor Marketing Cluster Pattern

When a vendor (Databricks, Snowflake, etc.) publishes many posts in a batch on the same date, it is mostly conference/event marketing content. It shows the following pattern:

- Theme Fit: Partial — general data/AI talk, mismatches the concrete domain
- Eng. Depth: N — mostly industry overview/product introduction, lacking concrete technical detail
- Novelty: N — marketing-angle variations on the same product

Even within the same cluster, items that include partial technical content (e.g., ETL pipeline design detail) are split out as REVIEW, while pure marketing/overview are REMOVE candidates.

### Dan Shipper "Seeing" Series (coding_agent)

`251003`, `251010`, `251017`, `251031` — 4 posts.

- **Theme Fit**: N — LLM worldview/philosophy essays; do not directly match Core Research Themes
- **Eng. Depth**: N — No code, architecture, or quantitative results. Purely philosophical/epistemological analysis
- **Novelty**: Y — Original 6-paradigm-shift framework, the only epistemological analysis in the collection
- **Expected verdict**: **REMOVE** (N/N/Y)
- **Note**: The literary value of the series is acknowledged, but it clearly does not meet the selection criterion of "actionable engineering detail"

### jxnl Organizational Theory Posts (agent_architecture)

`240408`, `241015`, `241025`, `241029`, `250305` — 5 posts.

- **Theme Fit**: Partial — some relate to AI engineering practice, but the core is organizational management/communication
- **Eng. Depth**: N (mostly) — proposes processes/culture rather than solving technical problems
- Expected verdict range: `240408` **REVIEW** (hiring theory), `241015` **PERIPHERAL** (experiment reporting framework connects to AI evaluation), `241025`/`241029` **REVIEW** (standups/leadership), `250305` **PERIPHERAL** (includes production lessons)

### Every Non-Technical Posts (coding_agent)

`260116_OpenAI_Has_Some_Catching_Up_To_Do`, `260213_The_Two_Slice_Team` — organizational/industry observation essays.

- **Theme Fit**: Partial — covers the coding agent ecosystem but with industry observation rather than technical depth
- **Eng. Depth**: N — No code/architecture/benchmarks. Case data like "1 person wrote 143K lines of code" exists but is not engineering detail
- Expected verdict: `260116` **REVIEW**, `260213` **PERIPHERAL** (unique case data)

### Infrastructure Posts (agent_architecture)

`250909_Breaking_The_Networking_Wall_AI_Infrastructure` — GPU interconnects/optical networking.

- **Theme Fit**: Partial — AI infrastructure but not directly related to agents/LLMs
- **Eng. Depth**: Y — MOSAIC, microLED, quantitative results (68% power reduction)
- **Novelty**: Y — The only hardware infrastructure post in the collection
- Expected verdict: **MISPLACED** (N/Y/Y) — would fit an AI infrastructure category, but mismatches current themes

---

## 6. Reading balance within a category

Balance is worth noticing, but **read it off the per-document axes — difficulty (L1-L4), rigor /
eng. depth, novelty, Flywheel-Relevance — never off the paper/blog split.** Never set an expected
paper-ratio band per category and comment on deviations from it. Three reasons, in order of weight:

1. **A ratio prescribes intake for its own sake.** Its remediation can only read "too few papers →
   suggest paper topics to register" — add documents to move a number. [docs/research/AGENTS.md](../../../docs/research/AGENTS.md)
   `## Mission` puts the terminal good at *an implication the flywheel can use today*, explicitly
   **not** intake into the archive. A cosmetic number generates collection pressure against the Mission.
2. **Type is not a proxy for value.** A paper can be a thin preprint and a blog can be a production
   post-mortem with ablations; a ratio counts them as interchangeable units. The axes that measure
   what it would be standing in for already exist and work per document.
3. **A band wide enough to hold the corpus discriminates nothing.** Measured across all 10 categories
   on 2026-08-27, **zero** sat inside a plausible band — ontology ran 81.5% papers against a 5-25%
   band whose own rationale called the category practice-driven. A rule that fires on every category
   on every run carries no information, the same way `theme_fit` (N=1 of 3,883) carries none.
