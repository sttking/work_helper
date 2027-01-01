# Add Reference -- Templates & Rules

For selection criteria and the source list see [shared-reference.md](../../../docs/research/shared-reference.md); for category scope and boundaries see [RESEARCH_THEMES.md](../../../docs/research/RESEARCH_THEMES.md).

> **A document holds exactly two things: `Abstract`(paper) or `Summary`(blog), and `Progression`.** Set 2026-09-01 — canonical statement in [docs/research/AGENTS.md → "Document Shape"](../../../docs/research/AGENTS.md), skill-facing restatement in [shared-reference.md → "Document Shape"](../../../docs/research/shared-reference.md#document-shape--abstractsummary--progression-nothing-else). The templates below are that shape and nothing more. **Do not add a section that is not in them.** Everything this file used to prescribe beyond them was cut, because it reproduced what the `[original]` link already returns and did so **on the reading path**: every walk of the progression graph paid for it. `research-add` is the sole writer of new documents, so `research-add` is the one place that re-introduction can happen.

## Getting the Summary right against the source

> This replaced the `verify-source-docs` skill on 2026-09-01. That skill swept finished documents
> against their originals; once `Key Insights`/`Key Results`/`Methodology` were deleted, what it had
> left to check was **the Summary** — and a check that only ever looks at the one section `research-add` just
> wrote belongs at write time, not in a second pass a week later. Its 360KB of evidence is in git
> (`.claude/skills/verify-source-docs/`, deleted this commit); what survived the refactor whole is
> below, because every item is about prose and `## Abstract`/`## Summary` is prose.
>
> **What this costs**: nothing re-reads a document after it is written. The two things that used to
> be caught only by the sweep now have no owner — a source whose URL later dies (863 web documents,
> and the body no longer holds a fallback copy: see `scripts/check_source_urls.py`), and a document
> written before this rule existed. 754 entries are `unverified` and will stay that way.

**Distortion is the family that matters — the content is there and the shape is wrong.** It defeats
every number-presence check, which is why this is a reading checklist and not a script.

- **Direction inversion — the number is right, the relationship is backwards.** The most frequent
  failure by far. Seen: an intervention that *terminates* reasoning described as one that *inserts*
  it · a *bidirectional* effect described as a pull toward one pole · *"select the high-quality
  data"* recorded as *"select the high-scoring data"* · a "not X, but Y" sentence with X and Y
  swapped · a black-box design stance rendered as white-box.
  **The tell**: a *purpose* clause that does not follow from the *name*. Check every component
  description against the section that defines it, never against the abstract's one-liner.
- **Metric misreading** — a metric named after what it is *for* gets summarized as what it is for.
  Check what actually computes it.
- **Hedge-hardening** — the summary states flatly what the source stated tentatively. Interviews and
  talks fail this way *by default*. Conversely: check whether the abstract's adverb survives its own
  numbers.
- **A ranking word recorded as an absolute**; **two quantities sharing a number collapsed into one
  scope claim**; **a headline range spanning two configurations** rather than two conditions, with
  the good end belonging to the worse system.
- **A range recorded as "variance" when it is a monotone trend** — demotes the finding to noise.
- **A named mechanism re-explained in the vocabulary of the nearest familiar technique**, where the
  substitute contradicts the paper. Related: a deliberately simple implementation upgraded into
  plausible neural machinery; **identifier drift**, where schema and field names get normalized to
  what they "should" be.
- **A dynamic method rendered as a pipeline** — are the boxes phases, or a loop body?
- **Generic difficulty tiers (`Easy/Medium/Hard`) substituted for the paper's named splits**, hiding
  where the method actually fails.
- **A *training* method written up as a serving lever** — category right, actionability inverted.

**Reading the source**

- **Papers contradict themselves more often than expected, and talks contradict themselves
  mid-sentence.** When the source contradicts itself, **say so** rather than silently picking a side.
- **Check the benchmark's task count before reproducing any percentage.** Small-N benchmarks make
  relative framings look like large effects.
- **On vendor research blogs the quantitative content is frequently in the *figures*** — a prose-only
  read reports the post as thinner than it is.
- **The highest-value content is often in an appendix**: the cost model, the two tables where the
  method loses. It decides whether the Abstract's headline survives its own paper.
- **When a fetch contradicts the source you drafted from *wholesale*** — different benchmarks,
  different models — **the fetch is the suspect.** This inverts the usual prior.

> ⛔ **Never write a `## Source Verification` section — no skill may add one, `research-add` least of all.** A document is a digest of its source; an account of how it was checked is process state, and process state lives in `catalog.json` (`verification_status` / `verification_date`), never in the body. At intake the prohibition is absolute for a second reason: a verdict written against the same artifact the summary was drafted from attests only that the summary is self-consistent, so it reads as evidence while being none — and it displaces the real check (both audited cases of this were wrong). 2,756 such sections were removed corpus-wide on 2026-08-04. When the source could not be fully read, say so in **one `Source access` line in the header preamble** — what was reachable and what is therefore unverified — and nothing more. (It used to live in `## Overview`; that section is gone, and the preamble under the header is where the other reader-facing caveats — the ⚠️🔴✅❌ verification notes — already sit.)

---

## 1. Paper Template

```markdown
# Paper Title (verbatim from the original)

**Source** {venue} · {YYYY-MM-DD} · [original]({url}) · {authors (affiliation)}
**Difficulty** L{1..5} · **Verdict** {CORE|KEEP|...}
{optional preamble, only if warranted: ⚠️🔴✅❌ verification notes, and/or one **Source access** line}

## Abstract

{The paper's own abstract, in our words where that is clearer — what it did, how, and the headline numbers. Median in the corpus is ~1,200 char; there is no hard cap, but anything that restates the method in detail belongs in the original, not here.}

## Progression
{optional hand-written lineage prose — one paragraph placing this paper in its line}
- **prev** [Title](path.md) · YYMMDD — why it is a predecessor
- **next** [Title](path.md) · YYMMDD — why
- **rival** [Title](path.md) · YYMMDD — same problem, competing mechanism
- **peer** [A](a.md) · YYMMDD · [B](b.md) · YYMMDD
- **see also** [C](c.md) · YYMMDD
```

### Paper Writing Rules

- **English term policy**: See [Section 3 — English Term Rules](#english-term-rules). Use canonical English technical terms in their standard form; do not paraphrase or invent variants of established terminology
- **The header is two lines, in that exact order and wording** (`**Source**` then `**Difficulty**`). `build_catalog.py` and the corpus gates read them positionally; 4,005 documents hold this shape with zero violations, and a third variant is a repo-wide repair
- **`## Abstract` is the only prose about the paper's content.** It is kept — unlike the seven deleted sections — because it is short enough to actually get read on a graph walk. Do not grow it into a Methodology/Key Results substitute under an `Abstract` heading: the section names were the accident, the reproduction was the cost
- Numbers belong in the Abstract only when they are *the* headline (a benchmark score the paper is known for). Ablation tables, per-dataset breakdowns, and hyperparameters are in the original
- **No comparison table.** What `## Differentiation from Prior Work` used to say in prose is what the graph says better and machine-checkably: register the relation as a `related[]` edge with a `--note`, and it renders as one `**rival**`/`**prev**` line
- **No `Limitations` section, and no QUVI-side inference anywhere.** The old rule here warned against appending "From a QUVI perspective" to the authors' limitations because a later pass cites it back as the authors' own claim. That failure mode is now closed structurally: neither section exists

### arXiv Metadata Extraction

Extract from the arXiv abstract page (`https://arxiv.org/abs/XXXX.XXXXX`):

| Field | Extraction Location | Where it lands |
|-------|---------------------|----------------|
| Title | `<h1 class="title">` or page title | `# ` heading |
| Authors | `<div class="authors">` -- check body for affiliations | `**Source**` line, last field |
| Submission date | `<div class="dateline">` -- use the initial submission date | `**Source**` line + filename |
| Abstract | `<blockquote class="abstract">` | `## Abstract` |
| Venue | Default: `arXiv preprint`. If published at a conference, use the conference name | `**Source**` line, first field |

`Subjects` is no longer written into the document — it had no reader and no consumer; the catalog's `keywords` carry the topical index.

For non-arXiv sources (ACL Anthology, Semantic Scholar, etc.):
- Extract the same metadata from the corresponding page
- Use the actual conference/journal name for Venue

---

## 2. Blog Template

```markdown
# Blog Title (verbatim from the original)

**Source** {Author/Org} · {YYYY-MM-DD} · [original]({url}) · {author names}
**Difficulty** L{1..5} · **Verdict** {CORE|KEEP|...}
{optional preamble, only if warranted: ⚠️🔴✅❌ verification notes, and/or one **Source access** line}

## Summary
- Claim 1 (≤200 char, one clause)
- Claim 2
- Claim 3

## Progression
{optional hand-written lineage prose — one paragraph placing this post in its line}
- **prev** [Title](path.md) · YYMMDD — why
- **next** [Title](path.md) · YYMMDD — why
- **peer** [A](a.md) · YYMMDD · [B](../other_category/b.md) · YYMMDD
```

### Blog Writing Rules

- **English term policy**: See [Section 3 — English Term Rules](#english-term-rules). Use canonical English technical terms in their standard form; do not paraphrase or invent variants of established terminology
- **`## Summary` is exactly 3 bullets, ≤200 char each, flat (no sub-bullets), no bold runs.** It carries *what the piece claims* — the thesis and its two load-bearing moves. Hard bound: **600 char for the whole section.**
  - ⚠️ **Do not restore the paragraph by other means.** The old spec said "3-5 sentences" and the corpus obeyed it while doubling in length (2024 median 777 char → 2026 median 1,269, at a flat 4-5 sentences) — the growth went into em-dash appositives and parentheticals, 3.4 interruptions per sentence by 2026. A sentence count bounds punctuation, not information. So the bound is on **characters**, and a bullet that needs a parenthetical to fit is a bullet that is trying to be a section that no longer exists.
  - This section is a **capped** field, and there is no longer any `Key Insights` for the overflow to route to. "There was more worth saying" is not a reason to add — the `[original]` link is where the rest is, and that is the whole design.
- **Do not port the talk/post's mechanism, demos, or numbers into the body.** They lived in `Key Insights` and `Architecture / Approach`, both deleted. A YouTube talk's transcript is preserved verbatim in `sources/youtube/{video_id}.txt` — that is the archive; the document is the 3-claim pointer into it

### Progression Writing Rules

`## Progression` is the **only** place lineage appears in a body. It replaces both the old `### Progression` prose subsection and `## Related Posts`, which were merged on 2026-09-01 (having two of them meant the same lineage was stated twice and drifted apart). Its canonical form is the catalog's `related[]` graph (27,324 edges); the section is that graph's rendering, and 100% of resolvable edges appear here as body links.

**Shape:** optional prose paragraph first, then one bullet per kind — `**prev**` / `**next**` / `**rival**` for directional lineage (one line each, with a short note), and `**peer**` / `**see also**` folded onto a single line each. This mirrors what `scripts/build_progression.py` generates, so hand-written and generated sections stay comparable.

**Temporal constraint (CRITICAL):**
- **Only reference documents published BEFORE the current document's date** as `prev` — a document cannot build upon work that does not yet exist
- Check the catalog date field to verify chronological order before referencing any document

**Writing rules:**
1. Every reference is a **markdown link** with the full title as link text, followed by ` · YYMMDD`. Do NOT write a bare title with no link — an unlinked mention is invisible to `find_inbound_refs.py` and to link-prediction, which is exactly how registered peers sit unconnected for months
2. Do NOT abbreviate titles or substitute author/speaker names for document titles
3. Do NOT use range notation (「A」~「B」) — list each document individually
4. If the document is standalone, the section may hold only the prose line saying so. Do NOT then compare with other documents — standalone means no cross-references
5. Only reference documents that exist in the collection. Verify via `python3 docs/research/scripts/build_catalog.py exists "<title>"`, then resolve the path via `python3 docs/research/scripts/build_catalog.py search "<title>" --top 1` (use the `file` field)
6. Relative paths: same category `[Title](YYMMDD_File.md)`; cross-category `[Title](../other_category/YYMMDD_File.md)`
7. **Every bullet here must also exist as a `related[]` edge** (Step 8 of the skill). The body is the rendering; the graph is the asset. A link that lives only in prose is one `build_progression.py` run away from being lost — 78 of them had to be rescued by `scripts/materialize_prose_links.py` during the refactor
8. There is no length cap on this section, and no cap on the document because of it. A hub with 20 neighbours is the graph working; the retired "≤2,500 char" rule cut precisely the wrong thing

---

## 3. Common Rules

### English Term Rules

**Principle**: Write in clear, natural English. Use canonical technical terms and keep proper nouns, component/benchmark/model names, and catalog identifiers in their standard form (e.g. agent, orchestration, pipeline, fine-tuning, embedding, ground truth, forward pass, hallucination) — do not paraphrase or invent variants of established terminology. When in doubt, use the standard English term.

### Filename Rules

| Type | Format | Example |
|------|--------|---------|
| Paper | `YYMMDD_Paper_Title_PascalCase.md` | `260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md` |
| Blog | `YYMMDD_Blog_Title_Snake_Case.md` | `260728_Blog_Forward_Deployed_Engineering_101.md` |

- Paper date: Initial submission date of the paper (arXiv submission date or conference presentation date)
- Blog date: Blog publication date (use `YYMM01` if unclear)

### Checklist

- [ ] Was the type (paper/blog) correctly identified by URL domain?
- [ ] Is the date accurate? (Paper: arXiv submission date, Blog: publication date)
- [ ] Does the filename follow the type-specific naming rules?
- [ ] Is the category appropriate?
- [ ] Is it not a duplicate of an existing document? (`build_catalog.py exists`)
- [ ] Header: exactly two lines, `**Source**` then `**Difficulty**`, each field present?
- [ ] **Does the document contain *only* `## Abstract` (or `## Summary`) and `## Progression`?** Any other `##` heading is a defect, not an addition — grep the file before finishing
- [ ] Blog: is `## Summary` 3 bullets, ≤200 char each, ≤600 total?
- [ ] Are all `## Progression` links relative paths that resolve, and does each have a matching `related[]` edge?
- [ ] Was `build_catalog.py add` run to register the document?

