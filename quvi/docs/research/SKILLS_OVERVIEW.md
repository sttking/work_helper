# Skills Overview

Cross-skill orchestration, catalog management, and document conventions for the research unit (`docs/research/`). Loaded on demand — individual skill details live in the repository's `.claude/skills/<name>/SKILL.md`. Paths are relative to `docs/research/` and commands are run from the repository root ([AGENTS.md](AGENTS.md) § Running the scripts).

**Skill names and CLI names differ.** The skills are `daily-news`, `research-add`, `research-curate`, `research-rm`, `research-star`, `research-progression`, `competitor-sync` and `read-pdf`, named so they do not trigger on the coding work the rest of the repository is for. The `build_catalog.py` subcommands keep their short names (`add`, `rm`, `curate`, `star`, …), and a bare `add` / `rm` / `curate` below names the subcommand unless it says *skill*.

> **Document contract (2026-09-01).** A document holds exactly two things: `## Abstract` (paper) or `## Summary` (blog), and `## Progression`. Canonical statement: [`shared-reference.md` → *Document Shape*](shared-reference.md#document-shape--abstractsummary--progression-nothing-else). No skill writes any other `##` heading — `scripts/check_doc_budget.py` holds the list it refuses and fails the check on any of them. This page's conventions are written against that shape; where an older rule below survives, it survives only for `competitors/`, which has its own format.

## catalog.json — Single Structured Index

`catalog.json` (`docs/research/catalog.json`) is the **sole structured index** for the research corpus. Skills never edit it directly — they call `scripts/build_catalog.py` CLI.

### CLI API

Skills access catalog.json exclusively through this CLI (never `Read` directly):

- `exists "<query>"` — duplicate check by title, URL, or id substring (exit 0 = found, exit 1 = not found)
- `add <file.md> --keywords "kw1, kw2" --source "venue"` — register a new document
- `rm <id>` — remove a document entry (also cleans inbound related refs)
- `curate <id> --difficulty L3 --theme-fit Y --rigor Y --novelty Y --verdict CORE` — update Tier 3
- `relate <a_id> <b_id> --kind <kind> [--note <text>] [--inverse-kind <kind>] [--one-way]` — add bidirectional related ref (Tier 4)
- `unrelate <a_id> <b_id> [--one-way]` — remove related ref
- `related <id>` — list related entries for an id (JSON to stdout)
- `list [--category X] [--type paper|blog] [--verdict CORE] [--difficulty L2] [--starred] [--has-tier3|--no-tier3] [--verification-status VERIFIED|CORRECTED|...|unverified] [--open-question N] [--min-inbound N] [--max-inbound N] [--sort date|inbound]` — hard-filter list, no keyword scoring (JSON to stdout)
- `search "query" [--category X] [--type paper|blog] [--top N]` — keyword scoring, no graph signal (JSON to stdout)
- `rebuild` — full rebuild from .md files + existing CLI-added entries (Tier 3/4 preserved)
- `check` — consistency check (no file modification)

### Querying it

**`search` and `list` do not compose, and neither is a relevance engine.** `search` scores substring
presence only — `title` +3, `keywords` +2, `topics`/`subjects` +1, `source`/`authors` +1, summed over
`query.lower().split()` — so there is no stemming, no phrase match, and no synonym. `list` applies hard
filters and never scores. Do not describe a `search` result as
"most relevant" beyond what that scoring supports, and reach for the graph flags deliberately:

- `--sort inbound` — corpus-canonical first. Inbound count runs over the hand-authored
  `related[]` lineage graph, so it measures *how often curators linked to a document*, not fit to a query.
- `--max-inbound 0` with `--verdict CORE` — CORE-but-orphaned: admitted, then never connected to anything.
- `--min-inbound 5` — hub documents.

**`theme_fit` has no CLI flag** — filter it out of the JSON (`list -c nl2sql | jq '[.[] | select(.theme_fit=="N")]'`).
Whether a document matters to QUVI is `theme_fit` + `verdict` in Tier 3, decided once at curation; it is
never prose inside a document.

**Never grep a document for a heading other than `## Abstract`, `## Summary`, `## Progression`.** Nothing
else exists, so such a search returns zero rather than failing — which reads as "no match" when the truth
is "wrong question".

Catalog-level structural validation (cluster fragmentation, bidirectionality drift) lives in a separate script:
- `python3 docs/research/scripts/validate_catalog.py [--strict]` — non-blocking warnings by default; `--strict` returns nonzero on issues.

### Tier schema

- **Tier 1**: id, category, type, date, title, source, keywords, file
- **Tier 2**: authors, url, subjects, topics — extracted from the .md header line and Abstract/Summary (the `Overview` section they were originally read from no longer exists)
- **Tier 3**: difficulty, theme_fit, rigor_or_depth, novelty, verdict — written by `curate`. **This is where QUVI relevance lives.** `theme_fit`/`verdict` are a criterion decided once at curation — never a section in a document.
- **Tier 4**: related — list of `{id, kind, note}` peer references, written by `relate`/`unrelate`

#### Tier 4 — `related` field

Each related ref captures *why* two entries are connected. **`related[]` is canonical** (27,324 edges) and each document's `## Progression` is its rendering — 100% of resolvable edges appear as body links, generated by `scripts/build_progression.py`. Any tool that deletes prose must promote the links that prose carried into the graph *first* (`scripts/materialize_prose_links.py` is the precedent).

Suggested `kind` values (not enforced):

| Kind | Meaning | Inverse |
|------|---------|---------|
| `disambiguation` | Same name/term, different topic | `disambiguation` |
| `terminology_collision` | Same term, different meaning | `terminology_collision` |
| `peer` | Sibling work in same cluster | `peer` |
| `rival_camp` | Competing methodology | `rival_camp` |
| `progression` / `see_also` | General progression/see-also | same |
| `predecessor` / `successor` | Lineage with direction | inverse pair |
| `empirical_backup` / `theoretical_motivation` | Empirical validates theory | inverse pair |
| `synthesis` / `synthesis_source` | A integrates B (and others) | inverse pair |
| `tool_implementation` / `tool_motivation` | A is tool for B's idea | inverse pair |

Symmetric kinds: same on both ends. Asymmetric kinds auto-invert via the map in `build_catalog.py`; pass `--inverse-kind` to override.

### Ownership

- `add` / `rm` / `curate` / `relate` / `unrelate` modify catalog.json via the CLI. All other skills are read-only consumers.
- `AGENTS.md`: in a **category** directory, no longer used as an index — only the `## Research Flow Summary` section is maintained (owned by `research-progression`, cleaned up by `rm`). [`competitors/AGENTS.md`](competitors/AGENTS.md) is a *different kind of file* despite the shared name: hand-maintained operating conventions for a directory no skill touches (no Research Flow Summary, no skill owner).

### `competitor_docs` — competitor product-doc snapshots

Parallel top-level field next to `entries`. Holds product-doc snapshots from competitor vendors (Palantir, etc.) living under `competitors/<vendor>/`. **Out of scope for category-based skills** (`search` / `list` / `curate` / `relate` operate on `entries` only).

Schema (different from research entries — no Tier 3, no related graph):
- `id` (`vendor/filename_stem`), `vendor`, `product`, `subsystem`, `title`, `url`, `captured_at`, `topics`, `keywords`, `file`

Document format also differs — `## Snapshot context` and `## Competitive read`, neither of which exists in a research document. `competitors/` is deliberately **outside** the two-section document contract above; the Phase 1–3 corpus cuts never touched it. `rebuild` preserves `competitor_docs` as-is; `check` validates each file exists and flags any orphan `.md` under `competitors/<vendor>/`; the directory's top-level `AGENTS.md` and `COMPARISONS.md` are outside that glob.

No CLI to add/edit competitor docs yet — manage by editing catalog.json directly (rare; per-vendor batch operation).

Conventions live in [`competitors/AGENTS.md`](competitors/AGENTS.md) — the Competitive read bar, refresh cadence, and vendor coverage. One of them is enforced by tooling: a competitor document never states anything about QUVI (only a repo-relative path to the product document that holds it), and `scripts/check_competitor_reads.py` fails on any line that does; `competitor-sync` runs it, and `scripts/check_product_refs.py` checks that every such path resolves. The one file where the product may be set beside a vendor is [`competitors/COMPARISONS.md`](competitors/COMPARISONS.md). The rest are held by hand.

**Refresh has an owner: the [`competitor-sync`](../../.claude/skills/competitor-sync/SKILL.md) skill.** It is the only skill scoped to `competitor_docs`, and it joins the two halves of competitor intelligence — `scripts/competitor_repos.py` reports which of the open competitor repos in `competitors/repos.json` moved since they were last read, and a repo that moved is the signal that that vendor's snapshots need re-fetching. It runs every night as the sync that opens the nightly run ([NIGHTLY_RUN.md](NIGHTLY_RUN.md)), and by hand when a claim about a vendor is about to be made; snapshots are never re-fetched on the calendar. `verify-source-docs` is the research-side counterpart and is **not** a substitute: it operates on `entries` and knows nothing about vendors or `captured_at`.

## Type Field (Paper/Blog) — Branch Point for All Skills

The `type` field in `catalog.json` (`paper` or `blog`) determines the processing path for every skill.

| Skill | Paper | Blog |
|-------|-------|------|
| research-curate | Research-perspective difficulty (L1-L4) + Research Rigor axis | Practitioner-perspective difficulty (L1-L4) + Eng. Depth axis (foundations: replaced by the Conceptual Impact axis) |
| research-progression | Abstract/Subjects check + `## Progression` graph rendering | `## Progression` graph rendering |

## Cross-Document Reference Convention

In-body mentions of other documents **must use markdown links**:
- `[Title (YYMMDD)](path/file.md)` — title with explicit date
- `[「Title」](path/file.md)` — Korean book-quoted title
- `[Title](path/file.md)` — bare title

Exception: `{category}/AGENTS.md`'s `## Research Flow Summary` section uses **text-only** progression entries (e.g., `- [blog] Title (YYMMDD) — desc`) — intentional for readability; not auto-converted.

**There is no `## Related Posts` section any more** — it was folded into `## Progression` on 2026-09-01, so the old "Related Posts ↔ body de-duplication" rule is retired along with it. One place only for a cross-reference: `## Progression`, rendered from `related[]`. A duplicate now means the same edge rendered twice, which `build_progression.py` prevents by construction; do not re-introduce a second see-also list to hold the overflow.

### Tooling
- `scripts/find_inbound_refs.py <category>/<stem>` — find inbound references to a target file (md links + text mentions). **Hand-run.** `rm` does not call it (verified 2026-09-01).
- `scripts/build_catalog.py mv <old> <new>` — move/rename a catalog entry: git mv + catalog(id/file/category/related refs) + repo-wide inbound link rewrite + own outbound link re-anchor + leftover verify, in one shot (mover pays). Links are rewritten across the unit and its skills; lines elsewhere in the repository that name the old path as plain text are listed for the mover to fix in the same change. Only the reassignment of AGENTS.md progression items is manual.
- `scripts/cleanup_dangling_refs.py --check|--fix` — scan/clean dangling md links across the unit, **incl. the unit's skills under `.claude/skills/`** (report-only); safe to re-run.
- `scripts/research_pr.py` — the one way the unit's changes reach `main`: `start <kind>` switches to `research/<kind>-<YYMMDD>` (or the branch of that kind's open PR), `open <kind>` commits `docs/research/`, pushes and opens or extends the PR, `state <branch>` reports its PR. `--dry-run` prints the git and gh commands instead.
- `scripts/unit_paths.py` — where the unit sits in the repository: `ROOT` (`docs/research/`), `REPO` (the repository root) and the unit's skills. The **single place** that knows; every script imports it rather than hardcoding a path.
- `scripts/build_progression.py` — regenerate a document's `## Progression` from catalog `related[]`; the single writer of that section.
- `scripts/check_product_refs.py [files]` — verify every backticked `docs/spec/…`, `docs/adr/…`, `docs/research/…` path the unit and its skills cite resolves to a file. A spec renamed in the product leaves a citation here dangling while it still reads as one; this is the whole of product-staleness propagation.
- `scripts/check_source_urls.py` — 원문 URL 생존 확인(LLM 없음). 403/406 등 봇 차단은 **사망으로 세지 않는다** — 안 가르면 medium·uber 같은 살아있는 대형 블로그가 통째로 경보에 걸려 목록이 무의미해진다.
- `scripts/check_doc_budget.py` — 문서 계약 검사기. 허용 섹션·부활한 삭제 섹션·헤더 3요소·링크/앵커 무결성·카탈로그 잔존 필드. 글자 수는 재지 않는다.
- `scripts/yt_backfill.py` — which catalog videos have no transcript in `sources/youtube` yet (`--list N` prints addresses). It fetches nothing: the `youtube_transcript` tool does, and holds the 20-a-day budget.

**Python dependencies.** `requirements.txt` is the declared set; install it with **uv**, since `.venv` ships no pip:

```bash
uv pip install -r requirements.txt --python .venv/bin/python   # `uv pip sync` to also prune
```

Two interpreters are in play on purpose. `.venv/bin/python` runs `read-pdf` and `check_source_urls.py`; the **system `python3`** runs `build_catalog.py`, `validate_catalog.py` and the rest of `scripts/*.py`. The system side has no dependency outside the standard library, and has to stay that way: the `daily_check` container ships a bare `python3` with no pip and cannot run the host-built `.venv`, and a fresh sandbox has no `.venv` at all. Adding an import to a `scripts/*.py` therefore means checking both.

**`rm` is not a complete deletion.** It removes the catalog entry, drops inbound `related[]`
edges and writes a tombstone — and stops there. It does **not** delete the `.md`, does not
touch the neighbours' rendered `## Progression` bullets, and does not know about body
mentions or `AGENTS.md`. Regenerating the section is not the fix either: `build_progression.py`
burns hand-written lineage prose and refuses to run twice. Deleting 55 docs on 2026-09-01 left
186 dead links in 166 files through exactly this gap. Closing it is a hand edit after every
deletion: `find_inbound_refs.py` locates the inbound bullets and prose mentions, the surgical
removal and prose unlinking are manual, and `cleanup_dangling_refs.py --check` confirms none
are left. `AGENTS.md` is part of that same hand edit, and so are `thinking` issue bodies, which no script scans (`gh search issues --repo daquv-core/q-platform --label thinking <stem>`).

## Cross-Skill Dependencies

```
        ── nightly, unattended ──────────────┐   ── a person, in the morning ──
Discovery          Judgement      Drafting   │   Approval        Wiring
scripts/discovery.md                         │
  ──→ curate ──→ (CORE/KEEP) ──→ staged draft ──→ daily-news ─┬─→ add ──→ research-progression
          │                        │   (queue)                 │
          │                        │                           └─→ tombstone (reject)
          ▼                        │
    Novelty assessment             │   rm (on a later REMOVE verdict)
    references progression
    lines in research-progression/reference.md
```

**Nothing crosses the dashed line on its own.** The nightly half writes drafts into
`daily_check/_staged/` and touches neither `catalog.json` nor the graph; `daily-news`
is where a document becomes real. See [Quality Gate Timing](#quality-gate-timing).

- **research-curate → research-progression**: the skill's Novelty axis references the progression line list in `research-progression/reference.md` to determine whether a paper is an incremental variant.
- **daily-news → `build_catalog.py add` / research-progression**: the queue never writes a document itself. Approving one calls `build_catalog.py add`, and the session's approved set is handed to `research-progression` in one batch at the end — per-item wiring would re-render the same neighbours once per approval.
- **The manual path has the same gate.** A bare `add <URL>` does not go through the nightly queue, so the `research-add` skill carries its own: it drafts into `daily_check/_staged/manual/`, shows the Abstract/Summary, and moves + registers only on approval; a rejection is a file deletion plus a tombstone. The queue itself bypasses the skill — it calls `build_catalog.py add` directly, having already gated.
- **Research flow summary ownership**: the `research-add` skill does not touch it → `research-progression` writes it → the `research-rm` skill cleans it up.
- **Inbound reference cleanup**: nothing does it automatically on `rm`. Run `find_inbound_refs.py` and `cleanup_dangling_refs.py --check` by hand after a deletion.

## Quality Gate Timing

**The gate is a person, and it sits before registration.** The nightly run
([NIGHTLY_RUN.md](NIGHTLY_RUN.md)) runs discovery and the pre-registration
verdicts overnight and then *stops*: every CORE/KEEP candidate is fetched,
written up, and left as a draft in `daily_check/_staged/<DATE>/` with its source cached
beside it, published on the `research-daily-queue` branch so the morning session can be in any
checkout. Nothing is in `catalog.json`. The `daily-news` skill walks that queue one item
at a time — approve moves the document into its category and registers it, reject discards
the draft and writes a tombstone, both on the session's `research/daily-news-<YYMMDD>` branch,
which ends in one PR. Each judgment is recorded on the state branch too, and the next night's
dedup gate reads those records as well as `main`'s ledgers, so an item whose PR is still open is
not offered again.

Why the gate sits *there* and not after registration: graph edges are bidirectional, so
registering one document rewrites the `## Progression` block of every neighbour it attaches
to. Rejecting after that means unwinding documents the reader never looked at. Staging makes
a rejection a file deletion plus one tombstone line.

Why the draft is nonetheless written overnight: a paper's verdict is judged from the abstract
alone, without the source, so before the drafting stage there is no summary *of ours* for
anyone to read. Producing it unattended is what makes the queue readable in the morning —
the cost is machine time, not the reader's.

Two consequences worth naming:

- **The verdict distribution starts meaning something again.** CORE was 75% of the corpus,
  which is a filter that has stopped filtering. After the gate, CORE means "a person looked
  at it", and the rejection reasons accumulating in `removed.json` are the material for
  fixing the `research-curate` prompt — the gate should *teach* the filter, not permanently replace it.
- **Source fidelity is a write-time rule, not a stage.** A document is a digest of its
  source, so the only thing a later pass could check is the `## Summary` / `## Abstract` the
  drafting stage just wrote — which is why the fidelity checklist lives in
  [`research-add/reference.md`](../../.claude/skills/research-add/reference.md), applied as the document is written.
  **The cost is explicit**: nothing re-reads a document afterwards, so URL rot and older
  documents have no owner —
  `scripts/check_source_urls.py` covers the first half without an LLM, and 754 entries stay
  `unverified`.

**Note**: papers are always kept when Theme = Y (only CORE or KEEP assigned). The REVIEW/REMOVE → `rm` path applies only to blogs and Theme = N papers.

## Product staleness has one surface

The product's `README.md`, `docs/spec/` and `docs/adr/`, in the same repository, are the only documents that describe QUVI, and they are read in place. Research documents describe QUVI **nowhere**. A per-document copy of a fast-moving product goes stale on every product change, all of it at once, so there is no such copy to keep.

What replaces it is one machine check: every citation of the product is a repo-relative path to the file that owns the fact (`docs/spec/semantic_layer.md`), never a line number or a restated sentence, and `scripts/check_product_refs.py` verifies that every path resolves. The citing surface is small on purpose — `RESEARCH_THEMES.md`, `AGENTS.md`, the category `AGENTS.md` admission tests, the competitor reads, `competitors/COMPARISONS.md`, the skills — and the `thinking` issues, which live in `daquv-core/knowledge-storage` and are not scanned.

If a skill is ever tempted to write product prose back into a research document, that is this loop restarting. It is a criterion (catalog Tier 3 `theme_fit`/`verdict`), not a section.
