# Nightly Discovery Procedure

The nightly run ([NIGHTLY_RUN.md](../NIGHTLY_RUN.md) § Discovery) executes this file as written, and that section fixes the two files it leaves. It is not a skill and nobody runs it by hand — `daily-news` is the morning entry point.

Discovers new papers via arXiv API + OpenAlex and new posts via major tech blog index scans, then surfaces candidates not yet registered.

2-phase scan:
- **Phase A**: Paper sources (arXiv API + OpenAlex)
- **Phase B**: Blog index scan (every source in the Step B-2 table)

For the selection criteria, source list and templates, see [shared-reference.md](../shared-reference.md).
For what each category admits and excludes — scope, boundaries, keywords, arXiv categories, benchmarks, research groups — see [RESEARCH_THEMES.md](../RESEARCH_THEMES.md), the single source for placement.

---

## Phase A: Paper Scan

### Step A-1: Collect Already-Registered arXiv IDs

Extract all registered arXiv IDs from `catalog.json` (single source of truth):
```bash
python3 docs/research/scripts/build_catalog.py list --type paper 2>/dev/null \
  | python3 -c "import json,sys; [print(e.get('url','')) for e in json.load(sys.stdin) if e.get('url')]" \
  | grep -oh 'arxiv.org/abs/[0-9.]*' \
  | sort -u
```

> Catalog is canonical. Do **not** fall back to `.md` grep — a body can quote a URL it does not *own* (an `## Abstract` or `## Progression` line naming a work nobody registered), so grep reports it as registered, and grep masks catalog sync bugs either way. If catalog drifts, fix it via `python3 docs/research/scripts/build_catalog.py rebuild` (or `check`), not here. *(The old wording named `Related Posts` as the false-positive source; that section was deleted corpus-wide on 2026-09-01, the hazard was not.)*

### Step A-2: arXiv API Queries (Parallel)

Execute the per-category arXiv API queries below via `WebFetch`.
**Run all categories in parallel for speed.**

#### NL2SQL
```
https://export.arxiv.org/api/query?search_query=(cat:cs.DB+OR+cat:cs.AI+OR+cat:cs.CL)+AND+(ti:text-to-sql+OR+ti:nl2sql+OR+ti:sql+AND+ti:generation+OR+ti:natural+AND+ti:language+AND+ti:sql)&sortBy=submittedDate&sortOrder=descending&max_results=20
```

#### DBA Agent (→ dba_agent)
```
https://export.arxiv.org/api/query?search_query=(cat:cs.DB+OR+cat:cs.AI+OR+cat:cs.LG)+AND+(ti:query+AND+ti:optimization+OR+ti:query+AND+ti:rewrite+OR+ti:query+AND+ti:rewriting+OR+ti:join+AND+ti:order+OR+ti:cardinality+AND+ti:estimation+OR+ti:index+AND+ti:tuning+OR+ti:index+AND+ti:advisor+OR+ti:materialized+AND+ti:view+OR+ti:knob+AND+ti:tuning+OR+ti:database+AND+ti:diagnosis+OR+ti:database+AND+ti:agent)&sortBy=submittedDate&sortOrder=descending&max_results=20
```

#### Context/Memory (→ context_memory)
```
https://export.arxiv.org/api/query?search_query=(cat:cs.CL+OR+cat:cs.AI+OR+cat:cs.LG)+AND+(ti:context+AND+ti:engineering+OR+ti:agent+AND+ti:memory+OR+ti:context+AND+ti:compression+OR+ti:retrieval+AND+ti:augmented)&sortBy=submittedDate&sortOrder=descending&max_results=20
```

#### Agent Architecture
```
https://export.arxiv.org/api/query?search_query=(cat:cs.AI+OR+cat:cs.LG+OR+cat:cs.CL)+AND+(ti:multi-agent+OR+ti:agent+AND+ti:framework+OR+ti:agent+AND+ti:architecture+OR+ti:tool+AND+ti:use+AND+ti:agent)&sortBy=submittedDate&sortOrder=descending&max_results=20
```

#### Zero Trust (→ zero_trust)
```
https://export.arxiv.org/api/query?search_query=(cat:cs.CR+OR+cat:cs.AI)+AND+(ti:agent+AND+ti:identity+OR+ti:agent+AND+ti:delegation+OR+ti:agent+AND+ti:authorization+OR+ti:non-human+AND+ti:identity+OR+ti:zero+AND+ti:trust+AND+ti:agent+OR+ti:revocation+AND+ti:agent)&sortBy=submittedDate&sortOrder=descending&max_results=20
```

#### Model Training
```
https://export.arxiv.org/api/query?search_query=(cat:cs.LG+OR+cat:cs.AI+OR+cat:cs.CL)+AND+(ti:fine-tuning+AND+ti:SQL+OR+ti:fine-tuning+AND+ti:tabular+OR+ti:post-training+AND+ti:agent+OR+ti:synthetic+AND+ti:data+AND+ti:training+OR+ti:distillation+AND+ti:agent)&sortBy=submittedDate&sortOrder=descending&max_results=20
```

#### Ontology
```
https://export.arxiv.org/api/query?search_query=(cat:cs.AI+OR+cat:cs.DB)+AND+(ti:ontology+OR+ti:knowledge+AND+ti:graph+OR+ti:semantic+AND+ti:layer)&sortBy=submittedDate&sortOrder=descending&max_results=20
```

### Step A-2-1: OpenAlex API Supplementary Search (Complementing arXiv)

arXiv keyword search may miss relevant papers whose titles lack the target keywords.
Use OpenAlex API for **full-text search** to broaden coverage. The search terms go inside `filter`, and `to_publication_date` keeps future-dated journal issues from crowding the top of a date-sorted list:

```
https://api.openalex.org/works?filter=default.search:{terms},from_publication_date:{30 days ago},to_publication_date:{today}&sort=publication_date:desc&per_page=20
```

Per-category `{terms}`:

| Category | Terms |
|----------|-------|
| NL2SQL | `text-to-sql` |
| Context/Memory | `context engineering agent memory` |
| Agent Architecture | `multi-agent framework architecture` |
| Production Engineering | `LLM deployment safety monitoring` |
| Model Training | `LLM fine-tuning text-to-SQL post-training` |
| DBA Agent | `LLM query optimization index tuning database` |
| Ontology | `ontology knowledge graph semantic` |

WebFetch prompt (OpenAlex):
```
Parse this OpenAlex API JSON response. The response has a "results" array.
For each item, extract:
1. Title (from "title")
2. Publication date (from "publication_date")
3. DOI (from "doi")
4. OpenAlex ID (from "id")
5. Authorships (first 3 authors from "authorships[].author.display_name")
6. Abstract (reconstruct from "abstract_inverted_index" — first 2 sentences)

Check if an arXiv ID exists in "ids.openalex" or "primary_location.source".

Return as a numbered list:
[arXiv_ID or no-arxiv] Title | Authors | YYYY-MM-DD
Abstract snippet (2 sentences)

If "results" is empty, say "No results found."
```

**Requests carry no identity** — no email, no `mailto`, no name in a header or parameter. Anonymous access is enough for this volume, and it runs in parallel with the arXiv API.

**OpenAlex is supplementary.** When it refuses (anonymous search is paused under load and answers 503), the scan goes on with arXiv alone, and the scan metadata says OpenAlex was unavailable.

### Step A-3: XML Response Parsing

Parse each arXiv API response using the following WebFetch prompt:

```
Parse this arXiv API XML response. For each <entry>, extract:
1. arXiv ID (from <id> tag — extract the numeric part after "abs/", e.g., "2601.15709")
2. Title (from <title> tag, remove line breaks and extra whitespace)
3. Authors (from <author><name> tags, list first 3; if more than 3, append "et al.")
4. Published date (from <published> tag, format as YYYY-MM-DD)
5. Primary category (from <arxiv:primary_category term="...">)
6. Abstract (from <summary> tag, first 2 sentences only)

Return as a numbered list with this exact format:
[arXiv_ID] Title | Authors | YYYY-MM-DD | category
Abstract snippet (2 sentences)

If there are no <entry> elements or the response is an error, say "No results found."
```

### Step A-4: Diff — Extract New Paper Candidates

Compare parsed results against the already-registered arXiv IDs from Step A-1 and extract only **unregistered papers** as candidates.

### Step A-5: LLM-Based Relevance Assessment

Pass candidate paper titles + abstracts along with the selection criteria from [shared-reference.md](../shared-reference.md) to the LLM for relevance assessment.

**Assessment prompt** (all candidates submitted in batch):
```
Below is a list of candidate papers. Assess the relevance of each paper against the following selection criteria.

## Selection Criteria
1. Clearly falls under one of the active categories (NL2SQL, Agent Architecture, Model Training, Ontology, Inference, Foundations)
2. Has a methodological contribution (new architecture, training method, benchmark, etc.)
3. Is NOT a survey/review/position paper
4. Is NOT a simple application paper (merely applying existing methods to a new domain)

## Candidate Papers
{candidate list: number, arXiv ID, title, 2-sentence abstract}

For each paper, respond in the following format:
[number] Recommend | Category: {nl2sql/dba_agent/agent_engineering/agent_evaluation/zero_trust/context_memory/model_training/ontology/foundations} | Reason: {1 line}
[number] Exclude | Reason: {1 line}
```

---

## Phase B: Blog Scan

### Step B-1: Collect Already-Registered URLs

Extract registered blog URLs from `catalog.json` (single source of truth):
```bash
python3 docs/research/scripts/build_catalog.py list --type blog 2>/dev/null \
  | python3 -c "import json,sys; [print(e.get('url','')) for e in json.load(sys.stdin) if e.get('url')]" \
  | sort -u
```

> Catalog is canonical. Do **not** grep `.md` bodies — a URL quoted inside an `## Abstract` / `## Summary` or a `## Progression` line marks an unregistered post as "registered" and silently drops a legitimate candidate. If catalog drifts, fix it via `python3 docs/research/scripts/build_catalog.py rebuild` (or `check`), not here. *(Same hazard as before the 2026-09-01 refactor; only the section that carried it — `Related Posts` — is gone.)*

### Step B-2: Blog Index Scan (Parallel)

Fetch the index pages of the following blogs via `WebFetch`. **Run all in parallel for speed.**

| Blog | Index URL |
|------|-----------|
| LangChain | https://blog.langchain.com/ |
| LlamaIndex | https://www.llamaindex.ai/blog |
| Anthropic | https://www.anthropic.com/engineering |
| Cursor | https://cursor.com/blog |
| OpenAI | https://openai.com/index/ |
| Weaviate | https://weaviate.io/blog |
| Google AI | https://developers.googleblog.com/ |
| Google Research | https://research.google/blog/ |
| NVIDIA Developer | https://developer.nvidia.com/blog/category/generative-ai/ |
| Palantir | https://palantir.com/blog/ |
| Cognition (Devin) | https://cognition.ai/blog |
| Microsoft Research | https://www.microsoft.com/en-us/research/blog/ |
| jxnl | https://jxnl.co/ |
| Hamel Husain | https://hamel.dev/ |
| Snowflake | https://www.snowflake.com/en/blog/category/data-cloud/ |
| Databricks | https://www.databricks.com/blog |
| vLLM | https://blog.vllm.ai/ |
| LMSYS | https://lmsys.org/blog/ |
| Vintage Data | https://vintagedata.org/ |
| GitHub Blog | https://github.blog/ |
| Spotify Engineering | https://engineering.atspotify.com/ |
| DeepMind | https://deepmind.google/discover/blog/ |
| AI Engineer | https://www.ai.engineer/ |
| Dwarkesh Podcast | https://www.dwarkesh.com/podcast |
| Wren AI | https://www.getwren.ai/blog |
| dbt Labs | https://docs.getdbt.com/blog |

Extract blog post URLs and titles from each index.

WebFetch prompt: "List all blog post URLs and titles visible on this page. Return as a list of: title - URL"

### Step B-3: Diff — Extract New Post Candidates

Compare URLs extracted from each blog against the already-registered URLs from Step B-1, **before any per-candidate curate work** (relevance assessment, agent dispatch, etc.). Index pages routinely surface posts from many months back, so applying the dedup early is what keeps curate-agent budget bounded.

For an individual URL spot-check, prefer:
```bash
python3 docs/research/scripts/build_catalog.py exists "<url-or-title>"   # exit 0 = registered
```

**Filtering criteria:**
- Only URLs NOT already registered are candidates
- First-pass assessment of whether the title/content matches the blog selection criteria in [shared-reference.md](../shared-reference.md)
- Exclude product announcements, marketing content, and beginner introductions

---

## Results Presentation (Phase A + Phase B Combined)

Present results to the user **grouped by type (papers / blogs)**:

```
## New Content Candidates

━━━ Papers ━━━

### NL2SQL (3 found)
1. [2603.XXXXX] Title | Authors | 2026-03-01 | cs.DB
   Abstract (2 sentences)...
2. [2603.YYYYY] Title | Authors | 2026-03-02 | cs.AI
   Abstract (2 sentences)...

### Ontology (1 found)
1. [2603.ZZZZZ] Title | Authors | 2026-03-01 | cs.AI
   Abstract (2 sentences)...

### No new entries: Agent Architecture, Model Training, Inference, Foundations

━━━ Blogs ━━━

### LangChain (2 found)
1. [Title](URL) — Brief topic description
2. [Title](URL) — Brief topic description

### Anthropic (1 found)
1. [Title](URL) — Brief topic description

### No new entries: LlamaIndex, Cursor, OpenAI, Weaviate, Google AI, NVIDIA Developer, Palantir
```

---

## Path Reference

| Target | Path |
|--------|------|
| Structured index | `catalog.json` |
| Category scope, themes & keywords | [RESEARCH_THEMES.md](../RESEARCH_THEMES.md) |
| Selection criteria, sources, templates | [shared-reference.md](../shared-reference.md) |

---

## Notes

### Paper Scan
- arXiv API results are sorted by latest submission, making it **optimized for discovering recent papers**
- `max_results=20` is the default -- the user can increase this for broader coverage
- arXiv API responses are updated once daily, so papers submitted today will appear the next day
- Limitation of keyword-based search: relevant papers without keywords in the title may be missed -> supplemented by OpenAlex concept search

### Blog Scan
- WebFetch only retrieves **visible posts** on the index page -- older posts may be missed due to pagination
- Therefore, blog scanning is **optimized for checking recent posts**, not for exhaustive retrospective surveys
- Discovering new sources (finding unknown blogs) is outside this skill's scope -- use Deep Research tools for that
