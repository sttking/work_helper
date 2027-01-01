# Shared Reference — Mission, Categories, Criteria, Sources, Templates

Shared reference data for 3 skills (`research-add`, `research-curate`, `research-progression`) and the nightly discovery scan ([scripts/discovery.md](scripts/discovery.md)).

## Mission

Canonical in [AGENTS.md § Mission](AGENTS.md#mission--what-this-research-is-for) — the flywheel, and the terminal good the Flywheel-Relevance gate is measured against. It is not restated here: the gate in [`research-curate/rubric.md`](../../.claude/skills/research-curate/rubric.md) cites that section directly, so a second wording of the mission would be a second thing to keep true.

## Category Structure

The seven categories, what each is for, and every scope / out-of-scope / boundary rule: [RESEARCH_THEMES.md](RESEARCH_THEMES.md). That file is the single source — placement rules are written there and nowhere else, so this one links rather than summarises.

Each category's `AGENTS.md` manages the list of papers + blog posts for that category.

## Paper Selection Criteria

### Include
- Papers presenting concrete methodologies, architectures, or algorithms
- Papers with empirical benchmark results or ablation studies
- Papers addressing improvements in reliability, accuracy, or efficiency
- State-of-the-art research across the seven categories

### Exclude
- Survey/review papers — ceiling and its one exception: [`research-curate/rubric.md`](../../.claude/skills/research-curate/rubric.md) Pre-filter, `Survey / review paper`
- Papers that merely apply existing models without technical contribution
- Papers that are not reproducible or have unclear methodology
- Introductory-level materials, marketing white papers

## Blog Post Selection Criteria

### Include
- **Actionable engineering details** (concrete techniques, not high-level philosophy)
- Posts with code snippets, architecture diagrams, or system component descriptions
- Empirical results or production lessons learned
- Content related to reliability, accuracy, or hallucination reduction

### Include (additional)
- Agent workflow, hands-on context-engineering techniques
- Real lessons from production, experiments, and large-scale deployment

### Exclude
- Pure marketing content
- Product announcements with no technical depth
- Introductory LLM overviews
- Non-technical opinion pieces
- Agent tutorials carrying no new insight
- **Point-in-time capability critiques**: pieces whose core claim is "today's coding agent / AI agent can't do X". A present-day limitation is a temporary observation that becomes meaningless once models and tools improve. We do not collect pieces that argue only from current capability gaps without structural or architectural insight

## Templates and Filename Rules

For the full Paper/Blog templates, filename conventions, and English term rules, see [research-add/reference.md](../../.claude/skills/research-add/reference.md). The `research-add` skill is the sole writer of new documents — other skills consume these conventions read-only.

### Document Shape — `Abstract`/`Summary` + `Progression`, nothing else

**A document holds exactly two things.** Header (2 lines) + `## Abstract` (paper) or `## Summary` (blog) + `## Progression`. **This is the canonical statement of the contract** (set 2026-09-01); skills cite it here, not the unit's AGENTS.md.

```
# {Title}

**Source** {venue} · {date} · [original]({url}) · {authors}
**Difficulty** {L1..L5} · **Verdict** {CORE|KEEP|...}
{verification notes (⚠️🔴✅❌), if any, go here — right under the header, above the first `##`}

## Abstract   ← paper
## Summary    ← blog (3 bullets, ≤200 char each, ≤600 total)

## Progression
```

**Generate no other section.** A document is a digest plus its lineage; anything else reproduces what the `[original]` link already returns. The cost is not bytes but bytes on the reading path, paid on every walk of the progression graph — removing it on 2026-09-01 took the corpus from 53.98M to 12.66M chars (−76%). `scripts/check_doc_budget.py` enforces the shape and holds the list of headings that must not come back.

**QUVI relevance is a criterion, not a section.** A document does not describe the product — that surface moves faster than any per-document copy of it can follow. Relevance is judged once, at curation, and recorded as `theme_fit` + `verdict` in catalog Tier 3.

Consequences for skills:
- The product-stale surface is **the product's own documents** (`README.md`, `docs/spec/`, `docs/adr/`), read in place. A citation of them is a repo-relative path (`scripts/check_product_refs.py`) and is made by the unit's rules files, the competitor reads and the `thinking` issues — not by documents, which do not cite the product.
- **No character cap on a document.** The old "≤2,500 char" line is retired: what pushes a document past it is `Progression` length, and a hub with 20 neighbours is the graph working. Distribution to hold: median 2,973 / p90 4,504.
- `## Progression` is the sole place lineage appears in a body. `catalog.json` `related[]` is canonical and `## Progression` renders it; 100% of resolvable edges appear as body links, so a tool that touches prose must promote the links it carries into the graph first.
- Sources a URL does not give back are cached in [`sources/`](sources/README.md) — the criterion is "does the URL return the content", and only YouTube fails it.

## Major Blog Sources

Anthropic Engineering, OpenAI Engineering, Google AI Developer Blog, Manus, LangChain Blog, LlamaIndex Blog, Spotify R&D, Cursor, Cognition (Devin), Weaviate, GitHub Blog, Vercel, Cloudflare, Replit, Snowflake, Bloomberg, Palantir, Addy Osmani and other individuals.

For the full blog scan list with URLs, see [scripts/discovery.md](scripts/discovery.md) Step B-2.
