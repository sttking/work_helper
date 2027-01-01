# Curate Rubric — the verdict-determining rules

**This file is the single source for the rules that decide a verdict.** Two surfaces read it and they must never diverge:

1. [`SKILL.md`](SKILL.md) Step 5 — curation of documents **already registered** in `catalog.json`.
2. The nightly run's **pre-registration** verdicts ([`NIGHTLY_RUN.md`](../../../docs/research/NIGHTLY_RUN.md) § Verdicts), which read this file in full for every judgment and add only the bindings for a candidate not yet registered.

*Why this file exists (2026-09-01)*: these rules used to live only in `SKILL.md`, and the nightly prompt carried a hand-copied paraphrase. The copy fell behind — the paper prompt reproduced the matrix, saturation demotion and the FR cap but **none** of the Pre-filter's content-type rows, and the blog prompt carried only two of them. The `Emerging benchmark` row was among the missing ones, which is how benchmark-proposal papers with no adoption evidence kept clearing the nightly gate at CORE. A rule that is transcribed is a rule that drifts; splice, do not transcribe.

**Step numbers below (`Step 3`, `Steps 3-5`) refer to [`SKILL.md`](SKILL.md)'s workflow.** In the nightly pre-registration pass the equivalent evidence is the candidate's abstract, the `build_catalog.py search` neighbours, and the `progression_drift.py --lines` census row ([NIGHTLY_RUN § Verdicts](../../../docs/research/NIGHTLY_RUN.md#verdicts)).

---

#### Theme Fit (shared)

If the document's keywords/topics map to at least one research theme defined in [RESEARCH_THEMES.md](../../../docs/research/RESEARCH_THEMES.md), **Theme Fit = Y**.

- foundations uses the same Theme Fit logic with its own theme keywords (AGI, paradigm shift, scaling laws, etc.)
- Detailed theme-keyword mapping tables for tie-breaking: [reference.md](reference.md) Section 4

#### Research Rigor (Papers)

Meeting **at least 1** of the 7 criteria yields **Research Rigor = Y**:

**Experimental rigor (traditional):**
1. **Ablation/component analysis**: Isolating and validating per-component contributions
2. **Statistical validation**: Multiple runs, confidence intervals, statistical significance tests (t-test, chi-squared, etc.)
3. **Benchmark breadth**: Results reported on 2+ standard benchmarks
4. **Reproducibility**: Code release, training details (hyperparameters, data scale, training time)
5. **Baseline comparison**: Quantitative comparison against 3+ contemporary baselines

**Methodological/practical rigor:**
6. **Methodological detail**: Novel algorithm/pipeline/system described with sufficient technical depth (architecture, pseudo-code, data flow) that another researcher could reproduce it
7. **Quantitative analysis**: Concrete numerical results on measurable dimensions (cost, speed, scale, token usage, coverage, data volume) even outside standard benchmarks

**Caution**: A single benchmark + single baseline comparison alone is Rigor = N. Merely showing "our method is better" is not rigor.

#### Eng. Depth (Blogs)

Meeting **at least 1** of the 5 criteria yields **Eng. Depth = Y**:

1. **Code**: Code snippets, pseudo-code, configuration file examples
2. **Architecture**: System diagrams, component relationships, data flow
3. **System design**: Middleware stacks, API design, pipeline structure
4. **Quantitative results**: Benchmark scores, performance metrics, A/B test results
5. **Production lessons**: Specific technical problems and solutions from actual deployment experience

**Caution**: Generalities like "AI improves productivity" do not count as production lessons. There must be specific technical problems (timeout, token overflow, sandbox escape, etc.) and their solutions.

#### Novelty (shared, both types)

Meeting **at least 1** of the 3 criteria yields **Novelty = Y**:

1. **Methodological/data novelty**: Proposes a new algorithm/architecture (papers) or presents own experiments/internal metrics/proprietary benchmarks (blogs)
2. **Problem novelty**: Defines a new problem, evaluation dimension, or benchmark
3. **Perspective novelty**: Fundamentally different approach (e.g., rule-based → RL, single → multi-agent) or a viewpoint absent from other documents in the collection

**Progression-relative judgment (shared by papers and blogs)**: Novelty is Y only if there is a **claim-level delta** against the predecessor documents identified in Step 3's Progression evidence.

- **claim-level delta** = a new claim, new argument, new data/experiment, new method, new prediction, or change of stance. **What is NOT a delta** = a new metaphor, audience-tailored repackaging (investor/beginner versions), or systematization·simplification·refinement of an existing claim. Phenotype novelty is not perspective novelty
- Incremental variants within the same progression line (e.g., only changing GRPO reward composition) are **Novelty = N**
- If the document's own `## Progression` section describes it as a "repackaging/simplification/refinement" of a predecessor, the default is N (see Step 3)

**Saturation demotion — matrix post-processing (shared by papers and blogs)**: even when there is a delta so Novelty=Y, distinguish whether that delta is a *natural extension of a dense progression line (incremental)* or *opens a new line or bends its direction*. If the neighbors read in Steps 3-5 are already dense and the delta is a natural extension, **demote the matrix result two steps down `VERDICT_ORDER`** — `CORE → PERIPHERAL`, `KEEP → REVIEW`, with a **floor at REVIEW** (never step into `MISPLACED`/`REMOVE`, which are category verdicts, not quality steps). Do not demote an early document on a sparse line, or a bridge/synthesis that connects multiple lines. (Background: evaluating Novelty in isolation produces an inflation where CORE becomes the default — the 9th incremental document on the same line and the 2nd document that opens a new line add different value to the collection.)


**Caution (blogs)**: For series posts from the same source, individually verify whether each has a unique perspective. Marketing perspective variations of the same product/service are Novelty = N. **The same applies to interview/lecture series from the same speaker/organization** — even if the nth installment speaks with a new frame, it is N without a claim-level delta (e.g., the same CEO's 3rd dialogue repackaging the same thesis with a new metaphor). Secondary compilations (news roundups, weekly roundups, reading lists) are Novelty = N if the original sources are already in the collection or can be added — merely "bundling several sources into one article" is not perspective novelty.

#### Flywheel-Relevance (shared, both types) — gate directly tied to the Mission

*Independently* of research merit (Rigor·Novelty), assess whether this material serves **the flywheel we are building** (product QUVI + organization agent-native-company; [docs/research/AGENTS.md](../../../docs/research/AGENTS.md) `## Mission`). Since the terminal good is "an implication for the flywheel" and not "a high-research-merit archive" (Mission), high rigor·novelty still has low preservation value if it does not touch the flywheel.

**The set of live questions is a growing frontier, not a closed list** — so "matches nothing we already hold" is not by itself evidence of irrelevance. The seed of a *new* question is by definition a non-member of what is written down, so membership-only filtering (conditions 1·2) would cut it first. Condition 4 covers that generative case; condition 3 covers the future-bucket categories.

**FR = Y** — meeting **any one** of the following:
1. **Touches a live open question** — bears on something a [`thinking` issue](https://github.com/daquv-core/q-platform/issues?q=is%3Aissue+is%3Aopen+label%3Athinking) leaves open: its *what is still undecided* / *falsifier* / *watch* sections, product or organization. The issues are the questions' only home, so the mapping is issue-and-section (`#12390 §6`).
2. **Component/operations mapping** — maps directly to a product component — a spec in `docs/spec/` (read the spec itself — never a hand-kept paraphrase of it, which is just a second product surface going stale) — or to how the company runs its own agents. ⚠️ When a rationale cites the product, cite the spec **by repo-relative path** (`docs/spec/code_mapping.md`), **never by line number** — a spec is rewritten as the product changes, so a line number drifts silently while still reading plausibly (see [SKILLS_OVERVIEW.md](../../../docs/research/SKILLS_OVERVIEW.md) → Cross-Document Reference Convention).
3. **horizon/seed (exempt)** — `foundations`, or an explicit future-bet. A paradigm shift has no component to map to, by definition, so its flywheel bearing cannot yet be written down at all; preserve it even if inert now. `foundations` is the only category that gets this.
4. **New frontier seed (generative)** — touches no note and no component, but points to a **concrete decision/capability** the flywheel (product QUVI · the organization) will soon face, such that **the question can be codified in one line.** That one line (= *candidate question*, `Q?: …` format) is **mandatorily recorded** in the rationale — this codification obligation is the discriminator that prevents gate collapse (every high-rigor material passing as "relevant someday"). If you cannot write it (a vague "relevant someday"), condition 4 is not met → FR=N. (Unlike the condition-3 horizon exemption, this is a speculative candidate outside the horizon bucket, so the cap below is set more conservatively at ceiling=KEEP.)

**FR = N** — touches none of **1–4** above (cannot even write a candidate question): has research merit but is flywheel-inert.

**Judgment basis** (rewritten 2026-09-01 — the old basis was a per-document product-relevance section plus a catalog field derived from it; both are gone as evidence. The *judgment* is unchanged — it just has to be made from the material rather than read off a prose restatement):
- *Already-registered documents* — read the `## Abstract` / `## Summary` and `## Progression`, plus the existing Tier 3 row, against the open sections of the `thinking` issues and the product's components (`docs/spec/`). If nothing there touches *any note or component* and you cannot write a candidate question, it is an **FR=N candidate**.
- *daily unregistered candidate* — compare the abstract + curate rationale against the same two surfaces.

⚠️ **The result of this gate goes to catalog Tier 3 and to the report — never into the document.** QUVI relevance is a *criterion, not a section* ([shared-reference.md](../../../docs/research/shared-reference.md#document-shape--abstractsummary--progression-nothing-else)). Writing the mapping into the body puts a copy of a fast-moving product inside every document, and every product change makes all of them wrong at once.

⭐ **FR is a cap, never a credit.** `FR=Y` — by *any* condition, exemption included — means only "no demotion applies." It is never evidence for a verdict and never substitutes for Rigor/Depth/CI or Novelty. **A horizon-exempt doc still earns its tier from the 3 axes alone**; if those are weak, the verdict is weak. Reaching a high verdict *because* the cap did not fire is the inflation this gate exists to prevent.

**FR=N Cap (matrix post-processing, shared by papers and blogs)**: even if the 3-axis matrix result is CORE/KEEP/PERIPHERAL, **if FR=N then verdict ceiling = REVIEW** (a prune candidate; a human decides rm). Exceptions:
- **Horizon-exempt** (condition 3): cap does not apply — but see the ⭐ rule above; the exemption keeps the doc *in the net*, it does not raise it.
- **Candidate-question seed** (condition 4): cap does not apply, but **ceiling = KEEP** (no CORE). Attach a `candidate-Q` tag + the one-line proposed question in the rationale.
- **⭐ STAR is unaffected** — the cap applies to the computed `curate_verdict`, never to the tier.
- Core categories such as nl2sql are almost entirely FR=Y, so this rarely triggers.

(This gate prevents Theme=Y·Rigor=Y·Novelty=Y-but-flywheel-inert material from eating CORE — the Mission's "high research merit but inert to the flywheel falls short of the goal".)

#### Pre-filter: Content Type Demotion (shared by papers and blogs)

Before the 3-axis evaluation, first check the content type. The types below have their verdict ceiling restricted regardless of Theme Fit.

| Content Type | Detection Criteria | Verdict Ceiling | Notes |
|--------------|----------|-----------------|------|
| **News roundup / weekly roundup** | Secondary compilation of multiple sources, "this week's trends", AINews, etc. | **REVIEW** | Remove if the primary sources are already present or can be added |
| **Reading list / meta-curation** | Main content is a listing of other documents | **REVIEW** | Remove if the recommended items are individually registered |
| **Survey / review paper** | A secondary synthesis of a field's existing work — taxonomy, literature review, "a survey of X" — whose own contribution is the organizing, not a method or a measurement | **REVIEW** | **One exception, and it is narrow**: a survey that *is* a benchmark/meta-analysis defining a new problem or evaluation dimension is judged on the matrix with no ceiling (calibration case: [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards (260118)](../../../docs/research/nl2sql/260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) — audits two benchmarks' annotations, measures the rank-correlation collapse, and proposes the SAR-Agent/SAPAR correction pipeline, so Rigor=Y·Novelty=Y stands). Organizing other people's results well is not that exception |
| **Superseded version announcement** | A newer version of the same product/framework exists in the research corpus | **REVIEW** | Remove if the newer version subsumes the earlier content |
| **Same speaker/organization thesis repetition** | The nth installment of an interview/lecture from the same speaker/org, with only repackaging (new metaphor·audience variation·systematization) and no claim-level delta versus a predecessor in the collection | **KEEP** | The delta judgment follows Progression evidence (Step 3). The cap reason is the absence of a delta, not the installment itself — do not grant the whole document Novelty=Y on the basis of new claims in one or two sections |
| **Emerging benchmark (adoption unconfirmed)** | A benchmark-proposal paper but with no evidence of external adoption (citations <10, no leaderboard, not used in industry) — **a task set**: its contribution is the collected problems and the scores they produce | **REVIEW** | Established benchmarks at the level of Spider/SWE-bench do not apply. **nl2sql exempt** — we are the frontier there, so we meet a benchmark before its adoption evidence exists. **The instrument carve-out**: when the contribution is the *measuring instrument* rather than the task set — an oracle construction, a scoring protocol, a judge-reliability result, an admission gate, or a newly isolated evaluation dimension — the ceiling does not apply, because that is transferable to what we measure and does not wait on anyone else adopting the task set. Adoption is the right test for a task set (a benchmark nobody runs measures nothing) and the wrong one for a protocol (a scoring rule you can point at your own gold set works on first read). Ask **"could we run this against `SqlTest` or a QuviBot catalog edit tomorrow?"** — yes means instrument, no means task set. Dressing a task set in a metric name does not qualify |
| **Vendor product marketing** | Feature listing without technical insight, focused on pricing/GTM | **REVIEW** | Salvageable via Eng. Depth if there are production lessons |

If the pre-filter applies, the verdict is capped at or below the ceiling regardless of the 3-axis evaluation result. **nl2sql is exempt from the `Emerging benchmark` row only**; every other row applies to it as elsewhere.

**⭐ STAR sits above the Pre-filter, not inside it**: the ceiling rules constrain the verdict you compute (stored as `curate_verdict`) — they cannot touch the tier. A STAR entry stays STAR even when the 3-axis·pre-filter result is REMOVE/REVIEW/MISPLACED, and the report shows `⭐ STAR · curate:X` rather than a removal (see the Core principle at the top).

#### Assessment Matrix

**One matrix, every type and category.** The middle axis is named per type — **Rigor** (papers), **Eng. Depth** (blogs), **Conceptual Impact** (foundations, defined under Category-specific Exceptions below) — but the eight rows keep the same shape everywhere. Even with Theme = Y, if the middle axis and Novelty are both N the base verdict is REVIEW: theme fit alone is insufficient for preservation.

| Theme | Middle axis | Novel | Verdict | Recommended Action |
|-------|-------------|-------|---------|-------------------|
| Y | Y | Y | **CORE** | Keep — core item |
| Y | Y | N | **KEEP** | Keep — review for overlap with related items |
| Y | N | Y | **KEEP** | Keep — unique contribution, middle axis noted for reference |
| Y | N | N | **REVIEW** | Removal candidate — on-theme but lacks both depth and novelty |
| N | Y | Y | **MISPLACED** | Reclassification candidate — auto-relocate attempted in Step 5.5 |
| N | Y | N | **REMOVE** | Recommend removal — theme mismatch, no differentiation |
| N | N | Y | **REMOVE** | Recommend removal — theme mismatch |
| N | N | N | **REMOVE** | Recommend removal — fails all criteria |

**Variants — exactly one cell ever moves, and only for blogs.** Papers read the base matrix in every category, with no exceptions.

| Scope | `Y·N·Y` | `Y·N·N` | Why the cell moves |
|-------|---------|---------|--------------------|
| **Blogs** — every category, nl2sql included | **PERIPHERAL** | REVIEW *(base)* | unique but thin: keep, flagged to deepen rather than filed as a core post |
| **Blogs in `foundations`** | **PERIPHERAL** | REVIEW *(base)* | reads the blog row above unchanged; only the middle axis is renamed to Conceptual Impact |

**REVIEW is a verdict to actually issue, not a theoretical row** — the catalog once held zero REVIEW entries while 30 `Y·N·N` papers sat at KEEP.

**No nl2sql variant on this matrix at all** (blogs joined papers 2026-08-30). Being frontier there raises the bar for what counts as informative, it does not lower it; nl2sql's only remaining exemption is the pre-filter's `Emerging benchmark` row.

#### Category-specific Exceptions

**foundations** — Uses **Conceptual Impact** instead of Research Rigor / Eng. Depth.

Meeting **at least 1** of the 5 criteria yields **Conceptual Impact = Y**:

1. **Paradigm critique**: pointing out fundamental limits of the current paradigm (LLM, scaling, etc.) with concrete arguments
2. **Alternative architecture vision**: concretely proposing a next-generation architecture or learning paradigm (JEPA, experiential learning, etc.)
3. **Falsifiable prediction**: offering a verifiable, concrete prediction (AGI timeline, capability threshold, etc.)
4. **Cross-domain synthesis**: connecting insights from other fields such as neuroscience·cognitive science·physics to AI
5. **Meta-research insight**: a deep critique of or proposal about the research methodology itself

**Every criterion requires a mechanism, not a stance.** For each criterion you mark Y, you must be able to name *the argument that carries it* in one clause. If the best you can write is a position — "AI will be transformative", "X will lead", "it arrives in N years" — that criterion is **N**. Generic optimism/pessimism is always N.

Three decisive tests, in order:
1. **Falsifiable prediction (crit. 3) needs a bar, not a date.** A stated threshold or measurable condition passes ("50/50 on *minimal AGI* by 2028", where minimal AGI is defined); a bare timeline does not ("AI will exceed the sum of human intelligence in ~5 years" — no definition, no failure condition → N).
2. **A claim the archive already covers better does not carry a criterion.** If this doc *asserts* what an existing doc *demonstrates with data*, cite the stronger source and mark N. Being contradicted in-archive is decisive: N.
3. **An interested party's assertion about their own field is a stance.** Vendor/founder/lab claims need a mechanism or a number, not standing.

⚠️ **Do not pass a doc on its least-defended claims.** If CI=Y rests only on remarks that fail tests 1–3 while the doc's dominant register is opinion, the honest verdict is **N**.

foundations **papers** read the base matrix with the middle axis as Conceptual Impact; foundations **blogs** read the blogs row of the variants table above. Neither needs a matrix of its own — the only thing foundations changes is what the middle axis *means*, which is the five criteria just listed.

