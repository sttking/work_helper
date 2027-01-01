#!/usr/bin/env python3
"""
build_catalog.py — catalog.json CLI API.

catalog.json is the single structured index for the research corpus (docs/research/).
Skills never edit catalog.json directly — they call this script.

Subcommands:
    add <file.md> --keywords "kw1, kw2" --source "venue" [--force]
    rm <id> [--reason "why"]   (also tombstones the doc in removed.json)
    tombstone --url <url> [--title "T"] [--id <slug>] --reason "why"
                               (tombstone a NEVER-ADDED candidate — e.g. a daily
                                REVIEW/REMOVE reject — so the nightly dedup gate stops
                                re-curating it; keyed by url/title, no catalog entry needed)
    mv <old.md> <new.md>       (git mv + catalog id/file/category + related refs
                                + inbound link rewrite across the unit and its skills, plain-path
                                mentions elsewhere in the repository reported — mover pays)
    curate <id> --difficulty L3 --theme-fit Y --rigor Y --novelty Y --verdict CORE
    exists "<query>"           (duplicate check by title, URL, or id substring)
    list [--category X] [--type paper|blog] [--verdict CORE] [--has-tier3] [--no-tier3]
    search "query" [--category X] [--type paper|blog] [--top N]
    relate <a_id> <b_id> --kind <kind> [--note <text>] [--inverse-kind <kind>] [--one-way]
    unrelate <a_id> <b_id> [--one-way]
    related <id>     (list related entries for an id, JSON to stdout)
    rebuild     (full rebuild from .md files + AGENTS.md legacy fallback)
    check       (consistency check — no file modification)

Tier structure (for `entries`, the research-note index):
    Tier 1: id, category, type, date, title, source, keywords, file
    Tier 2: authors, url, subjects, topics — from .md Overview
    Tier 3: difficulty, theme_fit, rigor_or_depth, novelty, verdict — from curate
    Tier 4: related — list of {id, kind, note} pointing to peer entries

Parallel top-level field `competitor_docs` holds product-doc snapshots from competitor
vendors (live under `competitors/<vendor>/`). Different schema (vendor, product,
subsystem, captured_at, doc_url) — not subject to Tier-3 curation or related-graph.
Preserved through `rebuild`; validated by `check`.
"""

import argparse
import fcntl
import json
import os
import re
import subprocess
import sys
import time
from contextlib import contextmanager
from datetime import datetime, timezone, timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
# ROOT = the unit (docs/research/), REPO = the repository root (scripts/unit_paths.py)
from unit_paths import ROOT, REPO, unit_skill_files  # noqa: E402

CATEGORIES = [
    "nl2sql",
    # 2026-07-12: the former catch-all `agent_architecture` was fully retired and re-bucketed
    # into a parallel agent_* family — engineering (build) / orchestration (coordinate) /
    # evaluation (measure) — over context_memory (substrate).
    "dba_agent",  # an agent doing DBA work under authority QUVI holds: query optimization (plans, hints, rewriting + equivalence gate), physical design, knob tuning, diagnosis/ops agents (RESEARCH_THEMES.md)
    "agent_engineering",  # single-agent build: harness, tools/MCP, security, state/infra, skills, codegen, deep-research, computer-use (renamed remainder of agent_architecture)
    "agent_evaluation",  # measuring agents: eval protocols/benchmarks, observability, faithfulness, LLM-judge, trajectory diagnosis, EK-eval (promoted from the agent_architecture sub-cluster)
    "zero_trust",  # who/what may reach data and act on it, proven/limited/revoked/recorded: agent & workload identity, delegation, least privilege, offline verification, zone isolation, audit (RESEARCH_THEMES.md)
    "context_memory",  # information substrate: context window/memory/RAG/retrieval/long-context. Former context_engineering lineage.
    "model_training",
    "ontology",
    "foundations",
]

# Top-level dir for competitor product-doc snapshots (parallel to category dirs).
# These live in catalog.json's `competitor_docs` field, not `entries`, and use a
# product-snapshot schema rather than the research-note schema.
COMPETITORS_DIR = "competitors"

TIER3_FIELDS = ["difficulty", "theme_fit", "rigor_or_depth", "novelty", "verdict"]
TIER4_FIELDS = ["related"]


# The verdict scale, best first. ⭐ STAR is the top tier and the only one curate cannot
# assign — it exists solely by explicit user command (`star`), which is what makes it a
# tier rather than a floor. Starring stashes curate's own verdict in `curate_verdict` so
# the assessment survives (a STAR whose curate verdict is PERIPHERAL is deliberate: weak
# evidence, kept on purpose); `unstar` restores it.
VERDICT_ORDER = ["STAR", "CORE", "KEEP", "PERIPHERAL", "REVIEW", "MISPLACED", "REMOVE"]
CURATE_VERDICTS = [v for v in VERDICT_ORDER if v != "STAR"]

# Catalog-only, like VERIFICATION_FIELDS: not re-derivable from the .md body, so `rebuild`
# must carry them across explicitly or a rebuild silently drops every star.
STARRED_FIELDS = ["starred", "star_note", "curate_verdict"]


def render_tier(entry):
    """Grade slot for one entry, as ' [TIER]' (empty when ungraded)."""
    verdict = entry.get("verdict")
    if verdict == "STAR":
        under = entry.get("curate_verdict")
        return f" [STAR · curate:{under}]" if under else " [STAR]"
    return f" [{verdict}]" if verdict else ""

# Source-fidelity sweep state. The `verify-source-docs` skill that wrote it was deleted 2026-09-01
# (its live checklist moved into `add`), so this is now a **frozen historical record** of the
# 2026 sweep — 2,431 CORRECTED / 732 COMPLEMENTED — not a field anything maintains. Kept because it
# stamps events that happened, unlike the removed relevance_status, these
# are NOT re-derivable from the .md body, so rebuild must carry them across explicitly or a
# single rebuild silently discards the whole sweep record.
VERIFICATION_FIELDS = ["verification_status", "verification_date"]

# Displacement re-judgment trail (research-curate/SKILL.md "Displacement re-judgment"). A `curate`
# that lowers a verdict overwrites it in place and would otherwise leave NO trace — which is
# exactly why, on 2026-08-27, nobody could tell whether re-curation had ever run on a
# non-STAR entry (`curate_verdict` turned out to be populated on the 36 STARs and nothing
# else). Append-only: each record says what moved, why, and which newly-added document
# triggered it. Catalog-only, so rebuild must carry it across explicitly.
VERDICT_HISTORY_FIELDS = ["verdict_history"]

# 두 필드는 각 문서의 `## Relevance to QUVI` 섹션을 정규식으로 읽어 분류한 것인데,
# 그 섹션이 4,005개 문서에서 2026-09-01 에 전부 삭제됐다. 필드를 남겨두면
# 새로 등록되는 문서는 영원히 pending 으로 찍히고, `list --relevance-status pending` 은
# 아무것도 못 맞히면서 성공한 것처럼 보인다 — 조용히 거짓말하는 필터가 없는 필터보다 나쁘다.
# QUVI 관련성은 이제 Tier 3 의 `theme_fit`/`verdict` 가 판정한다. 섹션이 아니라 기준이다.

# Suggested values for related.kind — not enforced, just documented.
# Symmetric kinds (same kind both directions): disambiguation, rival_camp, peer, progression, terminology_collision
# Asymmetric kinds (use --inverse-kind for the reverse): synthesis ↔ synthesis_source,
#   empirical_backup ↔ theoretical_motivation, tool_implementation ↔ tool_motivation
RELATED_KINDS_SYMMETRIC = {"disambiguation", "rival_camp", "peer", "progression", "terminology_collision", "see_also"}
RELATED_KINDS_ASYMMETRIC_INVERSE = {
    "synthesis": "synthesis_source",
    "synthesis_source": "synthesis",
    "empirical_backup": "theoretical_motivation",
    "theoretical_motivation": "empirical_backup",
    "tool_implementation": "tool_motivation",
    "tool_motivation": "tool_implementation",
    "successor": "predecessor",
    "predecessor": "successor",
}

CATALOG_PATH = ROOT / "catalog.json"

# Tombstone ledger for deliberately-removed docs. `rm` appends here; `add` consults
# it and refuses to re-register a removed doc (unless --force). This is the
# script-level guard so re-discovery (e.g. the nightly discovery scan re-surfacing an arXiv paper)
# can't silently re-add something we already rejected.
REMOVED_PATH = ROOT / "removed.json"


# ──────────────────────────────────────────────
# Shared helpers
# ──────────────────────────────────────────────

def _yyyy_from_yy(yy: int) -> int:
    """Century rule for a bare 2-digit year: YY>=70 -> 19YY, else 20YY.

    This is a *guess*, and the single reason the catalog stores ISO dates rather
    than the filename's bare YYMMDD: the rule reads ``690101`` as 2069, but
    ``foundations/690101_Perceptrons`` is the 1969 Minsky & Papert book. Filenames
    cannot express that; the ISO ``date`` field can, so it is authoritative.
    Anything predating 1970 (or postdating 2069) must be corrected in ``date``
    after `add`, because the filename prefix alone will get it wrong.
    """
    return 1900 + yy if yy >= 70 else 2000 + yy


def iso_from_yymmdd(p: str) -> str:
    """``YYMMDD`` -> ISO ``YYYY-MM-DD``, applying the century rule above.

    Used when constructing an entry from a filename prefix so the stored ``date``
    is ISO from the start. Every ``date`` in catalog.json is ISO (unified
    2026-07-18, 2285 entries converted); keep it that way — a bare YYMMDD sorts
    into a separate block from ISO and silently splits the corpus in two.
    """
    return f"{_yyyy_from_yy(int(p[:2]))}-{p[2:4]}-{p[4:6]}"


def sortable_date(entry: dict) -> str:
    """Chronologically sortable ``YYYYMMDD`` for an entry.

    Every ``date`` is ISO as of the 2026-07-18 unification, so the first branch
    below is the live path. The bare-``YYMMDD`` branches are kept as a defensive
    fallback for a hand-edited entry or the id's filename prefix, both of which
    need the century guessed by :func:`_yyyy_from_yy`.
    """

    def _from_yymmdd(p: str) -> str:
        return f"{_yyyy_from_yy(int(p[:2]))}{p[2:]}"

    digits = str(entry.get("date") or "").replace("-", "")
    if digits.isdigit():
        if len(digits) == 8:
            return digits
        if len(digits) == 6:
            return _from_yymmdd(digits)

    stem = str(entry.get("id") or "").split("/")[-1]
    if stem[:6].isdigit():
        return _from_yymmdd(stem[:6])
    return "00000000"


LOCK_PATH = CATALOG_PATH.with_name(f"{CATALOG_PATH.name}.lock")

# Fingerprint of the catalog.json this process last read, used to detect a
# concurrent write landing between our load and our save (see save_catalog).
# None = never loaded from disk (e.g. a full `rebuild`), so nothing to compare.
_loaded_fingerprint = None


def _fingerprint():
    """(mtime_ns, size) of catalog.json on disk, or None if absent."""
    try:
        st = CATALOG_PATH.stat()
    except FileNotFoundError:
        return None
    return (st.st_mtime_ns, st.st_size)


@contextmanager
def catalog_lock(*, timeout: float = 60.0):
    """Hold an exclusive interprocess lock across a load→modify→save cycle.

    Atomicity of the write (tmp + os.replace) prevents a *torn* file, but it does
    not prevent a *lost update*: two agents that both load, each add a different
    edge, and both save will leave only the second one's edge. This working tree
    is shared by parallel agents, so every mutating path must serialize here.
    """
    with open(LOCK_PATH, "w") as lock_f:
        deadline = time.monotonic() + timeout
        while True:
            try:
                fcntl.flock(lock_f, fcntl.LOCK_EX | fcntl.LOCK_NB)
                break
            except BlockingIOError:
                if time.monotonic() >= deadline:
                    raise TimeoutError(
                        f"Timed out after {timeout:.0f}s waiting for the catalog.json lock "
                        f"({LOCK_PATH}). Another agent is mid-write; retry once it finishes."
                    )
                time.sleep(0.1)
        try:
            yield
        finally:
            fcntl.flock(lock_f, fcntl.LOCK_UN)


def load_catalog() -> dict:
    """Load catalog.json, returning empty structure if missing."""
    global _loaded_fingerprint
    if not CATALOG_PATH.exists():
        _loaded_fingerprint = None
        return {"version": 1, "generated_at": None, "stats": {"total": 0, "by_category": {}, "by_type": {"paper": 0, "blog": 0}}, "entries": []}
    _loaded_fingerprint = _fingerprint()
    with open(CATALOG_PATH, "r", encoding="utf-8") as f:
        return json.load(f)


def save_catalog(catalog: dict, *, skip_graph: bool = False):
    """Save catalog.json with updated timestamp.

    Graph scores (pagerank, inbound_count) are recomputed by default — pass
    skip_graph=True for operations that don't change the citation structure
    (e.g., curate updates only `verdict`/`difficulty` and never touches links).

    Refuses to write if catalog.json changed on disk since this process loaded
    it — that means a concurrent writer landed in between and saving now would
    silently drop their edit. Callers holding `catalog_lock()` never hit this.
    """
    global _loaded_fingerprint
    if _loaded_fingerprint is not None and _fingerprint() != _loaded_fingerprint:
        raise RuntimeError(
            "catalog.json changed on disk since it was loaded — refusing to save and "
            "silently clobber the other writer's edit. Re-run inside `catalog_lock()` "
            "(or re-load and re-apply your change)."
        )
    kst = timezone(timedelta(hours=9))
    catalog["generated_at"] = datetime.now(kst).isoformat(timespec="seconds")
    if not skip_graph:
        update_graph_scores(catalog)
    recompute_stats(catalog)
    # Atomic write: stream to a per-process temp file then os.replace, so a
    # concurrent reader/writer (this working tree is shared by multiple agents)
    # never observes a truncated/interleaved catalog.json. os.replace is atomic
    # on the same filesystem. (Root cause of prior mid-write corruption.)
    tmp_path = CATALOG_PATH.with_name(f"{CATALOG_PATH.name}.{os.getpid()}.tmp")
    with open(tmp_path, "w", encoding="utf-8") as f:
        json.dump(catalog, f, ensure_ascii=False, indent=2)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp_path, CATALOG_PATH)
    # Re-baseline so a second save in the same process (some commands save twice)
    # doesn't trip the staleness check on our own write.
    _loaded_fingerprint = _fingerprint()


def _norm_url(url: str):
    """Normalize a URL into a stable dedup key.

    arXiv abs/pdf links (any version suffix) collapse to `arxiv:<id>` so that
    abs vs pdf vs v1/v2 all match. Other URLs are lowercased with a trailing
    slash / `.pdf` stripped. Returns None for empty input.
    """
    if not url:
        return None
    u = url.strip().lower()
    m = re.search(r"arxiv\.org/(?:abs|pdf)/(\d+\.\d+)", u)
    if m:
        return f"arxiv:{m.group(1)}"
    u = u.rstrip("/")
    if u.endswith(".pdf"):
        u = u[:-4]
    return u or None


def _norm_title(t: str):
    """Normalize a title into a stable dedup key.

    Lowercase, collapse every run of non-alphanumeric chars to a single space,
    strip. Used for high-confidence title-equality matching in the daily-news
    dedup gate (handles punctuation/case/whitespace drift). Returns None for empty.
    """
    if not t:
        return None
    t = re.sub(r"[^a-z0-9]+", " ", t.lower()).strip()
    return t or None


def load_removed() -> dict:
    """Load removed.json (the tombstone ledger), empty structure if missing."""
    if not REMOVED_PATH.exists():
        return {"removed": []}
    with open(REMOVED_PATH, "r", encoding="utf-8") as f:
        return json.load(f)


def save_removed(data: dict):
    """Save removed.json with a trailing newline."""
    with open(REMOVED_PATH, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
        f.write("\n")


_HANGUL = re.compile(r"[\uac00-\ud7a3]")


def _check_reason_english(reason: str) -> str:
    """removed.json is read by several people, so tombstone reasons are English.

    The user judges in Korean at the queue; whoever writes the tombstone
    translates. Rejecting here (the single writer of the ledger) rather than in a
    prompt line means every path — rm, daily-news — is covered.
    """
    reason = (reason or "").strip()
    if _HANGUL.search(reason):
        print("Error: --reason must be written in English — removed.json is a "
              "shared ledger. Translate the judgment, keep its substance.",
              file=sys.stderr)
        sys.exit(1)
    return reason


def _today_yymmdd() -> str:
    """Today's date as YYMMDD in KST (matches the filename date convention)."""
    kst = timezone(timedelta(hours=9))
    return datetime.now(kst).strftime("%y%m%d")


def find_tombstone(removed: dict, entry_id: str, url: str):
    """Return the tombstone record matching this id or URL, else None."""
    url_key = _norm_url(url)
    for rec in removed.get("removed", []):
        if rec.get("id") == entry_id:
            return rec
        if url_key and _norm_url(rec.get("url")) == url_key:
            return rec
    return None


def recompute_stats(catalog: dict):
    """Recompute stats from entries + competitor_docs."""
    entries = catalog.get("entries", [])
    by_category = {}
    by_type = {"paper": 0, "blog": 0}
    by_verification_status = {}
    starred = 0
    for e in entries:
        cat = e.get("category", "unknown")
        by_category[cat] = by_category.get(cat, 0) + 1
        t = e.get("type", "blog")
        if t in by_type:
            by_type[t] += 1
        # Source-fidelity sweep state. Absent = never opened against its source, which is
        # the majority and must stay countable — hence a bucket rather than a skip.
        vs = e.get("verification_status") or "unverified"
        by_verification_status[vs] = by_verification_status.get(vs, 0) + 1
        if e.get("starred"):
            starred += 1
    stats = {
        "total": len(entries),
        "by_category": by_category,
        "by_type": by_type,
        "by_verification_status": by_verification_status,
        "starred": starred,
    }
    competitor_docs = catalog.get("competitor_docs") or []
    if competitor_docs:
        by_vendor = {}
        for d in competitor_docs:
            v = d.get("vendor", "unknown")
            by_vendor[v] = by_vendor.get(v, 0) + 1
        stats["competitor_docs"] = {
            "total": len(competitor_docs),
            "by_vendor": by_vendor,
        }
    catalog["stats"] = stats


def extract_overview(file_path: Path) -> dict:
    """Extract Tier 2 metadata from .md Overview section."""
    result = {"authors": None, "url": None, "subjects": None, "topics": None}
    if not file_path.exists():
        return result
    try:
        with open(file_path, "r", encoding="utf-8") as f:
            lines = []
            for i, line in enumerate(f):
                if i >= 25:
                    break
                lines.append(line)
    except (UnicodeDecodeError, OSError):
        return result

    in_overview = False
    for line in lines:
        stripped = line.strip()
        if stripped == "## Overview":
            in_overview = True
            continue
        if in_overview and stripped.startswith("## "):
            break
        if not in_overview:
            continue

        m = re.match(r"-\s*\*\*Authors?\*\*:\s*(.+)", stripped)
        if m:
            result["authors"] = m.group(1).strip()
            continue
        m = re.match(r"-\s*\*\*Author/Org\*\*:\s*(.+)", stripped)
        if m:
            result["authors"] = m.group(1).strip()
            continue
        m = re.match(r"-\s*\*\*URL\*\*:\s*(.+)", stripped)
        if m:
            result["url"] = m.group(1).strip()
            continue
        m = re.match(r"-\s*\*\*Subjects?\*\*:\s*(.+)", stripped)
        if m:
            raw = m.group(1).strip()
            subjects = re.findall(r"cs\.\w+", raw)
            if subjects:
                result["subjects"] = subjects
            continue
        m = re.match(r"-\s*\*\*Topics?\*\*:\s*(.+)", stripped)
        if m:
            raw = m.group(1).strip()
            result["topics"] = [t.strip() for t in raw.split(",") if t.strip()]
            continue

    # Current document shape (Abstract/Summary + Progression, no Overview block):
    # a single header line `**Source** venue · date · [original](url) · authors`.
    if result["url"] is None or result["authors"] is None:
        for line in lines:
            s = line.strip()
            if not s.startswith("**Source**"):
                continue
            m = re.search(r"\[original\]\((https?://[^)\s]+)\)", s)
            if m:
                if result["url"] is None:
                    result["url"] = m.group(1)
                if result["authors"] is None:
                    tail = s[m.end():].strip()
                    tail = re.sub(r"^[·\s]+", "", tail)
                    if tail:
                        result["authors"] = tail
            break

    return result


_CITATION_LINK_RX = re.compile(r"\[[^\]]+\]\(([^)]+\.md)\)")


def _resolve_cite_target(src_file: str, href: str, id_by_file: dict) -> str | None:
    """Resolve a markdown link href found in `src_file` to a catalog entry id.

    Handles same-dir refs (`260101_Foo.md`), parent-dir refs (`../cat/260101_Foo.md`),
    and absolute-from-root refs. Returns None for external URLs, anchors, or hrefs
    that don't match any catalog entry (e.g., `../RESEARCH_THEMES.md`).
    """
    if href.startswith(("http://", "https://", "#")):
        return None
    src_dir = Path(src_file).parent
    resolved = (src_dir / href).as_posix()
    # Normalize ./ and ../ via lexical resolution against repo root.
    try:
        norm = Path(resolved).resolve(strict=False).relative_to(ROOT.resolve()).as_posix()
    except (ValueError, OSError):
        norm = resolved
    if norm in id_by_file:
        return id_by_file[norm]
    # Fallback: same-directory basename (cross-category links must use ../ explicitly).
    same_dir = (src_dir / Path(href).name).as_posix()
    return id_by_file.get(same_dir)


def update_graph_scores(catalog: dict, *, damping: float = 0.85, max_iter: int = 80, tol: float = 1e-7):
    """Recompute pagerank + inbound_count for every entry and write them in place.

    Citation graph edges come from two sources:
      1. Each entry's `related` field (explicit cross-references).
      2. Markdown links of the form `[Title](path.md)` inside the .md body that
         resolve to another catalog entry's file.

    Runs ~2300 file reads + iterative PageRank — single-digit seconds.
    """
    entries = catalog.get("entries", [])
    if not entries:
        return
    id_by_file = {e["file"]: e["id"] for e in entries}
    entry_ids = [e["id"] for e in entries]

    # Build adjacency: src -> {target_ids}
    out_adj: dict[str, set] = {eid: set() for eid in entry_ids}
    for e in entries:
        sid = e["id"]
        # Body markdown links
        md_path = ROOT / e["file"]
        if md_path.exists():
            try:
                text = md_path.read_text(encoding="utf-8", errors="ignore")
            except OSError:
                text = ""
            for m in _CITATION_LINK_RX.finditer(text):
                tid = _resolve_cite_target(e["file"], m.group(1), id_by_file)
                if tid and tid != sid:
                    out_adj[sid].add(tid)
        # `related` field
        for r in (e.get("related") or []):
            tid = r.get("id")
            if tid and tid in out_adj and tid != sid:
                out_adj[sid].add(tid)

    # Inbound counts + inbound adjacency for PageRank
    inbound_count: dict[str, int] = {eid: 0 for eid in entry_ids}
    inbound_adj: dict[str, list] = {eid: [] for eid in entry_ids}
    for src, targets in out_adj.items():
        for t in targets:
            inbound_count[t] += 1
            inbound_adj[t].append(src)

    # PageRank iteration with dangling-node mass redistribution
    N = len(entry_ids)
    rank = {eid: 1.0 / N for eid in entry_ids}
    out_deg = {eid: len(out_adj[eid]) for eid in entry_ids}
    base_const = (1.0 - damping) / N

    for _ in range(max_iter):
        dangling_mass = damping * sum(rank[eid] for eid in entry_ids if out_deg[eid] == 0) / N
        new_rank = {}
        for eid in entry_ids:
            inflow = sum(rank[src] / out_deg[src] for src in inbound_adj[eid] if out_deg[src] > 0)
            new_rank[eid] = base_const + dangling_mass + damping * inflow
        delta = sum(abs(new_rank[eid] - rank[eid]) for eid in entry_ids)
        rank = new_rank
        if delta < tol:
            break

    # Write back. Round pagerank to reduce JSON noise.
    for e in entries:
        eid = e["id"]
        e["inbound_count"] = inbound_count[eid]
        e["pagerank"] = round(rank[eid], 8)


def extract_title_from_md(file_path: Path) -> str | None:
    """Extract H1 title from .md file."""
    if not file_path.exists():
        return None
    try:
        with open(file_path, "r", encoding="utf-8") as f:
            for line in f:
                stripped = line.strip()
                if stripped.startswith("# ") and not stripped.startswith("## "):
                    return stripped[2:].strip()
    except (UnicodeDecodeError, OSError):
        pass
    return None


def extract_date_from_filename(filename: str) -> str:
    """Extract the filename's YYMMDD prefix as an ISO ``YYYY-MM-DD`` date.

    Returns ISO, not the raw prefix, because that is what lands in the entry's
    ``date`` field — see :func:`iso_from_yymmdd`. Callers that want the literal
    6-digit prefix (e.g. matching a ``(231012)`` citation token in prose) should
    slice the filename directly rather than un-formatting this.
    """
    m = re.match(r"(\d{6})", filename)
    return iso_from_yymmdd(m.group(1)) if m else ""


def detect_type_from_overview(file_path: Path) -> str:
    """Detect paper vs blog from the document's own shape.

    A document holds exactly one of `## Abstract` (paper) or `## Summary` (blog)
    (shared-reference.md -> Document Shape, set 2026-09-01). That heading is the primary
    signal. The `## Overview` probe below is the pre-2026-09-01 fallback, kept
    only for files that still carry that deleted section; without the primary
    check every document written under the current template fell through to the
    "blog" default.
    """
    if not file_path.exists():
        return "blog"
    try:
        with open(file_path, "r", encoding="utf-8") as f:
            for line in f:
                stripped = line.strip()
                if stripped == "## Abstract":
                    return "paper"
                if stripped == "## Summary":
                    return "blog"
    except (UnicodeDecodeError, OSError):
        return "blog"
    try:
        with open(file_path, "r", encoding="utf-8") as f:
            lines = []
            for i, line in enumerate(f):
                if i >= 25:
                    break
                lines.append(line)
    except (UnicodeDecodeError, OSError):
        return "blog"

    in_overview = False
    for line in lines:
        stripped = line.strip()
        if stripped == "## Overview":
            in_overview = True
            continue
        if in_overview and stripped.startswith("## "):
            break
        if not in_overview:
            continue
        if re.match(r"-\s*\*\*Venue\*\*:", stripped):
            return "paper"
        if re.match(r"-\s*\*\*Subjects?\*\*:", stripped):
            return "paper"
        if re.match(r"-\s*\*\*Author/Org\*\*:", stripped):
            return "blog"
    return "blog"


# ──────────────────────────────────────────────
# Legacy AGENTS.md parser (used by rebuild only)
# ──────────────────────────────────────────────

def parse_agents_md(category: str) -> list[dict]:
    """Parse AGENTS.md table rows into Tier 1 entry list.

    Deprecated — AGENTS.md tables removed. Returns [] when no table exists.
    Kept for rebuild backward compatibility.
    """
    agents_path = ROOT / category / "AGENTS.md"
    if not agents_path.exists():
        return []
    entries = []
    with open(agents_path, "r", encoding="utf-8") as f:
        lines = f.readlines()
    for line in lines:
        line = line.strip()
        if not line.startswith("|"):
            continue
        cells = [c.strip() for c in line.split("|")]
        cells = [c for c in cells if c]
        if len(cells) < 6:
            continue
        doc_type_raw = cells[0]
        if doc_type_raw == "paper":
            doc_type = "paper"
        elif doc_type_raw == "blog":
            doc_type = "blog"
        else:
            continue
        # AGENTS.md tables carry a bare YYMMDD; the catalog stores ISO.
        date_str = cells[1].strip()
        if re.fullmatch(r"\d{6}", date_str):
            date_str = iso_from_yymmdd(date_str)
        title = cells[2].strip()
        source = cells[3].strip()
        keywords_raw = cells[4].strip()
        file_cell = cells[5].strip()
        keywords = [k.strip() for k in keywords_raw.split(",") if k.strip()]
        file_match = re.search(r"\[.*?\]\((.*?)\)", file_cell)
        file_rel = file_match.group(1) if file_match else file_cell
        file_path = f"{category}/{file_rel}"
        file_stem = Path(file_rel).stem
        entry_id = f"{category}/{file_stem}"
        entries.append({
            "id": entry_id,
            "category": category,
            "type": doc_type,
            "date": date_str,
            "title": title,
            "source": source,
            "keywords": keywords,
            "file": file_path,
        })
    return entries


# ──────────────────────────────────────────────
# Subcommand: add
# ──────────────────────────────────────────────

def cmd_add(args):
    """Add a new entry to catalog.json from a .md file."""
    file_rel = args.file
    # Normalize: accept both "category/file.md" and just the path
    file_path = ROOT / file_rel
    if not file_path.exists():
        print(f"Error: {file_path} does not exist", file=sys.stderr)
        return 1

    parts = Path(file_rel).parts
    if len(parts) < 2:
        print(f"Error: file must be in category/filename.md format", file=sys.stderr)
        return 1

    category = parts[0]
    filename = parts[-1]
    file_stem = Path(filename).stem
    entry_id = f"{category}/{file_stem}"

    # Check for duplicate
    catalog = load_catalog()
    existing_ids = {e["id"] for e in catalog.get("entries", [])}
    if entry_id in existing_ids:
        print(f"Error: {entry_id} already exists in catalog.json", file=sys.stderr)
        return 1

    # Extract metadata
    title = extract_title_from_md(file_path) or file_stem
    date_str = extract_date_from_filename(filename)
    doc_type = detect_type_from_overview(file_path)
    tier2 = extract_overview(file_path)

    # Refuse re-adding a deliberately-removed doc (tombstone in removed.json).
    # Matches by entry id OR normalized URL (arXiv id), so a re-discovered paper
    # is blocked even if it lands at a different filename. --force overrides.
    removed = load_removed()
    tomb = find_tombstone(removed, entry_id, tier2["url"])
    if tomb and not getattr(args, "force", False):
        reason = f' — reason: "{tomb["reason"]}"' if tomb.get("reason") else ""
        print(f"Error: refusing to add {entry_id}.", file=sys.stderr)
        print(f"  This doc was deliberately removed on {tomb.get('date_removed', '?')}{reason}", file=sys.stderr)
        print(f"  (tombstoned in removed.json as id={tomb.get('id')!r}, url={tomb.get('url')!r}).", file=sys.stderr)
        print(f"  To re-add anyway: re-run `add` with --force, or delete its record from removed.json.", file=sys.stderr)
        return 1

    # Parse CLI args
    keywords = [k.strip() for k in args.keywords.split(",") if k.strip()] if args.keywords else []
    source = args.source or ""

    entry = {
        "id": entry_id,
        "category": category,
        "type": doc_type,
        "date": date_str,
        "title": title,
        "source": source,
        "keywords": keywords,
        "file": file_rel,
        # Tier 2
        "authors": tier2["authors"],
        "url": tier2["url"],
        "subjects": tier2["subjects"],
        "topics": tier2["topics"],
        # Tier 3 (null until curate)
        "difficulty": None,
        "theme_fit": None,
        "rigor_or_depth": None,
        "novelty": None,
        "verdict": None,
        # User pin — above curate, set only via `star`/`unstar` (never by curate).
        "starred": False,
        "star_note": None,
        # Tier 4 (empty list until relate)
        "related": [],
    }

    catalog["entries"].append(entry)
    save_catalog(catalog)

    # Forced re-add of a tombstoned doc: clear its tombstone so the ledger and
    # catalog don't disagree (the doc is registered again).
    if tomb:
        removed["removed"] = [r for r in removed.get("removed", []) if r is not tomb]
        save_removed(removed)
        print(f"  (cleared tombstone for {tomb.get('id')} from removed.json)", file=sys.stderr)

    print(f"Added: {entry_id} ({doc_type}, {title})", file=sys.stderr)
    return 0


# ──────────────────────────────────────────────
# Subcommand: rm
# ──────────────────────────────────────────────

def _delete_doc_file(rel_path: str) -> str:
    """Delete a catalog entry's .md file, git-tracked or not.

    Lives inside `cmd_rm` (and therefore inside `catalog_lock`) rather than in the
    caller, because removing a document is one act with two halves — the file and the
    catalog row — and a caller that does the halves separately leaves a window where
    the two disagree. `check` reads that window and reports a real inconsistency that
    is actually someone else's operation in progress, which is indistinguishable from
    a genuine defect. `cmd_mv` already owns its `git mv` for the same reason.

    Idempotent: an already-absent file is not an error, so a caller that still deletes
    the file itself, or a re-run after an interrupted removal, both complete cleanly.
    """
    abs_path = ROOT / rel_path
    if not abs_path.exists():
        return "already absent"
    tracked = subprocess.run(["git", "rm", "-q", "-f", "--", rel_path],
                             cwd=ROOT, capture_output=True)
    if tracked.returncode == 0:
        return "git rm"
    abs_path.unlink(missing_ok=True)
    return "unlinked (untracked)"


def cmd_rm(args):
    """Remove an entry from catalog.json by id, also clean inbound related refs."""
    reason = _check_reason_english(getattr(args, "reason", None))  # before any write
    target_id = args.id
    catalog = load_catalog()
    entries = catalog.get("entries", [])

    target = next((e for e in entries if e["id"] == target_id), None)
    if target is None:
        print(f"Error: {target_id} not found in catalog.json", file=sys.stderr)
        return 1

    if target.get("starred") and not args.force:
        note = f' (note: "{target["star_note"]}")' if target.get("star_note") else ""
        print(f"Error: {target_id} is ⭐ STARRED (user-protected){note}.", file=sys.stderr)
        print("  unstar it first, or re-run with --force to remove anyway.", file=sys.stderr)
        return 1

    new_entries = [e for e in entries if e["id"] != target_id]

    # Clean inbound related references from remaining entries
    inbound_count = 0
    for entry in new_entries:
        related = entry.get("related") or []
        filtered = [r for r in related if r.get("id") != target_id]
        if len(filtered) < len(related):
            inbound_count += len(related) - len(filtered)
            entry["related"] = filtered

    # The file goes first, and the order is deliberate. Interrupted after this and
    # before the save, a re-run finds the entry still in the catalog and an already-gone
    # file, and completes — whereas saving first and dying leaves an orphan file whose
    # entry (and now tombstone) are gone, so recovery needs `add --force`.
    file_rel = target.get("file") or f"{target_id}.md"
    file_note = _delete_doc_file(file_rel)

    catalog["entries"] = new_entries
    save_catalog(catalog)

    # Tombstone: record in removed.json so `add` refuses to re-register this doc
    # later (e.g. if nightly discovery re-surfaces the same arXiv paper). Keyed by id +
    # URL; the ledger is de-duped by id so re-removing updates in place.
    removed = load_removed()
    removed["removed"] = [r for r in removed.get("removed", []) if r.get("id") != target_id]
    removed["removed"].append({
        "id": target_id,
        "url": target.get("url") or "",
        "title": target.get("title") or "",
        "date_removed": _today_yymmdd(),
        "reason": reason,
    })
    save_removed(removed)

    msg = f"Removed: {target_id} ({file_note})"
    if inbound_count:
        msg += f" (cleaned {inbound_count} inbound related refs)"
    msg += " — tombstoned in removed.json"
    print(msg, file=sys.stderr)
    return 0


# ──────────────────────────────────────────────
# Subcommand: tombstone
# ──────────────────────────────────────────────

def cmd_tombstone(args):
    """Tombstone a NEVER-ADDED candidate (e.g. a daily REVIEW/REMOVE reject).

    Unlike `rm` (which requires a live catalog entry to remove), this writes a
    tombstone record straight to removed.json keyed by url/title. The daily-news
    nightly dedup gate (`classify-batch`) matches re-discovered candidates against the
    ledger by normalized url/title — NOT by catalog membership — so a hand-written
    record here makes the gate classify future re-discoveries as 'tombstoned'
    (cut before the expensive curate stage). Use it for candidates that discovery
    keeps re-surfacing but that we've decided not to add. Reversible: the doc still
    shows as a one-line TOMBSTONED entry each scan, and `add --force` clears it.

    De-duped by url (then title) so re-running updates the record in place.
    """
    reason = _check_reason_english(args.reason)  # before any write
    url = (args.url or "").strip()
    title = (args.title or "").strip()
    if not url and not title:
        print("Error: provide at least --url or --title — the gate matches on these "
              "(id alone is not enough; it is display-only).", file=sys.stderr)
        return 1

    url_key = _norm_url(url) if url else None
    title_key = _norm_title(title) if title else None

    def _matches(r):
        if url_key and _norm_url(r.get("url")) == url_key:
            return True
        if title_key and _norm_title(r.get("title")) == title_key:
            return True
        return False

    removed = load_removed()
    prior = next((r for r in removed.get("removed", []) if _matches(r)), None)
    removed["removed"] = [r for r in removed.get("removed", []) if not _matches(r)]

    # id is display-only (shown in the TOMBSTONED report line). Prefer an explicit
    # --id; else reuse a prior record's id; else derive a kebab slug from the title.
    entry_id = (args.id or "").strip() or (prior.get("id") if prior else "")
    if not entry_id:
        slug = re.sub(r"[^a-z0-9]+", "-", (title or url).lower()).strip("-") or "untitled"
        entry_id = f"rejected/{slug}"

    removed["removed"].append({
        "id": entry_id,
        "url": url or (prior.get("url") if prior else "") or "",
        "title": title or (prior.get("title") if prior else "") or "",
        "date_removed": _today_yymmdd(),
        "reason": reason,
    })
    save_removed(removed)

    verb = "Updated tombstone" if prior else "Tombstoned"
    print(f"{verb}: id={entry_id!r} url={url or '(none)'} title={title or '(none)'}", file=sys.stderr)
    print("  → nightly dedup gate will now classify re-discoveries as "
          "'tombstoned' (no curate). Clear later with `add --force` or by editing removed.json.",
          file=sys.stderr)
    return 0


# ──────────────────────────────────────────────
# Subcommand: mv
# ──────────────────────────────────────────────

_MV_LINK_RE = re.compile(r"(\[[^\]]*\]\()([^)]+\.md)(\))")
_MV_SKIP_DIRS = {".git", "__pycache__", "scripts", "daily_check"}


def _mv_repo_mentions(old_rel: str) -> list:
    """(repo-relative path, line number) for every line outside the unit naming the old path.

    The product's documents name a research file as a repo-relative plain path
    (`docs/research/nl2sql/X.md`), never as a relative link, so a move is found there by
    its path string. `mv` reports these and the mover fixes them in the same change.
    """
    needle = f"{ROOT.relative_to(REPO).as_posix()}/{old_rel}"
    hits = []
    candidates = [REPO / "README.md", REPO / "AGENTS.md", REPO / "CLAUDE.md"] + sorted((REPO / "docs").rglob("*.md"))
    for path in candidates:
        if not path.is_file() or path.is_relative_to(ROOT):
            continue
        try:
            lines = path.read_text(encoding="utf-8").splitlines()
        except Exception:
            continue
        rel = path.relative_to(REPO)
        hits.extend((str(rel), i) for i, line in enumerate(lines, start=1) if needle in line)
    return hits


def _mv_iter_link_files():
    """All .md files whose links `mv` must keep correct: the whole unit (AGENTS.md
    included) and the unit's skills under the repository's .claude/skills/ — mover
    pays everywhere."""
    for path in ROOT.rglob("*.md"):
        rel_parts = path.relative_to(ROOT).parts
        if any(p in _MV_SKIP_DIRS for p in rel_parts):
            continue
        yield path
    yield from unit_skill_files()


def _mv_rewrite_links(files, old_abs: Path, new_abs: Path) -> list:
    """In each file, rewrite every markdown link that resolves to old_abs so it
    points at new_abs (relative to the file). Resolution-based — no false positives.
    Returns list of (display_path, n_links) actually rewritten."""
    touched = []
    for path in files:
        if path == new_abs:
            continue  # the moved file itself is handled separately
        try:
            text = path.read_text(encoding="utf-8")
        except Exception:
            continue

        count = 0

        def _sub(m):
            nonlocal count
            target = m.group(2)
            if target.startswith(("http://", "https://", "#")):
                return m.group(0)
            try:
                resolved = (path.parent / target).resolve()
            except Exception:
                return m.group(0)
            if resolved != old_abs:
                return m.group(0)
            count += 1
            return m.group(1) + os.path.relpath(new_abs, path.parent) + m.group(3)

        new_text = _MV_LINK_RE.sub(_sub, text)
        if count:
            path.write_text(new_text, encoding="utf-8")
            touched.append((os.path.relpath(path, ROOT), count))
    return touched


def _mv_rewrite_own_links(new_abs: Path, old_dir: Path) -> int:
    """The moved file's own relative links resolved against its OLD directory.
    Re-anchor every link that pointed at an existing file so it still resolves
    from the new location."""
    text = new_abs.read_text(encoding="utf-8")
    count = 0

    def _sub(m):
        nonlocal count
        target = m.group(2)
        if target.startswith(("http://", "https://", "#")):
            return m.group(0)
        try:
            resolved = (old_dir / target).resolve()
        except Exception:
            return m.group(0)
        if not resolved.exists():
            return m.group(0)  # already-dangling link: leave as-is (stale-by-design)
        new_target = os.path.relpath(resolved, new_abs.parent)
        if new_target == target:
            return m.group(0)
        count += 1
        return m.group(1) + new_target + m.group(3)

    new_text = _MV_LINK_RE.sub(_sub, text)
    if count:
        new_abs.write_text(new_text, encoding="utf-8")
    return count


def cmd_mv(args):
    """Move/rename an entry's .md file: git mv + catalog (id/file/category/
    )+ inbound related[] ids + inbound markdown links repo-wide
    + the moved file's own outbound links. Verifies at the end, then reports the
    lines elsewhere in the repository that still name the old path."""
    old_rel = args.old.strip("/")
    new_rel = args.new.strip("/")
    old_abs = (ROOT / old_rel).resolve()
    new_abs = (ROOT / new_rel).resolve()

    # ── validate
    if not old_abs.exists():
        print(f"Error: {old_rel} does not exist", file=sys.stderr)
        return 1
    if new_abs.exists():
        print(f"Error: {new_rel} already exists", file=sys.stderr)
        return 1
    new_parts = Path(new_rel).parts
    if len(new_parts) < 2 or new_parts[0] not in CATEGORIES:
        print(f"Error: new path must be <category>/<file>.md with category in {CATEGORIES}", file=sys.stderr)
        return 1

    catalog = load_catalog()
    entry = next((e for e in catalog.get("entries", []) if e["file"] == old_rel), None)
    if entry is None:
        if any(d["file"] == old_rel for d in (catalog.get("competitor_docs") or [])):
            print("Error: competitor_docs entries are not supported by mv (handle manually)", file=sys.stderr)
        else:
            print(f"Error: {old_rel} is not a catalog entry (move manually, mover pays)", file=sys.stderr)
        return 1

    old_id = entry["id"]
    new_category = new_parts[0]
    new_id = f"{new_category}/{Path(new_rel).stem}"
    if any(e["id"] == new_id for e in catalog["entries"] if e is not entry):
        print(f"Error: id {new_id} already exists in catalog", file=sys.stderr)
        return 1

    # ── 1. git mv
    subprocess.run(["git", "mv", old_rel, new_rel], cwd=ROOT, check=True)

    # ── 2. catalog: entry + inbound related ids
    entry["id"] = new_id
    entry["file"] = new_rel
    entry["category"] = new_category
    related_updates = 0
    for e in catalog["entries"]:
        for r in (e.get("related") or []):
            if r.get("id") == old_id:
                r["id"] = new_id
                related_updates += 1
    save_catalog(catalog)

    # ── 3. inbound markdown links (the unit and its skills)
    touched = _mv_rewrite_links(_mv_iter_link_files(), old_abs, new_abs)
    # ── 4. the moved file's own outbound links
    own = _mv_rewrite_own_links(new_abs, old_abs.parent)

    # ── 5. verify: nothing may still resolve to the old path
    leftovers = []
    for path in _mv_iter_link_files():
        try:
            text = path.read_text(encoding="utf-8")
        except Exception:
            continue
        for m in _MV_LINK_RE.finditer(text):
            target = m.group(2)
            if target.startswith(("http://", "https://", "#")):
                continue
            try:
                if (path.parent / target).resolve() == old_abs:
                    leftovers.append(str(path))
            except Exception:
                pass

    print(f"Moved: {old_id} → {new_id}", file=sys.stderr)
    print(f"  catalog: file/category updated, {related_updates} inbound related refs rewritten", file=sys.stderr)
    print(f"  inbound links rewritten: {sum(n for _, n in touched)} across {len(touched)} files", file=sys.stderr)
    for display, n in touched:
        print(f"    {display} ({n})", file=sys.stderr)
        if display.endswith("AGENTS.md"):
            print(f"      ^ AGENTS.md progression-line item *relocation* (which line it belongs to) is a manual judgment", file=sys.stderr)
    print(f"  own outbound links re-anchored: {own}", file=sys.stderr)
    mentions = _mv_repo_mentions(old_rel)
    if mentions:
        print(f"  the repository names the old path on {len(mentions)} lines outside the unit — fix them in this change:", file=sys.stderr)
        for rel, n in mentions:
            print(f"    {rel}:{n}", file=sys.stderr)
    if leftovers:
        print(f"  WARNING: {len(leftovers)} links still resolve to the old path: {leftovers}", file=sys.stderr)
        return 1
    print("  verify: OK (no remaining links to old path). "
          "Run scripts/validate_catalog.py + cleanup_dangling_refs.py --check for the full ritual.", file=sys.stderr)
    return 0


# ──────────────────────────────────────────────
# Subcommand: curate
# ──────────────────────────────────────────────

def cmd_curate(args):
    """Update Tier 3 fields for an entry."""
    target_id = args.id
    catalog = load_catalog()

    if args.verdict == "STAR":
        print("Error: STAR is set only by `star` (explicit user command), never by curate.",
              file=sys.stderr)
        return 1

    found = False
    starred = False
    for entry in catalog.get("entries", []):
        if entry["id"] == target_id:
            entry["difficulty"] = args.difficulty
            entry["theme_fit"] = args.theme_fit
            entry["rigor_or_depth"] = args.rigor
            entry["novelty"] = args.novelty
            starred = entry.get("verdict") == "STAR"
            prev = entry.get("curate_verdict") if starred else entry.get("verdict")
            # "Lower" is a move *down* VERDICT_ORDER; an ungraded entry has no direction.
            lowered = (prev in VERDICT_ORDER and args.verdict in VERDICT_ORDER
                       and VERDICT_ORDER.index(args.verdict) > VERDICT_ORDER.index(prev))
            if lowered and not args.reason:
                print(f"Error: {target_id} {prev} -> {args.verdict} is a downgrade; "
                      f"pass --reason (and --triggered-by for a displacement re-judgment) "
                      f"so the move leaves a trace.", file=sys.stderr)
                return 1
            if starred:
                # STAR outranks curate: record the matrix result underneath, don't demote.
                entry["curate_verdict"] = args.verdict
            else:
                entry["verdict"] = args.verdict
            if args.reason and prev != args.verdict:
                rec = {"date": datetime.now().strftime("%Y-%m-%d"),
                       "from": prev, "to": args.verdict, "reason": args.reason}
                if args.triggered_by:
                    rec["triggered_by"] = args.triggered_by
                entry.setdefault("verdict_history", []).append(rec)
            found = True
            break

    if not found:
        print(f"Error: {target_id} not found in catalog.json", file=sys.stderr)
        return 1

    # curate only updates verdict/difficulty — citation graph unchanged.
    save_catalog(catalog, skip_graph=True)
    if starred:
        print(f"Curated: {target_id} → curate:{args.verdict} (L={args.difficulty}) "
              f"— tier stays ⭐ STAR (user-set)", file=sys.stderr)
    else:
        print(f"Curated: {target_id} → {args.verdict} (L={args.difficulty})", file=sys.stderr)
    return 0


# ──────────────────────────────────────────────
# Subcommand: star / unstar
# ──────────────────────────────────────────────

def cmd_star(args):
    """Promote an entry to the user-protected ⭐ STARRED tier (above curate).

    This is the ONLY promotion path — curate never sets `starred`. Starred
    entries are protected from `rm` (require --force).
    """
    target_id = args.id
    catalog = load_catalog()

    for entry in catalog.get("entries", []):
        if entry["id"] == target_id:
            was = entry.get("verdict")
            if was != "STAR":
                # Stash curate's verdict so unstar can put it back and reports can still
                # show what the matrix said underneath.
                entry["curate_verdict"] = was
            entry["starred"] = True
            entry["verdict"] = "STAR"
            if args.note is not None:
                entry["star_note"] = args.note
            save_catalog(catalog, skip_graph=True)
            note = f' — "{entry["star_note"]}"' if entry.get("star_note") else ""
            under = f" (curate: {entry['curate_verdict']})" if entry.get("curate_verdict") else ""
            print(f"Starred: {target_id} ⭐ STAR{under}{note}", file=sys.stderr)
            return 0

    print(f"Error: {target_id} not found in catalog.json", file=sys.stderr)
    return 1


def cmd_verify(args):
    """Record a source-fidelity verdict on an entry.

    No skill calls this any more (verify-source-docs was deleted 2026-09-01). Left in place so a
    hand-run source check has somewhere to land rather than inventing a second record.

    The verdict is catalog-only — it is not re-derivable from the .md body, so this is the
    single place it exists. `rebuild` carries VERIFICATION_FIELDS across explicitly.
    """
    valid = ["VERIFIED", "COMPLEMENTED", "CORRECTED", "FETCH_FAILED", "PARTIAL"]
    if args.status not in valid:
        print(f"Error: --status must be one of {'/'.join(valid)}", file=sys.stderr)
        return 1
    date = args.date or datetime.now(timezone(timedelta(hours=9))).strftime("%Y-%m-%d")

    with catalog_lock():
        catalog = load_catalog()
        for entry in catalog.get("entries", []):
            if entry["id"] == args.id or entry.get("file") == args.id:
                entry["verification_status"] = args.status
                entry["verification_date"] = date
                save_catalog(catalog, skip_graph=True)
                print(f"Verified: {entry['id']} — {args.status} ({date})", file=sys.stderr)
                return 0
    print(f"Error: {args.id} not found in catalog.json", file=sys.stderr)
    return 1


def cmd_unstar(args):
    """Remove the ⭐ STARRED protection from an entry."""
    target_id = args.id
    catalog = load_catalog()

    for entry in catalog.get("entries", []):
        if entry["id"] == target_id:
            if not entry.get("starred"):
                print(f"Note: {target_id} was not starred — nothing to do.", file=sys.stderr)
                return 0
            entry["starred"] = False
            entry["star_note"] = None
            # Demote back to whatever curate last said; None means never curated.
            entry["verdict"] = entry.get("curate_verdict")
            entry["curate_verdict"] = None
            save_catalog(catalog, skip_graph=True)
            back = entry["verdict"] or "uncurated"
            print(f"Unstarred: {target_id} → {back}", file=sys.stderr)
            return 0

    print(f"Error: {target_id} not found in catalog.json", file=sys.stderr)
    return 1


# ──────────────────────────────────────────────
# Subcommand: rebuild
# ──────────────────────────────────────────────

def cmd_rebuild(args):
    """Full rebuild: .md files + existing CLI-added entries + Tier 2/3 enrichment.

    AGENTS.md tables no longer exist; rebuild relies on CLI-added entries + .md file scanning.
    parse_agents_md() returns [] for all categories, so Phase 1 effectively produces nothing.
    """
    # Load existing catalog for Tier 3/4 preservation and CLI-added entries
    existing_catalog = load_catalog()
    existing_tier3 = {}
    existing_related = {}
    existing_verification = {}
    existing_starred = {}
    existing_history = {}
    existing_by_id = {}
    for entry in existing_catalog.get("entries", []):
        eid = entry.get("id")
        if eid:
            existing_by_id[eid] = entry
            if any(entry.get(k) is not None for k in TIER3_FIELDS):
                existing_tier3[eid] = {k: entry.get(k) for k in TIER3_FIELDS}
            if entry.get("related"):
                existing_related[eid] = entry.get("related")
            if entry.get("verification_status"):
                existing_verification[eid] = {k: entry.get(k) for k in VERIFICATION_FIELDS}
            if entry.get("starred"):
                existing_starred[eid] = {k: entry.get(k) for k in STARRED_FIELDS}
            if entry.get("verdict_history"):
                existing_history[eid] = entry.get("verdict_history")

    # Phase 1: Parse AGENTS.md tables (legacy source)
    agents_ids = set()
    agents_entries = []
    for category in CATEGORIES:
        print(f"Processing {category}...", file=sys.stderr)
        tier1_entries = parse_agents_md(category)
        for entry in tier1_entries:
            agents_ids.add(entry["id"])
            agents_entries.append(entry)

    # Phase 2: Preserve CLI-added entries not in AGENTS.md
    cli_added = []
    for eid, entry in existing_by_id.items():
        if eid not in agents_ids:
            cli_added.append(entry)

    # Phase 3: Build final entries — enrich with Tier 2 + restore Tier 3
    all_entries = []

    for entry in agents_entries:
        md_path = ROOT / entry["file"]
        tier2 = extract_overview(md_path)
        entry["authors"] = tier2["authors"]
        entry["url"] = tier2["url"]
        entry["subjects"] = tier2["subjects"]
        entry["topics"] = tier2["topics"]

        eid = entry["id"]
        if eid in existing_tier3:
            for k in TIER3_FIELDS:
                entry[k] = existing_tier3[eid].get(k)
        else:
            for k in TIER3_FIELDS:
                entry[k] = None

        entry["related"] = existing_related.get(eid, [])
        for k in VERIFICATION_FIELDS:
            entry[k] = existing_verification.get(eid, {}).get(k)
        if eid in existing_history:
            entry["verdict_history"] = existing_history[eid]
        # A star is user intent, never re-derivable from the .md — restore it *after* the
        # TIER3 copy above, since it owns `verdict` while set.
        if eid in existing_starred:
            for k in STARRED_FIELDS:
                entry[k] = existing_starred[eid].get(k)
            entry["verdict"] = "STAR"

        all_entries.append(entry)

    # CLI-added entries: re-extract Tier 2, preserve Tier 3/4
    for entry in cli_added:
        md_path = ROOT / entry["file"]
        tier2 = extract_overview(md_path)
        entry["authors"] = tier2["authors"]
        entry["url"] = tier2["url"]
        entry["subjects"] = tier2["subjects"]
        entry["topics"] = tier2["topics"]
        # Tier 3/4 and VERIFICATION_FIELDS already preserved in the entry — these are the
        # same objects taken from existing_by_id, so they carry their catalog-only fields.
        if "related" not in entry:
            entry["related"] = []
        all_entries.append(entry)

    catalog = {
        "version": 1,
        "generated_at": None,
        "stats": {},
        "entries": all_entries,
    }
    # Preserve competitor_docs through rebuild — these aren't reconstructed from .md scanning,
    # they're maintained as a separate top-level field with a product-snapshot schema.
    if "competitor_docs" in existing_catalog:
        catalog["competitor_docs"] = existing_catalog["competitor_docs"]
    save_catalog(catalog)

    print(f"\ncatalog.json rebuilt: {len(all_entries)} entries ({len(agents_entries)} from AGENTS.md, {len(cli_added)} CLI-added)", file=sys.stderr)
    return 0


# ──────────────────────────────────────────────
# Subcommand: check
# ──────────────────────────────────────────────

def cmd_check(args):
    """Check consistency: every catalog entry has a .md file on disk."""
    if not CATALOG_PATH.exists():
        print("catalog.json not found. Run 'rebuild' to generate.", file=sys.stderr)
        return 1

    catalog = load_catalog()
    entries = catalog.get("entries", [])
    competitor_docs = catalog.get("competitor_docs") or []

    missing_files = []
    for entry in entries:
        md_path = ROOT / entry["file"]
        if not md_path.exists():
            missing_files.append(entry["file"])
    for doc in competitor_docs:
        md_path = ROOT / doc["file"]
        if not md_path.exists():
            missing_files.append(doc["file"])

    # Check for .md files in categories that are not in catalog
    catalog_files = {e["file"] for e in entries}
    catalog_files |= {d["file"] for d in competitor_docs}
    orphan_files = []
    for category in CATEGORIES:
        cat_dir = ROOT / category
        if not cat_dir.exists():
            continue
        for md_file in sorted(cat_dir.glob("*.md")):
            if md_file.name == "AGENTS.md":
                continue
            rel = f"{category}/{md_file.name}"
            if rel not in catalog_files:
                orphan_files.append(rel)

    # Scan competitors/<vendor>/*.md for orphans against competitor_docs
    competitors_root = ROOT / COMPETITORS_DIR
    if competitors_root.exists():
        for md_file in sorted(competitors_root.glob("*/*.md")):
            rel = str(md_file.relative_to(ROOT))
            if rel not in catalog_files:
                orphan_files.append(rel)

    issues = len(missing_files) + len(orphan_files)

    if issues == 0:
        print(f"OK — catalog.json is consistent ({len(entries)} entries)", file=sys.stderr)
        return 0

    print(f"Found {issues} inconsistencies:\n", file=sys.stderr)

    if orphan_files:
        print(f"  .md files NOT in catalog.json ({len(orphan_files)}):", file=sys.stderr)
        for fp in orphan_files:
            print(f"    + {fp}", file=sys.stderr)
        print(file=sys.stderr)

    if missing_files:
        print(f"  In catalog.json but .md file missing ({len(missing_files)}):", file=sys.stderr)
        for fp in sorted(missing_files):
            print(f"    ! {fp}", file=sys.stderr)
        print(file=sys.stderr)

    return 1


# ──────────────────────────────────────────────
# Subcommand: exists
# ──────────────────────────────────────────────

def cmd_exists(args):
    """Check if a document already exists in catalog.json by title or URL substring match."""
    query = args.query.lower()
    catalog = load_catalog()
    matches = []

    for entry in catalog.get("entries", []):
        # Match against title
        if query in entry.get("title", "").lower():
            matches.append(entry)
            continue
        # Match against URL
        if entry.get("url") and query in entry["url"].lower():
            matches.append(entry)
            continue
        # Match against id (category/filename_stem)
        if query in entry.get("id", "").lower():
            matches.append(entry)
            continue

    if not matches:
        print(f"No match for: {args.query}", file=sys.stderr)
        return 1

    print(f"Found {len(matches)} match(es):", file=sys.stderr)
    for m in matches:
        star = "⭐ " if m.get("starred") else ""
        print(f"  {star}{m['id']} | {m['type']} | {m['title']}{render_tier(m)}", file=sys.stderr)
    return 0


# ──────────────────────────────────────────────
# Subcommand: classify-batch
# ──────────────────────────────────────────────

def cmd_classify_batch(args):
    """Classify daily-news candidate JSONs as new / duplicate / tombstoned.

    Deterministic pre-verdict gate for ``daily_check.sh gate``. Reads every ``*.json``
    candidate in the given directory, loads catalog + removed.json ONCE, and
    emits a JSON map ``{filename: {status, ...}}`` to stdout.

    Conservative by design — only HIGH-confidence matches are flagged:
      - exact arXiv-id/url match via _norm_url (collapses abs/pdf/v1/v2),
      - exact normalized-title equality via _norm_title,
      - arXiv-id substring fallback (rescues entries whose url field is mislabeled,
        e.g. a non-URL link-text label that leaves catalog `url` empty).
    Anything uncertain stays ``new`` so the curate stage remains the backstop.
    Precedence: live catalog (duplicate), then removed.json (tombstoned), then the
    judged records ``daily_check/_judged.json`` (judged), then the pending approval queue
    ``daily_check/_staged/`` (staged). A draft waiting for a person's verdict is registered
    nowhere, and a judged one is registered only on its PR branch until that PR merges —
    the night reads ``main``'s ledgers — so without these two indexes the same paper is
    re-drafted every night until it is judged and merged. Both live on the state branch
    (``pop_daily_queue.py``).

    Tombstone sightings (``--record-reappearance``) are written to
    ``daily_check/_reappeared.json`` on the state branch, not to removed.json: the night
    writes nothing to ``main``. The later of the two dates is the one compared.
    """
    cand_dir = Path(args.dir)
    catalog = load_catalog()
    removed = load_removed()

    # Pre-index catalog + tombstones by url_key / title_key (first match wins).
    cat_by_url, cat_by_title = {}, {}
    for e in catalog.get("entries", []):
        uk = _norm_url(e.get("url"))
        if uk:
            cat_by_url.setdefault(uk, e)
        tk = _norm_title(e.get("title"))
        if tk:
            cat_by_title.setdefault(tk, e)
    rem_by_url, rem_by_title = {}, {}
    for r in removed.get("removed", []):
        uk = _norm_url(r.get("url"))
        if uk:
            rem_by_url.setdefault(uk, r)
        tk = _norm_title(r.get("title"))
        if tk:
            rem_by_title.setdefault(tk, r)
    daily = ROOT / "daily_check"
    sightings_path = daily / "_reappeared.json"
    try:
        sightings = json.loads(sightings_path.read_text(encoding="utf-8")) if sightings_path.exists() else {}
    except Exception:
        sightings = {}
    judged_by_url, judged_by_title = {}, {}
    jpath = daily / "_judged.json"
    try:
        judged = json.loads(jpath.read_text(encoding="utf-8")).get("judged", {}) if jpath.exists() else {}
    except Exception:
        judged = {}
    for jkey, j in judged.items():
        uk = _norm_url(j.get("url"))
        if uk:
            judged_by_url.setdefault(uk, (jkey, j))
        tk = _norm_title(j.get("title"))
        if tk:
            judged_by_title.setdefault(tk, (jkey, j))
    staged_by_url, staged_by_title = {}, {}
    staged_dir = daily / "_staged"
    if staged_dir.is_dir():
        for mf in sorted(staged_dir.glob("*/*.meta.json")):
            stem = mf.name[: -len(".meta.json")]
            if not (mf.parent / f"{stem}.md").exists():
                continue
            try:
                meta = json.loads(mf.read_text(encoding="utf-8"))
            except Exception:
                continue
            key = f"{mf.parent.name}/{stem}"
            uk = _norm_url(meta.get("url"))
            if uk:
                staged_by_url.setdefault(uk, key)
            tk = _norm_title(meta.get("title"))
            if tk:
                staged_by_title.setdefault(tk, key)

    entries = catalog.get("entries", [])
    out = {}
    for cf in sorted(cand_dir.glob("*.json")):
        try:
            cand = json.loads(cf.read_text(encoding="utf-8"))
        except Exception:
            out[cf.name] = {"status": "new"}
            continue
        arxiv_id = (cand.get("arxiv_id") or "").strip()
        url = cand.get("url") or (f"https://arxiv.org/abs/{arxiv_id}" if arxiv_id else "")
        url_key = _norm_url(url)
        title_key = _norm_title(cand.get("title"))

        # (A) catalog duplicate — high-confidence
        match = None
        if url_key and url_key in cat_by_url:
            match = cat_by_url[url_key]
        elif title_key and title_key in cat_by_title:
            match = cat_by_title[title_key]
        elif arxiv_id:
            for e in entries:
                if arxiv_id in (e.get("url") or "") or arxiv_id in e.get("id", "") or arxiv_id in e.get("title", ""):
                    match = e
                    break
        if match is not None:
            out[cf.name] = {"status": "duplicate", "match_id": match.get("id"),
                            "match_title": match.get("title")}
            continue

        # (B) tombstone (removed.json)
        rec = None
        if url_key and url_key in rem_by_url:
            rec = rem_by_url[url_key]
        elif title_key and title_key in rem_by_title:
            rec = rem_by_title[title_key]
        if rec is not None:
            out[cf.name] = {"status": "tombstoned", "match_id": rec.get("id"),
                            "reason": rec.get("reason", ""), "date_removed": rec.get("date_removed", "?"),
                            "last_reappeared": max(rec.get("last_reappeared", "") or "",
                                                   sightings.get(rec.get("id") or "", ""))}
            continue

        # (B') judged in the approval queue, its PR not merged yet
        jhit = None
        if url_key and url_key in judged_by_url:
            jhit = judged_by_url[url_key]
        elif title_key and title_key in judged_by_title:
            jhit = judged_by_title[title_key]
        if jhit is not None:
            jkey, j = jhit
            out[cf.name] = {"status": "judged", "match_id": j.get("id") or jkey, "outcome": j.get("outcome", ""),
                            "branch": j.get("branch", ""), "reason": j.get("reason", ""),
                            "date_judged": j.get("judged", "?")}
            continue

        # (C) already drafted and waiting in the approval queue
        skey = None
        if url_key and url_key in staged_by_url:
            skey = staged_by_url[url_key]
        elif title_key and title_key in staged_by_title:
            skey = staged_by_title[title_key]
        if skey is not None:
            out[cf.name] = {"status": "staged", "match_id": skey}
            continue

        # (D) new → leave for curate
        out[cf.name] = {"status": "new"}

    # Optionally stamp `last_reappeared` on every matched tombstone (opt-in, daily-news only).
    # The returned map carries the *pre-stamp* value so the caller can tell a first/after-gap
    # reappearance (surface for reconsideration) from a recent repeat (collapse to a count line).
    stamp_date = getattr(args, "record_reappearance", None)
    if stamp_date:
        matched_ids = {v.get("match_id") for v in out.values()
                       if v.get("status") == "tombstoned" and v.get("match_id")}
        if matched_ids:
            for mid in matched_ids:
                sightings[mid] = stamp_date
            daily.mkdir(parents=True, exist_ok=True)
            sightings_path.write_text(json.dumps(sightings, ensure_ascii=False, indent=1, sort_keys=True) + "\n",
                                      encoding="utf-8")

    print(json.dumps(out, ensure_ascii=False, indent=2))
    return 0


# ──────────────────────────────────────────────
# Subcommand: list
# ──────────────────────────────────────────────

def cmd_list(args):
    """List catalog entries with optional filters. Output: JSON array to stdout."""
    catalog = load_catalog()
    entries = catalog.get("entries", [])

    # Apply filters
    if args.category:
        entries = [e for e in entries if e.get("category") == args.category]
    if args.type:
        entries = [e for e in entries if e.get("type") == args.type]
    if args.verdict:
        entries = [e for e in entries if e.get("verdict") == args.verdict]
    if args.difficulty:
        entries = [e for e in entries if e.get("difficulty") == args.difficulty]
    if getattr(args, "starred", False):
        entries = [e for e in entries if e.get("starred")]
    if args.has_tier3:
        entries = [e for e in entries if e.get("verdict") is not None]
    if args.no_tier3:
        entries = [e for e in entries if e.get("verdict") is None]
    if getattr(args, "verification_status", None):
        # "unverified" is the absence of the field, not a stored value — the outstanding
        # worklist is exactly this query, so it has to be expressible.
        want = args.verification_status
        if want == "unverified":
            entries = [e for e in entries if not e.get("verification_status")]
        else:
            entries = [e for e in entries if e.get("verification_status") == want]
    if getattr(args, "min_inbound", None) is not None:
        entries = [e for e in entries if (e.get("inbound_count") or 0) >= args.min_inbound]
    if getattr(args, "max_inbound", None) is not None:
        entries = [e for e in entries if (e.get("inbound_count") or 0) <= args.max_inbound]

    sort_mode = getattr(args, "sort", "date") or "date"
    if sort_mode == "pagerank":
        entries.sort(key=lambda e: -(e.get("pagerank") or 0))
    elif sort_mode == "inbound":
        entries.sort(key=lambda e: -(e.get("inbound_count") or 0))
    else:
        entries.sort(key=sortable_date)

    json.dump(entries, sys.stdout, ensure_ascii=False, indent=2)
    print(f"\n{len(entries)} entries", file=sys.stderr)
    return 0


# ──────────────────────────────────────────────
# Subcommand: search
# ──────────────────────────────────────────────

def cmd_search(args):
    """Search catalog entries by keyword. Output: JSON array to stdout, ranked by relevance."""
    query_terms = args.query.lower().split()
    catalog = load_catalog()
    entries = catalog.get("entries", [])

    # Apply hard filters
    if args.category:
        entries = [e for e in entries if e.get("category") == args.category]
    if args.type:
        entries = [e for e in entries if e.get("type") == args.type]

    # Score each entry
    scored = []
    for entry in entries:
        score = 0
        title = entry.get("title", "").lower()
        keywords = " ".join(entry.get("keywords", []) or []).lower()
        topics = " ".join(entry.get("topics", []) or []).lower()
        subjects = " ".join(entry.get("subjects", []) or []).lower()
        source = (entry.get("source") or "").lower()
        authors = (entry.get("authors") or "").lower()

        for term in query_terms:
            if term in title:
                score += 3  # title match is strongest
            if term in keywords:
                score += 2
            if term in topics or term in subjects:
                score += 1
            if term in source or term in authors:
                score += 1

        if score > 0:
            scored.append((score, entry))

    # Sort by score desc, then date desc
    scored.sort(key=lambda x: (-x[0], sortable_date(x[1])), reverse=False)
    scored.sort(key=lambda x: -x[0])

    top_n = args.top or 15
    results = [entry for _, entry in scored[:top_n]]

    json.dump(results, sys.stdout, ensure_ascii=False, indent=2)
    print(f"\n{len(results)}/{len(scored)} entries (showing top {top_n})", file=sys.stderr)
    return 0


# ──────────────────────────────────────────────
# Subcommand: relate / unrelate / related
# ──────────────────────────────────────────────

def _find_entry(catalog: dict, entry_id: str) -> dict | None:
    for e in catalog.get("entries", []):
        if e.get("id") == entry_id:
            return e
    return None


def _add_related(entry: dict, target_id: str, kind: str, note: str | None) -> bool:
    """Add a related ref to entry. Returns True if added/updated, False if already identical."""
    if "related" not in entry or entry["related"] is None:
        entry["related"] = []
    for r in entry["related"]:
        if r.get("id") == target_id:
            # Update kind/note if changed
            changed = False
            if r.get("kind") != kind:
                r["kind"] = kind
                changed = True
            if note is not None and r.get("note") != note:
                r["note"] = note
                changed = True
            return changed
    new_ref = {"id": target_id, "kind": kind}
    if note:
        new_ref["note"] = note
    entry["related"].append(new_ref)
    return True


def _remove_related(entry: dict, target_id: str) -> bool:
    """Remove a related ref. Returns True if removed."""
    related = entry.get("related") or []
    filtered = [r for r in related if r.get("id") != target_id]
    if len(filtered) < len(related):
        entry["related"] = filtered
        return True
    return False


def _entry_ymd(entry):
    """파일명 앞 6자리에서 연·월·일. 2자리 연도라 50 이상은 19xx (LSTM 971115 = 1997)."""
    m = re.match(r"^(\d{2})(\d{2})(\d{2})", entry["id"].split("/")[-1])
    if not m:
        return None
    yy = int(m.group(1))
    return (1900 + yy if yy >= 50 else 2000 + yy, m.group(2), m.group(3))


def _warn_if_chronology_inverted(a, b, kind):
    """`predecessor`/`successor` 의 방향이 날짜와 어긋나면 경고한다.

    막지는 않는다 — 개정판 날짜, 동시 연구, 발표 순서와 다른 개념 계보처럼 정당한 역전이
    실제로 있다. 다만 2026-09-01 전수 검사에서 7,318개 계보 엣지 중 **385쌍이 뒤집혀**
    있었고, 그 note 들은 전부 A→B 방향으로 올바로 쓰여 있었다. 즉 사람은 맞게 생각했고
    플래그의 의미만 반대로 읽었다. 그래서 값을 고치는 대신 **읽은 대로 보여준다.**
    """
    if kind not in ("predecessor", "successor"):
        return
    da, db = _entry_ymd(a), _entry_ymd(b)
    if not (da and db) or da == db:
        return
    expect_older = kind == "predecessor"
    if (db < da) == expect_older:
        return
    rel = "before" if expect_older else "after"
    print(
        f"⚠ direction check: `--kind {kind}` says {b['id']} came {rel} {a['id']},\n"
        f"  but the dates say the opposite ({a['id'].split('/')[-1][:6]} vs "
        f"{b['id'].split('/')[-1][:6]}).\n"
        f"  If you meant \"A is the {kind} of B\", the argument order is reversed — "
        f"the flag reads as \"B is the {kind} of A\".\n"
        f"  Proceeding anyway; revised-version dates and concurrent work are legitimate.",
        file=sys.stderr,
    )


def cmd_relate(args):
    """Add a related ref between two entries. Bidirectional by default."""
    catalog = load_catalog()
    a = _find_entry(catalog, args.a_id)
    b = _find_entry(catalog, args.b_id)
    if not a:
        print(f"Error: {args.a_id} not found in catalog.json", file=sys.stderr)
        return 1
    if not b:
        print(f"Error: {args.b_id} not found in catalog.json", file=sys.stderr)
        return 1

    kind = args.kind
    inverse_kind = args.inverse_kind
    if inverse_kind is None:
        # Auto-detect from asymmetric map; otherwise same as forward kind
        inverse_kind = RELATED_KINDS_ASYMMETRIC_INVERSE.get(kind, kind)

    _warn_if_chronology_inverted(a, b, kind)

    changed_a = _add_related(a, args.b_id, kind, args.note)
    changed_b = False
    if not args.one_way:
        changed_b = _add_related(b, args.a_id, inverse_kind, args.note)

    if changed_a or changed_b:
        save_catalog(catalog)
        msg = f"Related: {args.a_id} -[{kind}]-> {args.b_id}"
        if not args.one_way:
            msg += f"  +  {args.b_id} -[{inverse_kind}]-> {args.a_id}"
        print(msg, file=sys.stderr)
    else:
        print(f"No change: relation already exists", file=sys.stderr)
    return 0


def cmd_unrelate(args):
    """Remove a related ref between two entries. Bidirectional by default."""
    catalog = load_catalog()
    a = _find_entry(catalog, args.a_id)
    b = _find_entry(catalog, args.b_id)
    if not a:
        print(f"Error: {args.a_id} not found in catalog.json", file=sys.stderr)
        return 1
    if not b:
        print(f"Error: {args.b_id} not found in catalog.json", file=sys.stderr)
        return 1

    removed_a = _remove_related(a, args.b_id)
    removed_b = False
    if not args.one_way:
        removed_b = _remove_related(b, args.a_id)

    if removed_a or removed_b:
        save_catalog(catalog)
        msg = f"Unrelated: {args.a_id} ↮ {args.b_id}"
        print(msg, file=sys.stderr)
    else:
        print(f"No change: no such relation", file=sys.stderr)
    return 0


def cmd_related(args):
    """List related entries for a given id."""
    catalog = load_catalog()
    entry = _find_entry(catalog, args.id)
    if not entry:
        print(f"Error: {args.id} not found in catalog.json", file=sys.stderr)
        return 1
    related = entry.get("related") or []
    json.dump(related, sys.stdout, ensure_ascii=False, indent=2)
    print(f"\n{len(related)} related entries for {args.id}", file=sys.stderr)
    return 0


# ──────────────────────────────────────────────
# Main — argparse with subcommands
# ──────────────────────────────────────────────

def main():
    parser = argparse.ArgumentParser(
        description="catalog.json CLI — single index for the research corpus"
    )
    sub = parser.add_subparsers(dest="command", help="Available commands")

    # add
    p_add = sub.add_parser("add", help="Add a new entry from a .md file")
    p_add.add_argument("file", help="Path to .md file (category/filename.md)")
    p_add.add_argument("--keywords", "-k", default="", help="Comma-separated keywords")
    p_add.add_argument("--source", "-s", default="", help="Venue (paper) or Org (blog)")
    p_add.add_argument("--force", "-f", action="store_true", default=False,
                       help="Re-add even if the doc is tombstoned in removed.json (clears the tombstone)")

    # rm
    p_rm = sub.add_parser("rm", help="Remove an entry by id")
    p_rm.add_argument("id", help="Entry id (category/filename_stem)")
    p_rm.add_argument("--force", "-f", action="store_true", default=False,
                      help="Remove even if the entry is ⭐ STARRED (user-protected)")
    p_rm.add_argument("--reason", "-r", default="",
                      help="Why it's removed — recorded in removed.json so `add` can explain the block")

    # tombstone — block a NEVER-ADDED candidate (daily REVIEW/REMOVE reject) by url/title
    p_tomb = sub.add_parser("tombstone",
                            help="Tombstone a never-added candidate (REVIEW/REMOVE reject) so the daily gate stops re-curating it")
    p_tomb.add_argument("--url", "-u", default="", help="Candidate URL (gate match key — collapses arXiv abs/pdf/vN)")
    p_tomb.add_argument("--title", "-t", default="", help="Candidate title (gate match key — fallback when url is absent)")
    p_tomb.add_argument("--id", default="", help="Display-only id for the TOMBSTONED report line (optional; derived from title if omitted)")
    p_tomb.add_argument("--reason", "-r", default="",
                        help="Why it's excluded — shown in the daily TOMBSTONED section")

    # mv
    p_mv = sub.add_parser("mv", help="Move/rename an entry's .md (git mv + catalog + inbound link rewrite)")
    p_mv.add_argument("old", help="Current path (category/filename.md)")
    p_mv.add_argument("new", help="New path (category/filename.md)")

    # curate
    p_curate = sub.add_parser("curate", help="Update Tier 3 evaluation fields")
    p_curate.add_argument("id", help="Entry id (category/filename_stem)")
    p_curate.add_argument("--difficulty", "-d", required=True, help="L1/L2/L3/L4")
    p_curate.add_argument("--theme-fit", "-t", required=True, help="Y/N")
    p_curate.add_argument("--rigor", "-r", required=True, help="Y/N (rigor/depth/impact)")
    p_curate.add_argument("--novelty", "-n", required=True, help="Y/N")
    p_curate.add_argument("--verdict", "-v", required=True, choices=CURATE_VERDICTS,
                          help="CORE/KEEP/PERIPHERAL/REVIEW/MISPLACED/REMOVE "
                               "(STAR is not assignable here — user-only, via `star`)")
    p_curate.add_argument("--reason", help="Why the verdict moved. Required when this call "
                                           "lowers an existing verdict — recorded in verdict_history")
    p_curate.add_argument("--triggered-by", dest="triggered_by",
                          help="Catalog id of the newly-added document whose arrival forced this "
                               "re-judgment (displacement re-judgment write-back)")

    # star / unstar — user-protected tier above curate (set only by the user)
    p_star = sub.add_parser("star", help="Promote an entry to the ⭐ STARRED tier (user-protected, above curate)")
    p_star.add_argument("id", help="Entry id (category/filename_stem)")
    p_star.add_argument("--note", "-n", default=None, help="Why this entry inspired you (optional)")
    p_verify = sub.add_parser("verify", help="Record a source-fidelity verdict (hand-run; no skill calls this)")
    p_verify.add_argument("id", help="Entry id, or its file path")
    p_verify.add_argument("--status", required=True,
                          help="VERIFIED/COMPLEMENTED/CORRECTED/FETCH_FAILED/PARTIAL")
    p_verify.add_argument("--date", default=None, help="YYYY-MM-DD (default: today, KST)")
    p_unstar = sub.add_parser("unstar", help="Remove ⭐ STARRED protection from an entry")
    p_unstar.add_argument("id", help="Entry id (category/filename_stem)")

    # exists
    p_exists = sub.add_parser("exists", help="Check if a document exists (by title, URL, or id substring)")
    p_exists.add_argument("query", help="Search string (title, URL, arXiv ID, or id)")

    # classify-batch
    p_classify = sub.add_parser("classify-batch",
                                help="Classify candidate *.json files as new/duplicate/tombstoned (JSON map to stdout)")
    p_classify.add_argument("dir", help="Directory of daily-news candidate *.json files")
    p_classify.add_argument("--record-reappearance", default=None, metavar="YYMMDD",
                            help="Record a sighting YYMMDD for matched tombstones in daily_check/_reappeared.json "
                                 "(the returned map still carries each tombstone's pre-stamp last_reappeared)")

    # list
    p_list = sub.add_parser("list", help="List entries with filters (JSON to stdout)")
    p_list.add_argument("--category", "-c", default=None, help="Filter by category")
    p_list.add_argument("--type", "-t", default=None, help="Filter by type (paper/blog)")
    p_list.add_argument("--verdict", "-v", default=None, help="Filter by verdict (CORE/KEEP/...)")
    p_list.add_argument("--difficulty", "-d", default=None, help="Filter by difficulty (L1/L2/L3/L4)")
    p_list.add_argument("--starred", action="store_true", default=False, help="Only ⭐ STARRED entries (user-protected tier)")
    p_list.add_argument("--has-tier3", action="store_true", default=False, help="Only entries with Tier 3 data")
    p_list.add_argument("--no-tier3", action="store_true", default=False, help="Only entries without Tier 3 data")
    p_list.add_argument("--verification-status", default=None,
                        help="Filter by verification_status (VERIFIED/COMPLEMENTED/CORRECTED/FETCH_FAILED/PARTIAL, or 'unverified' for entries with none)")
    p_list.add_argument("--min-inbound", type=int, default=None, help="Minimum inbound_count (citations from other entries). --min-inbound 0 includes everything; use to find well-cited entries.")
    p_list.add_argument("--max-inbound", type=int, default=None, help="Maximum inbound_count. --max-inbound 0 surfaces isolated entries (no citations) — useful for finding removal candidates.")
    p_list.add_argument("--sort", choices=["date", "pagerank", "inbound"], default="date", help="Sort order (default: date asc). 'pagerank' and 'inbound' sort descending.")

    # search
    p_search = sub.add_parser("search", help="Search entries by keyword (JSON to stdout)")
    p_search.add_argument("query", help="Search keywords")
    p_search.add_argument("--category", "-c", default=None, help="Filter by category")
    p_search.add_argument("--type", "-t", default=None, help="Filter by type (paper/blog)")
    p_search.add_argument("--top", "-n", type=int, default=15, help="Max results (default: 15)")

    # relate
    p_relate = sub.add_parser("relate", help="Add a related ref between two entries (bidirectional by default)")
    p_relate.add_argument("a_id", help="First entry id (category/filename_stem)")
    p_relate.add_argument("b_id", help="Second entry id (category/filename_stem)")
    p_relate.add_argument("--kind", "-k", required=True,
                          help="Relation kind, read as 'B IS THE <kind> OF A'. So "
                               "`relate A B --kind predecessor` means B came BEFORE A. "
                               "Getting this backwards is the single most common graph defect "
                               "(385 pairs found inverted on 2026-09-01), so the direction is "
                               "checked against the dates and warned about. Kinds: disambiguation, "
                               "rival_camp, peer, progression, synthesis, empirical_backup, "
                               "tool_implementation, see_also, terminology_collision, successor, "
                               "predecessor")
    p_relate.add_argument("--note", "-n", default=None, help="Optional short note about the relation")
    p_relate.add_argument("--inverse-kind", default=None,
                          help="Kind for B→A direction (auto-detected for asymmetric kinds; defaults to --kind)")
    p_relate.add_argument("--one-way", action="store_true", default=False,
                          help="Add A→B only, do not also add B→A")

    # unrelate
    p_unrelate = sub.add_parser("unrelate", help="Remove a related ref between two entries")
    p_unrelate.add_argument("a_id", help="First entry id")
    p_unrelate.add_argument("b_id", help="Second entry id")
    p_unrelate.add_argument("--one-way", action="store_true", default=False,
                            help="Remove A→B only, leave B→A in place")

    # related (list)
    p_related = sub.add_parser("related", help="List related entries for an id (JSON to stdout)")
    p_related.add_argument("id", help="Entry id")

    # rebuild
    sub.add_parser("rebuild", help="Full rebuild from AGENTS.md + .md files")

    # check
    sub.add_parser("check", help="Check consistency (no file modification)")

    args = parser.parse_args()

    if args.command is None:
        parser.print_help()
        return 1

    handlers = {
        "add": cmd_add,
        "rm": cmd_rm,
        "tombstone": cmd_tombstone,
        "mv": cmd_mv,
        "curate": cmd_curate,
        "star": cmd_star,
        "unstar": cmd_unstar,
        "verify": cmd_verify,
        "exists": cmd_exists,
        "classify-batch": cmd_classify_batch,
        "list": cmd_list,
        "search": cmd_search,
        "relate": cmd_relate,
        "unrelate": cmd_unrelate,
        "related": cmd_related,
        "rebuild": cmd_rebuild,
        "check": cmd_check,
    }
    # Commands that load→modify→save must serialize against other agents sharing
    # this working tree. `check` locks too, despite writing nothing: it compares
    # catalog.json against the files on disk, so reading them mid-write reports an
    # inconsistency that is another agent's operation in progress rather than a defect.
    # The other read-only commands answer from catalog.json alone and need no lock.
    MUTATING = {"add", "rm", "tombstone", "mv", "curate", "star", "unstar",
                "classify-batch", "relate", "unrelate", "rebuild"}
    if args.command in MUTATING or args.command == "check":
        with catalog_lock():
            return handlers[args.command](args)
    return handlers[args.command](args)


if __name__ == "__main__":
    sys.exit(main())
