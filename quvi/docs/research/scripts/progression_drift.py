#!/usr/bin/env python3
"""
progression_drift.py — Measure the gap between *prose* progression links and the
materialized `related[]` citation graph.

Motivation (latent-graph gap):
research-progression writes lineage as in-body markdown links (Abstract refs,
`### Progression`, Related Posts), but does NOT update the Tier-4 `related[]`
graph. So today two progression representations drift apart:

  prose edges   = in-body markdown links from one corpus doc to another
  graph edges   = each entry's `related[]` ids

This script quantifies that drift and surfaces the worklists, WITHOUT mutating
catalog.json. It is the cheapest first step before deciding whether to (a) close
the research-progression → `relate` loop and (b) persist a `progression_status`
(STANDALONE) flag.

Usage:
    python3 docs/research/scripts/progression_drift.py                 # summary
    python3 docs/research/scripts/progression_drift.py --list prose-not-graph   # worklist
    python3 docs/research/scripts/progression_drift.py --list isolated          # neither edge
    python3 docs/research/scripts/progression_drift.py --category nl2sql        # scope
    python3 docs/research/scripts/progression_drift.py --json                   # full per-doc JSON
    python3 docs/research/scripts/progression_drift.py --check-membership       # 3rd axis (see below)

Lists:
    prose-not-graph  docs whose prose links are missing from related[]
                     (reviewed in prose, never materialized — loop-closing backlog)
    graph-not-prose  docs with related[] edges absent from prose
    isolated         docs with NEITHER prose nor graph edges
                     (= broken-link OR intentional STANDALONE; the set a
                      STANDALONE flag would disambiguate)

Third axis (--check-membership):
    The two lists above compare a doc against its own record. `### Progression`
    *membership* is not in that record -- it is a bullet inside one category's
    AGENTS.md, and every routine pass that writes those bullets is scoped to a
    single home category. So a doc whose line lives in another category can only
    be listed there by hand. This axis uses the (already cross-category) related[]
    graph as the sensor for that blind spot. See check_membership().
"""

import argparse
import json
import math
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATALOG = ROOT / "catalog.json"

SKIP_DIRS = {".claude", "scripts", "daily_check", "__pycache__", ".git",
             "competitors"}

MD_LINK_RE = re.compile(r"\[([^\]]*)\]\(([^)]+\.md)\)")
FENCE_RE = re.compile(r"^\s*```")
INLINE_CODE_RE = re.compile(r"`[^`\n]+`")


def mask_inline_code(line: str) -> str:
    return INLINE_CODE_RE.sub(lambda m: " " * len(m.group(0)), line)


def load_catalog():
    with open(CATALOG, "r", encoding="utf-8") as f:
        return json.load(f)


def extract_prose_edges(file_abs: Path, path_to_id: dict, self_id: str) -> set:
    """Return the set of corpus ids this doc links to via in-body markdown links.

    Skips fenced code blocks and inline code. Resolves relative link paths to
    absolute and keeps only those landing on a catalog entry file (not the doc
    itself, not external docs)."""
    edges = set()
    try:
        with open(file_abs, "r", encoding="utf-8") as f:
            lines = f.readlines()
    except Exception:
        return edges

    in_fence = False
    for line in lines:
        if FENCE_RE.match(line):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        scan_line = mask_inline_code(line)
        for m in MD_LINK_RE.finditer(scan_line):
            link_path = m.group(2)
            try:
                resolved = (file_abs.parent / link_path).resolve()
            except Exception:
                continue
            tid = path_to_id.get(resolved)
            if tid and tid != self_id:
                edges.add(tid)
    return edges


# id -> YYYYMMDD for entries whose `date` field is full ISO, so the century is
# known rather than guessed. Populated by index_iso_dates() at startup.
_ISO_DATE_BY_ID: dict[str, str] = {}


def index_iso_dates(entries) -> None:
    """Record every entry whose `date` is full ISO, for norm_date_id."""
    for e in entries:
        digits = str(e.get("date") or "").replace("-", "")
        if len(digits) == 8 and digits.isdigit():
            _ISO_DATE_BY_ID[e["id"]] = digits


def norm_date_id(doc_id: str) -> str:
    """Sortable YYYYMMDD for a doc id.

    The `date` field mixes ISO and raw YYMMDD, so the filename prefix is the only
    *uniform* ordering key -- but it is a bare YYMMDD whose century must be
    guessed. Where the catalog holds a full ISO date the century is known, so
    that wins; the prefix is the fallback.

    This matters because the guess can be wrong: the rule below reads `690101` as
    2069, but `foundations/690101_Perceptrons` is the 1969 Minsky & Papert book.
    Since this ordering decides successor-vs-predecessor, a bad guess silently
    inverts an edge's direction.

    Century rule for a bare prefix: YY>=70 -> 19YY, else 20YY. Returns '00000000'
    when the prefix is not a date."""
    iso = _ISO_DATE_BY_ID.get(doc_id)
    if iso:
        return iso
    p = doc_id.split("/")[-1][:6]
    if not p.isdigit():
        return "00000000"
    yy = int(p[:2])
    return f"{1900 + yy if yy >= 70 else 2000 + yy}{p[2:]}"


# ── genuine-lineage vs sibling: the mention check ──────────────────────────
#
# Link prediction (Adamic-Adar) surfaces two things that look identical in the
# ranking: genuine missing lineage, and siblings that merely share a hub. The
# documented filter is "the candidate's own body explicitly names the anchor as
# plain text" -- a grep. Running it by hand over every candidate is what made
# review passes expensive (a 2504 pass hand-checked 204 candidates to keep 4),
# so it runs here instead, with the two traps reference.md warns about wired in:
# temporal reversal (a predecessor cannot cite a future doc) and date-token
# collision (two docs sharing a YYMMDD prefix).

MD_LINK_FULL_RE = re.compile(r"\[[^\]]*\]\([^)]*\)")
STOP_TOKENS = {
    "the", "a", "an", "of", "for", "and", "or", "in", "on", "to", "with", "via",
    "is", "are", "be", "as", "at", "by", "from", "that", "this", "it", "its",
    "blog", "paper", "llm", "llms", "ai", "using", "towards", "toward", "can",
    "how", "what", "why", "when", "does", "do", "not", "new", "into",
}


def is_distinctive_token(tok: str) -> bool:
    """Is a single token specific enough to identify one doc?

    Acronym-like names (ThinkPRM, MARFT, R2E, GPT-4) carry identity; ordinary
    title words (Process, Scaling, Training) do not and would match most of the
    corpus. Heuristic: >=2 uppercase letters, or an embedded digit."""
    core = tok.strip("()[]{}.,;:'\"")
    if len(core) < 4:
        return False
    return sum(1 for ch in core if ch.isupper()) >= 2 or any(ch.isdigit() for ch in core)


def mask_md_links(text: str) -> str:
    """Blank out whole markdown links so an already-linked reference is not
    counted as a *plain-text* mention (a linked one is a prose edge, not a
    prediction)."""
    return MD_LINK_FULL_RE.sub(lambda m: " " * len(m.group(0)), text)


def anchor_signals(entry: dict) -> dict:
    """Name signals for an anchor doc: its date token plus distinctive
    short-name phrases drawn from the filename stem and title."""
    stem = entry["id"].split("/")[-1]
    date_tok = stem[:6] if stem[:6].isdigit() else None

    phrases = set()
    # Leading tokens of the stem after the date are usually the short name
    # (R2E_Gym_Procedural... -> "R2E Gym"; MARFT_Multi_Agent... -> "MARFT").
    rest = [t for t in stem[7:].split("_") if t]
    for n in (1, 2, 3):
        if len(rest) >= n:
            cand = " ".join(rest[:n])
            if len(cand) < 4 or cand.lower() in STOP_TOKENS:
                continue
            # Same rule as the title path: a lone token must be acronym-like,
            # or a stem such as 260430_Security_Attack_... would emit the bare
            # word "Security" and match most of the corpus.
            if n == 1 and not is_distinctive_token(cand):
                continue
            phrases.add(cand)
    # Title segment before the first colon / dash is the same short name in prose form.
    title = (entry.get("title") or "").strip()
    # Split on real title separators only. A bare hyphen must NOT split, or
    # "Fisher-Guided ..." degrades to "Fisher" and "R2E-Gym" to "R2E" --
    # generic fragments that match half the corpus. A *spaced* hyphen is a
    # genuine separator.
    head = re.split(r"[:—–─]|\s+-\s+|\s+\(", title)[0].strip()
    if len(head) >= 4:
        toks = [t for t in head.split() if t.lower() not in STOP_TOKENS]
        if toks:
            phrases.add(" ".join(toks[:3]))
            # A *single* token is only a usable name signal when it is
            # acronym-like (ThinkPRM, MARFT, R2E). A plain word such as
            # "Process" or "Scaling" matches half the corpus, so a bare common
            # word here would turn the filter into a coin flip.
            if is_distinctive_token(toks[0]):
                phrases.add(toks[0])

    # Normalize: underscores/hyphens are interchangeable with spaces in prose.
    # Final gate: whatever path produced it, a single-token phrase must be
    # acronym-like. Multi-token phrases are specific enough on their own.
    norm = set()
    for p in phrases:
        p = p.strip()
        if len(p) < 4 or p.isdigit():
            continue
        if len(re.split(r"[\s_\-]+", p)) == 1 and not is_distinctive_token(p):
            continue
        norm.add(p)
    return {"date": date_tok, "phrases": norm}


def _phrase_re(phrase: str) -> re.Pattern:
    """Match a phrase tolerating _ - and whitespace between its tokens."""
    parts = [re.escape(t) for t in re.split(r"[\s_\-]+", phrase) if t]
    return re.compile(r"(?<![A-Za-z0-9])" + r"[\s_\-]+".join(parts) + r"(?![A-Za-z0-9])",
                      re.IGNORECASE)


def phrase_owner_counts(signals: dict, entries) -> dict:
    """How many corpus docs does each name signal describe?

    A phrase owned by several docs is a *family name*, not an identifier:
    "Arctic Text2SQL" covers ExCoT, R1 and R2, so a hit on it proves only that
    the candidate discusses the family. Same failure shape as the YYMMDD
    collision, so it gets the same explicit warning rather than silent noise."""
    counts = {}
    for p in signals.get("phrases", ()):
        rx = _phrase_re(p)
        n = 0
        for e in entries:
            hay = e["id"].split("/")[-1].replace("_", " ") + " " + (e.get("title") or "")
            if rx.search(hay):
                n += 1
        counts[p] = n
    return counts


def find_mention(cand_file: Path, signals: dict, date_owners: int,
                 phrase_owners: dict | None = None) -> list:
    """Scan a candidate body for plain-text mentions of the anchor.

    Returns [(line_no, kind, snippet)] where kind is 'date' or 'phrase'.
    Skips fenced code, inline code and existing markdown links."""
    hits = []
    try:
        lines = cand_file.read_text(encoding="utf-8").splitlines()
    except Exception:
        return hits

    date_re = (re.compile(r"(?<!\d)" + signals["date"] + r"(?!\d)")
               if signals.get("date") else None)
    phrase_res = [(p, _phrase_re(p)) for p in signals.get("phrases", ())]

    in_fence = False
    for n, raw in enumerate(lines, 1):
        if FENCE_RE.match(raw):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        line = mask_md_links(mask_inline_code(raw))
        if not line.strip():
            continue
        if date_re and date_re.search(line):
            note = "date" if date_owners <= 1 else f"date!{date_owners}"
            hits.append((n, note, raw.strip()[:150]))
            continue
        for p, rx in phrase_res:
            if rx.search(line):
                owners = (phrase_owners or {}).get(p, 1)
                tag = f"phrase:{p}" if owners <= 1 else f"phrase!{owners}:{p}"
                hits.append((n, tag, raw.strip()[:150]))
                break
    return hits


def _load_build_catalog():
    """Import build_catalog.py as a module to reuse _add_related/save_catalog
    (guarantees identical catalog.json formatting + graph/stats recompute)."""
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import build_catalog
    return build_catalog


def materialize_docs(anchor_ids, entries, path_to_id, apply):
    """For each anchor, turn its existing prose edges (outbound + inbound) into
    `related[]` graph edges. kind is date-derived: a neighbor newer than the
    anchor is a `successor`, older is a `predecessor`, same-day is a `peer`.
    Existing prose links are canonical, so this is mechanical (no judgment)."""
    by_id = {e["id"]: e for e in entries}
    # global prose out-adjacency
    prose_out = {e["id"]: extract_prose_edges((ROOT / e["file"]).resolve(), path_to_id, e["id"])
                 for e in entries}
    graph_nb = {}
    for e in entries:
        graph_nb[e["id"]] = {r["id"] for r in (e.get("related") or []) if r.get("id")}

    def kind_for(anchor, nb):
        da, dn = norm_date_id(anchor), norm_date_id(nb)
        if dn > da:
            return "successor"
        if dn < da:
            return "predecessor"
        return "peer"

    plan = []  # (anchor, nb, kind)
    for aid in anchor_ids:
        if aid not in by_id:
            print(f"  ! skip (not in catalog): {aid}", file=sys.stderr)
            continue
        out_e = prose_out.get(aid, set())
        in_e = {d for d in prose_out if aid in prose_out[d]}
        for nb in sorted(out_e | in_e):
            if nb == aid or nb in graph_nb.get(aid, set()):
                continue
            plan.append((aid, nb, kind_for(aid, nb)))

    print(f"=== materialize plan: {len(plan)} edges across {len(anchor_ids)} anchors ===")
    for aid, nb, k in plan:
        print(f"  {aid.split('/')[-1][:40]:40} -[{k:11}]-> {nb.split('/')[-1][:40]}")
    if not apply:
        print("\n(dry-run; pass --apply to write)")
        return
    if not plan:
        print("nothing to do")
        return

    bc = _load_build_catalog()
    # Hold the lock across load→modify→save: this working tree is shared by
    # parallel agents, and an unserialized cycle silently drops their edges.
    with bc.catalog_lock():
        catalog = bc.load_catalog()
        cat_by_id = {e["id"]: e for e in catalog["entries"]}
        written = 0
        for aid, nb, k in plan:
            a, b = cat_by_id.get(aid), cat_by_id.get(nb)
            if not a or not b:
                continue
            inv = bc.RELATED_KINDS_ASYMMETRIC_INVERSE.get(k, k)
            bc._add_related(a, nb, k, None)
            bc._add_related(b, aid, inv, None)
            written += 1
        bc.save_catalog(catalog)  # recomputes pagerank/inbound/stats
    print(f"\napplied {written} bidirectional edges; catalog.json saved (graph rescored)")


def candidates_view(target, entries, path_to_id):
    """For one doc: list prose edges to materialize (outbound + inbound) and
    common-neighbor (Adamic-Adar) link-prediction candidates over prose∪graph."""
    by_id = {e["id"]: e for e in entries}
    ent = by_id.get(target)
    if not ent:
        m = [e for e in entries if e["id"].endswith(target) or target in e["id"]]
        if len(m) == 1:
            ent = m[0]
        elif len(m) > 1:
            print("Ambiguous id; matches:", file=sys.stderr)
            for x in m:
                print("  ", x["id"], file=sys.stderr)
            return
        else:
            print(f"Not found: {target}", file=sys.stderr)
            return
    tid = ent["id"]

    # global prose out-adjacency
    prose_out = {e["id"]: extract_prose_edges((ROOT / e["file"]).resolve(), path_to_id, e["id"])
                 for e in entries}
    # graph undirected adjacency (related[] is bidirectional but rebuild defensively)
    gadj = {e["id"]: set() for e in entries}
    for e in entries:
        for r in (e.get("related") or []):
            if r.get("id"):
                gadj[e["id"]].add(r["id"])
                gadj.setdefault(r["id"], set()).add(e["id"])
    # prose undirected adjacency
    padj = {e["id"]: set() for e in entries}
    for src, tgts in prose_out.items():
        for t in tgts:
            padj[src].add(t)
            padj.setdefault(t, set()).add(src)
    union = {k: (gadj.get(k, set()) | padj.get(k, set()))
             for k in set(gadj) | set(padj)}

    graph_nb = gadj.get(tid, set())
    out_pn = sorted(prose_out.get(tid, set()) - graph_nb)
    in_pn = sorted({d for d in prose_out if tid in prose_out[d]} - graph_nb)

    # link prediction: neighbors-of-neighbors not already connected (prose or graph)
    connected = union.get(tid, set()) | {tid}
    aa = {}
    common = {}
    for nb in union.get(tid, set()):
        for c in union.get(nb, set()):
            if c in connected:
                continue
            deg = len(union.get(nb, set()))
            aa[c] = aa.get(c, 0.0) + (1.0 / math.log(deg) if deg > 1 else 0.0)
            common.setdefault(c, []).append(nb)
    ranked = sorted(aa.items(), key=lambda x: -x[1])[:12]

    def lbl(i):
        e = by_id.get(i, {})
        return f"{i.split('/')[-1][:52]:52} [{e.get('type','?'):5} {e.get('date','?')}]"

    print(f"### candidates for {tid}")
    print(f"    {ent.get('title','')}\n")
    print(f"[1] OUTBOUND prose→materialize ({len(out_pn)}) — body links to it but no related[]:")
    for i in out_pn:
        print("    +", lbl(i))
    print(f"\n[2] INBOUND prose→materialize ({len(in_pn)}) — links to this doc but no related[]:")
    for i in in_pn:
        print("    +", lbl(i))
    # Pre-classify [3] by the genuine-lineage filter: does the candidate's own
    # body name the anchor in plain text? Siblings (shared hub only) never do.
    sig = anchor_signals(ent)
    date_owners = sum(1 for e in entries
                      if e["id"].split("/")[-1][:6] == (sig.get("date") or "\0"))
    anchor_d = norm_date_id(tid)

    ph_owners = phrase_owner_counts(sig, entries)
    named, siblings = [], []
    for i, sc in ranked:
        cand = by_id.get(i)
        if not cand:
            continue
        hits = find_mention((ROOT / cand["file"]).resolve(), sig, date_owners, ph_owners)
        (named if hits else siblings).append((i, sc, hits))
    # Unambiguous evidence first: a hit resting only on a family name or a
    # shared date token is much weaker than one on a unique identifier.
    def _weak(hits):
        return all(k.startswith("date!") or k.startswith("phrase!") for _, k, _ in hits)
    named.sort(key=lambda x: (_weak(x[2]), -x[1]))

    print(f"\n[3] LINK-PREDICTION ({len(ranked)}) — absent from both prose and graph (Adamic-Adar),"
          f" pre-filtered by the mention check:")
    print(f"    [3a] NAMED — candidate body names this anchor in plain text ({len(named)}):"
          f"  <- genuine-lineage candidates, verify & linkify")
    for i, sc, hits in named:
        via = ", ".join(n.split("/")[-1][:24] for n in common.get(i, [])[:3])
        rev = "  ⚠TEMPORAL-REVERSAL: candidate is OLDER, so it cannot cite this anchor" \
              if norm_date_id(i) < anchor_d else ""
        print(f"      ! {sc:4.2f}  {lbl(i)}  via[{via}]{rev}")
        for n, kind, snip in hits[:2]:
            if kind.startswith("date!"):
                warn = "  ⚠ambiguous date token (shared YYMMDD)"
            elif kind.startswith("phrase!"):
                warn = "  ⚠family name, not an identifier — likely a sibling"
            else:
                warn = ""
            print(f"            L{n} [{kind}]{warn}: {snip}")
    print(f"\n    [3b] siblings — no plain-text mention, shared-hub only ({len(siblings)}):"
          f"  <- do NOT materialize (over-densification)")
    for i, sc, _ in siblings:
        via = ", ".join(n.split("/")[-1][:24] for n in common.get(i, [])[:3])
        print(f"      · {sc:4.2f}  {lbl(i)}  via[{via}]")


# ── temporal reversal: a doc citing its own future as prior work ───────────
#
# Two separable defects:
#   (A) graph:  a `related[]` kind that contradicts date order. Mechanical, hard error.
#   (B) prose:  a lineage link to a LATER doc framed as an antecedent ("building
#       on X", "following X"). The edge itself is real -- only the direction of
#       the claim is wrong -- so no graph check can see it; it needs the framing.
# A forward cue in the same sentence ("later", "successor", "arrives ... after")
# exonerates: pointing forward on purpose is correct and common.

# Only cues where THIS doc is unambiguously the one looking backward.
# Deliberately excluded as direction-ambiguous, because the citing doc is just
# as often the subject: "extends" ("[future doc] extends this"), "predecessor"
# ("this is the direct predecessor of [future doc]"), "origin" ("this is the
# origin of [future doc]"). Including them produced ~80% false positives; a
# review queue that cries wolf gets ignored, so recall is traded for precision.
ANTECEDENT_CUES = re.compile(
    r"\b(building on|builds on|built on|building upon|builds upon|building off|"
    r"based on|following|follows|"
    r"where .{0,60}? (?:established|introduced|proposed|showed|found|argued|demonstrated)|"
    r"prior work|previously|earlier work|"
    r"foundation laid|laid the groundwork|first proposed)\b",
    re.IGNORECASE)

FORWARD_CUES = re.compile(
    r"\b(later|subsequent(?:ly)?|successor|afterwards?|will|future|"
    r"months? (?:later|after)|years? (?:later|after)|weeks? (?:later|after)|"
    r"days? (?:later|after)|read forward|forward|arrives|opens|"
    r"goes on to|would (?:go|later)|next step|picks? up|"
    # lateral markers: near-simultaneous work is a contemporary, not an antecedent
    r"concurrent(?:ly)?|contemporar(?:y|ies|aneous)|alongside|in parallel|"
    r"same (?:week|month|day))\b",
    re.IGNORECASE)

# Only these regions carry lineage claims; scanning the whole body would flag
# ordinary cross-references in Related Posts etc.
LINEAGE_SECTION_RE = re.compile(r"^#{2,4}\s*(Progression|Abstract|Summary)\b", re.IGNORECASE)
ANY_HEADING_RE = re.compile(r"^#{1,6}\s")


def check_temporal(entries, path_to_id, scope=None):
    """Report (A) date-inconsistent related[] kinds and (B) prose lineage links
    that frame a future-dated doc as an antecedent."""
    by_id = {e["id"]: e for e in entries}
    sel = [e for e in entries if not scope or e["category"] == scope]

    # (A) graph kind vs date order.
    #
    # Only successor/predecessor encode a direction, so only they can be
    # *inverted*. `peer` is deliberately excluded: reference.md defines it as
    # the same-date kind, but 90% of the corpus's peer edges span dates --
    # curators use it for "sibling / same conversation", and there is no better
    # kind in the vocabulary for that. Rewriting those to successor would
    # fabricate lineage nobody asserted, so they are reported separately as
    # advisory and never auto-fixed.
    kind_errs = []
    peer_cross = []
    for e in sel:
        da = norm_date_id(e["id"])
        for r in (e.get("related") or []):
            t = r.get("id")
            k = r.get("kind")
            if not t or t not in by_id or da == "00000000":
                continue
            dt = norm_date_id(t)
            if dt == "00000000":
                continue
            if k == "successor" and dt < da:
                kind_errs.append((e["id"], t, k, "successor points to an OLDER doc"))
            elif k == "predecessor" and dt > da:
                kind_errs.append((e["id"], t, k, "predecessor points to a NEWER doc"))
            elif k == "peer" and dt != da:
                peer_cross.append((e["id"], t))

    # (B) prose antecedent framing pointing forward in time
    prose_errs = []
    for e in sel:
        da = norm_date_id(e["id"])
        if da == "00000000":
            continue
        f = (ROOT / e["file"]).resolve()
        try:
            lines = f.read_text(encoding="utf-8").splitlines()
        except Exception:
            continue
        in_fence = in_lineage = False
        for n, raw in enumerate(lines, 1):
            if FENCE_RE.match(raw):
                in_fence = not in_fence
                continue
            if in_fence:
                continue
            if ANY_HEADING_RE.match(raw):
                in_lineage = bool(LINEAGE_SECTION_RE.match(raw))
                continue
            if not in_lineage:
                continue
            scan = mask_inline_code(raw)
            links = list(MD_LINK_RE.finditer(scan))
            for idx, m in enumerate(links):
                try:
                    tid = path_to_id.get((f.parent / m.group(2)).resolve())
                except Exception:
                    continue
                if not tid or tid == e["id"]:
                    continue
                dt = norm_date_id(tid)
                if dt == "00000000" or dt <= da:
                    continue  # points backward or same day: fine
                # The cue must sit BEFORE this link, within the same sentence.
                # Scoping to the sentence (not to the previous link) is required
                # by the coordinated form, where one cue governs several links:
                #   "Building on [A], which ..., and [B], this post ..."
                # Requiring the cue after the previous link would miss B -- the
                # exact shape of a real reversal found by hand in 250419.
                # Cue-before-link still kills "[B] extends this work", where B is
                # the subject and the reference is correctly forward.
                dot = scan.rfind(". ", 0, m.start())
                start = dot + 2 if dot != -1 else 0
                span = scan[start:m.start()]
                if ANTECEDENT_CUES.search(span) and not FORWARD_CUES.search(span):
                    snippet = raw[start:m.end()].strip()
                    prose_errs.append((e["id"], tid, n, snippet[:190]))

    scope_lbl = scope or "ALL"
    print(f"=== temporal reversal check — scope: {scope_lbl} ({len(sel)} docs) ===\n")
    print(f"[A] directional kind INVERTED vs date order ({len(kind_errs)}):"
          f"  <- mechanical, safe to auto-correct with --fix-kinds")
    for a, b, k, why in kind_errs[:40]:
        print(f"    ✗ {a}\n        -[{k}]-> {b}   ({why})")
    if len(kind_errs) > 40:
        print(f"    … and {len(kind_errs) - 40} more")

    print(f"\n[A2] `peer` spanning different dates ({len(peer_cross)}):"
          f"  <- ADVISORY ONLY, never auto-fixed")
    print("     reference.md defines peer as the same-date kind, but most peer edges")
    print("     span dates: curators use it for 'sibling / same conversation'. Treat as")
    print("     a vocabulary gap, not a defect — rewriting these would fabricate lineage.")

    print(f"\n[B] prose frames a FUTURE doc as antecedent ({len(prose_errs)}):"
          f"  <- needs a human/agent rewrite; graph cannot see this")
    for src, tgt, n, seg in prose_errs[:60]:
        print(f"    ✗ {src}:{n}\n        -> {tgt} (published later)\n        “{seg}”")
    if len(prose_errs) > 60:
        print(f"    … and {len(prose_errs) - 60} more")
    return kind_errs, prose_errs


# ── third axis: graph edges vs AGENTS.md line membership ──────────────────
#
# The two axes above both live inside one document's own record (its prose, its
# related[]). Line *membership* does not: a `### Progression` line is a member
# list inside exactly one `{category}/AGENTS.md`, so a doc can only be listed by
# whoever is editing that file. `research-add` never touches AGENTS.md at all, and
# research-progression is scoped by category -- it reads `{category}/AGENTS.md` and
# writes back to the same file. So when a doc's line lives in a *foreign*
# category, no routine pass can reach the file that would list it; it happens by
# hand or not at all. As of 2026-08-26 only 54 of 3,893 docs were listed as a
# member in more than one category, while lines named X-CE / X-MEM / X-VLA were
# declared in one AGENTS.md and not so much as mentioned in the other.
#
# The related[] graph already crosses categories freely, so it is the sensor: if
# a doc's lineage edges cluster into a foreign category's progression line, that
# line is probably missing a cross-category member bullet. This reports the
# candidates; whether an edge means membership or mere adjacency stays a human
# call, which is why the two kind classes below are counted separately and only
# the lineage ones rank.

MEMBER_RE = re.compile(r"^- \[(?:blog|paper)\] \[[^\]]*\]\(([^)]+\.md)\)")
LINE_HEAD_RE = re.compile(r"^###\s+(?:Progression\s+)?(.+?)\s*$")

# Kinds that assert the two docs are answering the same question over time --
# the relation a progression line is made of. `rival_camp` counts: this corpus
# uses it for the two poles of one dispute (NL-AutoContext is described as "a
# dialectic, not a monotone climb"), which is membership, not adjacency.
LINEAGE_KINDS = {"successor", "predecessor", "peer", "progression",
                 "rival_camp", "empirical_backup", "synthesis"}
# Sibling-adjacency: real, but not evidence that A belongs to B's line.
ADJACENCY_KINDS = {"see_also", "disambiguation", "terminology_collision",
                   "tool_implementation"}


def parse_agents_members(category: str, path_to_id: dict):
    """Members listed in one category's AGENTS.md -> (set of ids, id -> line label).

    Reads only `- [blog]/[paper] [..](path)` bullets, which is the member-bullet
    form; links buried inside another member's prose are not membership. Bare
    paths resolve against the category dir, `../x/` against the repo."""
    agents = ROOT / category / "AGENTS.md"
    members, line_of = set(), {}
    try:
        lines = agents.read_text(encoding="utf-8").splitlines()
    except Exception:
        return members, line_of
    current = None
    in_fence = False
    for line in lines:
        if FENCE_RE.match(line):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        h = LINE_HEAD_RE.match(line)
        if h:
            # Heading forms vary: "Progression CE-4: ...", "NL(blog)-2: ...",
            # and a few that separate the label with an em-dash instead of a
            # colon. Take whichever separator comes first so the label stays
            # the line id rather than the whole sentence.
            head = h.group(1)
            for sep in (":", " — ", " -- "):
                head = head.split(sep)[0]
            current = head.strip()[:28]
            continue
        m = MEMBER_RE.match(line)
        if not m:
            continue
        try:
            resolved = (agents.parent / m.group(1)).resolve()
        except Exception:
            continue
        tid = path_to_id.get(resolved)
        if tid:
            members.add(tid)
            line_of.setdefault(tid, current)
    return members, line_of


# ── line census: the density signal the saturation rule actually needs ────────
# The saturation rule is scoped to a *progression line*, not to a category and not
# to a bag of nearest neighbours. Before this existed nothing could report a line's
# size, so the daily curate prompt read density off a `search --top 5` result --
# which truncates at 5 and therefore returns the same "5 neighbours" for a 52-member
# line and a 6-member one. Density was structurally invisible, and it showed: over
# the five retained daily reports the four largest accreting lines
# (AA-Eval-Methodology 52, AA-CodeBench-ConstructValidity 30, AA-MA-Coordination 38,
# CE-4 34) were never once named in a saturation read, while AA-MA-Advantage -- body
# of 5, born inside the window -- was named five times.
#
# Size alone is the wrong test too. A line whose members nearly all arrived inside
# the window was *opened* in the window; demoting its documents inverts the rule's
# own guard ("do not demote an early document on a sparse line"). So the state is
# read from the body (members older than the window), not the total.

MEMBER_ANY_RE = re.compile(r"^- \[(?:blog|paper)\]\s*(.+)$")
BULLET_DATE_RE = re.compile(r"\((\d{6})[,)]")


def parse_agents_lines(category: str, path_to_id: dict):
    """One category's AGENTS.md -> {label: {"theme": str, "members": [(id|None, date|None)]}}.

    Two deliberate differences from parse_agents_members():

    1. A document is kept under *every* line that lists it. That function maps an
       id to the FIRST line only, which makes later lines read smaller than they
       are (ASE-1 measured 7 instead of 11). Membership is per line -- a doc cited
       by three lines belongs to three lines, and each is dense or not on its own.
    2. Member bullets with no markdown link still count. 383 of 2,748 bullets (14%,
       and 22% in inference / context_memory, 37% in foundations) are written as
       plain text -- `- [paper] The Rise of AI Teammates in SE 3.0 (250720) - ...`.
       They are members; dropping them deflates exactly the density this census
       exists to measure. The date is read from the `(YYMMDD)` in the title so the
       accretion window still applies.
    """
    agents = ROOT / category / "AGENTS.md"
    out, current, in_fence = {}, None, False
    try:
        lines = agents.read_text(encoding="utf-8").splitlines()
    except Exception:
        return out
    for line in lines:
        if FENCE_RE.match(line):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        h = LINE_HEAD_RE.match(line)
        if h:
            head = h.group(1)
            label = head
            for sep in (":", " \u2014 ", " -- "):
                label = label.split(sep)[0]
            label = label.strip()
            # The label is NOT truncated here any more. It used to be cut to 30
            # characters in the parser, which silently merges two lines sharing a
            # 30-char prefix into a single row. No pair collides today, but this
            # census is the input to a demotion rule, so a merge would invent
            # density that no reader could see. The cut is a display concern and
            # now lives in the console formatter only.
            current = label
            # Whatever followed the label on the heading is the line's theme --
            # the one column of this census that is prose rather than a count.
            theme = head[len(label):].lstrip(": \u2014-").strip()
            out.setdefault(current, {"theme": theme, "members": []})
            continue
        m = MEMBER_ANY_RE.match(line)
        if not m or current is None:
            continue
        tid = None
        lk = MEMBER_RE.match(line)
        if lk:
            try:
                tid = path_to_id.get((agents.parent / lk.group(1)).resolve())
            except Exception:
                tid = None
        d = None
        if tid is None:
            md = BULLET_DATE_RE.search(m.group(1))
            if md:
                yy, mm, dd = md.group(1)[:2], md.group(1)[2:4], md.group(1)[4:]
                d = f"20{yy}-{mm}-{dd}"
        out[current]["members"].append((tid, d))
    return {k: v for k, v in out.items() if v["members"]}


def line_census(entries, path_to_id, scope=None, window_days=60):
    """Per progression line: size, in-window accretion, and a saturation state."""
    from datetime import date, timedelta
    cutoff = (date.today() - timedelta(days=window_days)).isoformat()
    stale = (date.today() - timedelta(days=90)).isoformat()
    by_id = {e["id"]: e for e in entries}
    categories = sorted({e["category"] for e in entries if e.get("category")})
    if scope:
        categories = [c for c in categories if c == scope]

    rows = []
    for c in categories:
        # NOT parse_agents_members(): its `line_of` maps each id to the FIRST line
        # that lists it, so a document cited by three lines is counted once and the
        # other two lines read smaller than they are (ASE-1 measured 7 instead of
        # 11). Membership is per line here -- a doc genuinely belongs to every line
        # that lists it, and each of those lines is dense or not on its own.
        for label, rec in parse_agents_lines(c, path_to_id).items():
            mem = rec["members"]
            dates, unlinked = [], 0
            for tid, raw in mem:
                if tid and tid in by_id:
                    if by_id[tid].get("date"):
                        dates.append(by_id[tid]["date"])
                else:
                    unlinked += 1
                    if raw:
                        dates.append(raw)
            dates.sort()
            if not dates:
                continue
            n = len(mem)
            recent = sum(1 for d in dates if d >= cutoff)
            body = n - recent
            # The rule's own guard is "an early document on a *sparse line*" -- so
            # the exemption signal is the line's SIZE, not its age. n>=11 is the
            # 75th percentile of the 361 lines (median 6); a line at or above it
            # that is still taking documents is where a natural extension adds the
            # least. OPENING is reported separately because a line whose *oldest*
            # member is inside the window cannot have an incumbent to extend.
            if dates[-1] < stale:
                state = "CLOSED"       # nothing attaches here any more
            elif dates[0] >= cutoff:
                state = "OPENING"      # the line itself was opened in the window
            elif n < 6:
                state = "SPARSE"       # the guard: never demote here
            elif n >= 11 and recent >= 3:
                state = "DENSE"        # a natural extension is saturation-demoted
            else:
                state = "-"
            rows.append(dict(category=c, line=label, members=n, body=body,
                             recent=recent, last=dates[-1], state=state,
                             unlinked=unlinked, theme=rec["theme"]))
    order = {"DENSE": 0, "-": 1, "SPARSE": 2, "OPENING": 3, "CLOSED": 4}
    rows.sort(key=lambda r: (order[r["state"]], -r["recent"], -r["members"]))
    return rows


def check_membership(entries, path_to_id, scope=None, min_edges=2, show=40,
                     quiet=False):
    """Docs whose lineage edges cluster into a foreign category that does not
    list them as a progression member."""
    by_id = {e["id"]: e for e in entries}
    categories = sorted({e["category"] for e in entries if e.get("category")})
    members, line_of = {}, {}
    for c in categories:
        members[c], line_of[c] = parse_agents_members(c, path_to_id)

    sel = [e for e in entries if not scope or e["category"] == scope]
    rows = []
    for e in sel:
        eid, home = e["id"], e.get("category")
        buckets = {}
        for r in (e.get("related") or []):
            t, k = r.get("id"), r.get("kind")
            if not t or t not in by_id:
                continue
            fc = by_id[t]["category"]
            if not fc or fc == home:
                continue
            b = buckets.setdefault(fc, {"lineage": [], "adjacency": []})
            b["lineage" if k in LINEAGE_KINDS else "adjacency"].append(t)
        for fc, b in buckets.items():
            if len(b["lineage"]) < min_edges or eid in members.get(fc, ()):
                continue
            # which line in fc do the neighbours sit in?
            tally = {}
            for t in b["lineage"]:
                ln = line_of.get(fc, {}).get(t)
                if ln:
                    tally[ln] = tally.get(ln, 0) + 1
            top, hits = max(tally.items(), key=lambda kv: kv[1]) if tally else (None, 0)
            rows.append({
                # Two different defects land in this list and need different
                # actions: a doc listed in its home line but missing from the
                # foreign one is the cross-category gap this axis is for, while
                # a doc listed *nowhere* is a plain home-category omission that
                # should be fixed there first.
                "orphan": eid not in members.get(home, ()),
                "id": eid, "home": home, "foreign": fc,
                "lineage": len(b["lineage"]), "adjacency": len(b["adjacency"]),
                "line": top, "line_hits": hits,
                "neighbours": sorted(b["lineage"]),
            })

    # A doc whose neighbours agree on one line is a far stronger candidate than
    # one whose edges scatter across a category, so rank by agreement first.
    rows.sort(key=lambda r: (-r["line_hits"], -r["lineage"], r["id"]))
    strong = [r for r in rows if r["line_hits"] >= 2 and not r["orphan"]]
    orphans = {r["id"] for r in rows if r["orphan"]}
    if quiet:
        return rows

    print(f"=== line-membership drift — scope: {scope or 'ALL'} "
          f"({len(sel)} docs, >={min_edges} lineage edges into a foreign category) ===\n")
    cross = [r for r in rows if not r["orphan"]]
    print(f"  edges into a foreign category that does not list the doc: {len(rows)}")
    print(f"    [orphan]  doc is in NO AGENTS.md line at all  : {len(rows) - len(cross)} "
          f"rows / {len(orphans)} docs  <- home-category omission, fix there first")
    print(f"    [cross]   listed at home, missing abroad      : {len(cross)}")
    print(f"      of which neighbours agree on ONE line (>=2) : {len(strong)}  <- act on these first\n")
    for r in [r for r in rows if not r["orphan"]][:show]:
        line = f"{r['line']} ({r['line_hits']}/{r['lineage']})" if r["line"] else "— unresolved"
        print(f"  {r['home']:18} -> {r['foreign']:18} {line:34} {r['id'].split('/')[1][:56]}")
    if len(cross) > show:
        print(f"\n  ... {len(cross) - show} more cross rows (--json for the full list)")
    return rows


# ── the census as a committed file (SATURATED_LINES.md) ──────────────────────
# The census was first written out by hand on 2026-08-27 and was stale within
# two days (361 lines / DENSE 92 -> 362 / 89), because every number in it is
# measured off AGENTS.md membership bullets and catalog.json dates and both move
# daily. A file that says "regenerate, never hand-edit" needs the regenerate to
# be one command, so this renders the whole document. The prose is templated on
# measured values, not restated from a previous read; the one anecdote that is
# historical (what the daily reports did or did not name) is dated in the text
# so it never reads as a current measurement.

CENSUS_PATH = ROOT / "SATURATED_LINES.md"
CENSUS_ANECDOTE_DATE = "2026-08-27"


def _theme_cell(theme, width=76):
    if not theme:
        return ""
    t = " ".join(theme.split())
    return t if len(t) <= width else t[:width - 1] + "\u2026"


def write_census(rows, window_days=60, out_path=None):
    """Render the full corpus line census to SATURATED_LINES.md."""
    from datetime import date
    from collections import Counter

    out_path = Path(out_path) if out_path else CENSUS_PATH
    counts = Counter(r["state"] for r in rows)
    dense = [r for r in rows if r["state"] == "DENSE"]
    dense.sort(key=lambda r: (-r["recent"], -r["members"], r["category"], r["line"]))
    n_docs = sum(r["members"] for r in dense)
    sizes = sorted(r["members"] for r in rows)
    median = sizes[len(sizes) // 2] if sizes else 0

    # Per-category density, and the densest single line inside each -- the pair
    # the first bullet needs to show that an average and a line disagree.
    per_cat = {}
    for r in rows:
        c = per_cat.setdefault(r["category"], {"lines": 0, "docs": 0, "top": None})
        c["lines"] += 1
        c["docs"] += r["members"]
        if c["top"] is None or r["members"] > c["top"]["members"]:
            c["top"] = r
    for c in per_cat.values():
        c["per_line"] = c["docs"] / c["lines"] if c["lines"] else 0.0
    thin = min(per_cat.items(), key=lambda kv: kv[1]["per_line"])
    biggest = sorted(dense, key=lambda r: -r["members"])[:4]

    cat_rows = sorted(
        ((c, sum(1 for r in dense if r["category"] == c),
          sum(r["members"] for r in dense if r["category"] == c))
         for c in {r["category"] for r in dense}),
        key=lambda t: (-t[1], -t[2], t[0]))
    lead = cat_rows[0] if cat_rows else None

    L = []
    add = L.append
    add("# Saturated progression lines\n")
    add(f"> Generated {date.today().isoformat()} by "
        f"`python3 docs/research/scripts/progression_drift.py --write-census`.")
    add("> **Regenerate, never hand-edit** \u2014 every number here is measured off "
        "`<category>/AGENTS.md`")
    add("> membership bullets and `catalog.json` dates, and both move daily.\n")

    add("## What this is for\n")
    add("Saturation demotion (`.claude/skills/research-curate/rubric.md` \u2192 *Saturation demotion*) "
        "fires on the")
    add("**progression line** a candidate attaches to, not on its category and not on its "
        "nearest-neighbour")
    add("list. This file is the census of the lines where it applies.\n")
    add("Two readings that the line unit exists to prevent:\n")
    add(f"- **Category averages invert the answer.** `{thin[0]}` is the least dense category "
        f"in the archive")
    add(f"  at {thin[1]['per_line']:.1f} documents per line \u2014 and `{thin[1]['top']['line']}` "
        f"inside it carries {thin[1]['top']['members']}.")
    add("- **A `search --top 5` cannot see density at all.** It returns five rows for a "
        f"{biggest[0]['members']}-member line and")
    add("  for a 6-member one alike. While the daily curate prompt read density that way, the "
        "four most")
    add("  saturated lines in the corpus were never once named in a saturation read across "
        "the retained")
    add(f"  daily reports (checked {CENSUS_ANECDOTE_DATE}), while `AA-MA-Advantage`, then a "
        "15-member line, was")
    add("  named five times. Today those four are "
        + ", ".join(f"`{r['line']}` ({r['members']})" for r in biggest) + ".\n")

    add("## How to read a row\n")
    add("| column | meaning |")
    add("|---|---|")
    add("| `n` | members listed under that line in `<category>/AGENTS.md` |")
    add(f"| `body` | members older than the {window_days}-day window \u2014 the incumbent mass "
        "a new document would extend |")
    add(f"| `+{window_days}d` | members added in the last {window_days} days \u2014 how likely "
        "the next candidate lands here |")
    add(f"| `recent%` | `+{window_days}d / n`. High means the line is mostly recent: crowded, "
        "but the direction may not be settled |\n")
    add(f"States across all {len(rows)} lines: **DENSE {counts['DENSE']}** / "
        f"SPARSE {counts['SPARSE']} / OPENING {counts['OPENING']} / "
        f"CLOSED {counts['CLOSED']} / other {counts['-']}.\n")
    add(f"- **DENSE** \u2014 `n \u2265 11` (75th percentile; the median line has {median}) and "
        "still accreting. A candidate")
    add("  whose delta is a *natural extension* of one of these is demoted two steps "
        "(`CORE \u2192 PERIPHERAL`).")
    add("- **SPARSE** (`n < 6`) and **OPENING** (the line itself began inside the window) are "
        "the rule's own")
    add("  guard \u2014 never demote an early document there.")
    add("- \u26a0\ufe0f **The bridge exemption is not in this table.** A document connecting "
        "multiple lines is exempt")
    add("  no matter how dense each line is, and no census can judge that. The state answers "
        "*is the")
    add("  neighbourhood crowded*; whether the delta merely extends it stays a curator's "
        "call.\n")

    add(f"## The {len(dense)} dense lines ({n_docs} documents)\n")
    add(f"Ranked by `+{window_days}d` \u2014 where the next candidate is most likely to land.\n")
    add(f"| line | category | n | body | +{window_days}d | recent% | last | theme |")
    add("|---|---|---:|---:|---:|---:|---|---|")
    for r in dense:
        pct = round(100 * r["recent"] / r["members"]) if r["members"] else 0
        add(f"| `{r['line']}` | {r['category']} | **{r['members']}** | {r['body']} | "
            f"{r['recent']} | {pct}% | {r['last']} | {_theme_cell(r['theme'])} |")
    add("")

    add("### By category\n")
    add("| category | dense lines | documents held |")
    add("|---|---:|---:|")
    for c, nl, nd in cat_rows:
        add(f"| {c} | {nl} | {nd} |")
    add("")
    if lead:
        add(f"Read this as address, not as a verdict on the category \u2014 `{lead[0]}` holds "
            f"{lead[1]} dense lines")
        add(f"because it is subdivided into {per_cat[lead[0]]['lines']}, which is the healthy "
            "shape.\n")

    unlinked = sum(r["unlinked"] for r in rows)
    unlinked_dense = sum(r["unlinked"] for r in dense)
    dense_hit = sum(1 for r in dense if r["unlinked"])
    add("## What this census cannot see\n")
    add(f"{unlinked} member bullets corpus-wide carry no markdown link "
        f"(`- [paper] Some Title (250720) \u2014 \u2026`),")
    add(f"{unlinked_dense} of them across {dense_hit} of the {len(dense)} dense lines. The "
        "census recovers their dates")
    add("from the `(YYMMDD)` in the title, so the counts above are right \u2014 but no "
        "link-based tool can")
    add("reach those documents. That debt, and the two others this census exposed, are open "
        "in")
    add("[TODO.md](TODO.md) \u2192 *Progression-line census debts*. Fix them there, not here: "
        "this file is")
    add("regenerated output and any note added to it is erased on the next run.")
    return out_path, "\n".join(L) + "\n"


# ── census delta: what a live --lines read structurally cannot show ──────────
# `--lines` always answers "what is the state now". It cannot answer "what moved",
# and the moment that matters most to a curator is exactly a transition: the run
# where a line crosses into DENSE is the run after which a natural extension gets
# demoted two steps. Nothing printed that. AA-DeterministicInfra went 1 -> 16 in
# sixty days and no report ever said so, because every read of it was a snapshot.
# The previous census file is the only "yesterday" this repo keeps, so the delta
# is computed against it -- committed daily, so HEAD's copy is last run's truth.

CENSUS_ROW_RE = re.compile(
    r"^\|\s*`(?P<line>[^`]+)`\s*\|\s*(?P<cat>[^|]+?)\s*\|\s*\*\*(?P<n>\d+)\*\*\s*\|"
    r"\s*(?P<body>\d+)\s*\|\s*(?P<recent>\d+)\s*\|[^|]*\|\s*(?P<last>[\d-]+)\s*\|")
CENSUS_STATES_RE = re.compile(
    r"^States across all (?P<total>\d+) lines: \*\*DENSE (?P<dense>\d+)\*\*")
CENSUS_GEN_RE = re.compile(r"^> Generated (?P<date>[\d-]+)")


def parse_census_md(text):
    """A previously rendered SATURATED_LINES.md -> (meta, {label: row}).

    Only the dense table is recoverable, which is the whole comparison anyway:
    a line that is dense in exactly one of the two censuses is a transition, and
    a line dense in both carries its `n` for the growth column. Lines that were
    never dense do not appear in either table and are correctly invisible here.
    """
    meta, rows = {}, {}
    for line in text.splitlines():
        m = CENSUS_GEN_RE.match(line)
        if m:
            meta["generated"] = m.group("date")
            continue
        m = CENSUS_STATES_RE.match(line)
        if m:
            meta["total"] = int(m.group("total"))
            meta["dense"] = int(m.group("dense"))
            continue
        m = CENSUS_ROW_RE.match(line)
        if m:
            rows[m.group("line")] = dict(
                category=m.group("cat"), members=int(m.group("n")),
                body=int(m.group("body")), recent=int(m.group("recent")),
                last=m.group("last"))
    return meta, rows


def census_delta(rows, prev_path=None):
    """Today's census vs the previously rendered file. Returns report text."""
    from collections import Counter
    prev_path = Path(prev_path) if prev_path else CENSUS_PATH
    counts = Counter(r["state"] for r in rows)
    now = {r["line"]: r for r in rows if r["state"] == "DENSE"}

    if not prev_path.exists():
        return (f"no previous census at {prev_path} - nothing to compare "
                f"(today: {len(rows)} lines, DENSE {counts['DENSE']})")
    meta, prev = parse_census_md(prev_path.read_text(encoding="utf-8"))
    if not prev:
        return (f"previous census at {prev_path} has no readable dense table - "
                f"skipping delta (today: {len(rows)} lines, DENSE {counts['DENSE']})")

    entered = sorted(set(now) - set(prev), key=lambda k: -now[k]["members"])
    left = sorted(set(prev) - set(now), key=lambda k: -prev[k]["members"])
    grew = sorted(((k, prev[k]["members"], now[k]["members"])
                   for k in set(now) & set(prev)
                   if now[k]["members"] > prev[k]["members"]),
                  key=lambda t: (t[1] - t[2], -t[2]))

    out = [f"vs {meta.get('generated', 'previous census')}: "
           f"{meta.get('total', '?')} -> {len(rows)} lines, "
           f"DENSE {meta.get('dense', '?')} -> {counts['DENSE']}", ""]
    out.append(f"ENTERED DENSE ({len(entered)}) "
               "- saturation demotion now fires on these")
    for k in entered:
        r = now[k]
        out.append(f"  {k}  [{r['category']}]  n={r['members']} "
                   f"body={r['body']} +{r['recent']}  last {r['last']}")
    out.append("")
    out.append(f"LEFT DENSE ({len(left)}) - stopped accreting, or lost members")
    for k in left:
        out.append(f"  {k}  [{prev[k]['category']}]  was n={prev[k]['members']}")
    out.append("")
    out.append(f"GREW WHILE DENSE ({len(grew)}) - today's documents landed here")
    for k, a, b in grew:
        out.append(f"  {k}  [{now[k]['category']}]  {a} -> {b}")
    if not (entered or left or grew):
        out.append("")
        out.append("(no dense-line movement since the previous census)")
    return "\n".join(out)


def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--category", "-c", help="Scope to one category")
    ap.add_argument("--list", choices=["prose-not-graph", "graph-not-prose", "isolated"],
                    help="Print a worklist instead of the summary")
    ap.add_argument("--candidates", metavar="ID",
                    help="For one doc id: show edges to materialize (outbound/inbound "
                         "prose not in graph) + common-neighbor link-prediction candidates")
    ap.add_argument("--materialize", metavar="ID",
                    help="Turn one doc's existing prose edges into related[] graph edges")
    ap.add_argument("--materialize-starred", action="store_true",
                    help="Materialize prose edges for ALL ⭐ starred docs (Phase A)")
    ap.add_argument("--apply", action="store_true",
                    help="Actually write (default is dry-run) for --materialize*")
    ap.add_argument("--json", action="store_true", help="Full per-doc drift as JSON")
    ap.add_argument("--lines", action="store_true",
                    help="Per-progression-line census: size, in-window accretion, "
                         "and DENSE/OPENING/CLOSED state (the saturation signal)")
    ap.add_argument("--window", type=int, default=60, metavar="DAYS",
                    help="With --lines/--write-census: accretion window in days (default 60)")
    ap.add_argument("--write-census", nargs="?", const=str(CENSUS_PATH), metavar="PATH",
                    help="Regenerate SATURATED_LINES.md from the corpus-wide line census "
                         "(ignores --category: the file is the whole-corpus document)")
    ap.add_argument("--census-delta", nargs="?", const=str(CENSUS_PATH), metavar="PATH",
                    help="Compare today's census against a previously rendered "
                         "SATURATED_LINES.md and report dense-line movement. Reads only; "
                         "run it BEFORE --write-census overwrites the comparison base")
    ap.add_argument("--check-membership", action="store_true",
                    help="Report docs whose lineage edges cluster into a FOREIGN "
                         "category's progression line that does not list them as a member")
    ap.add_argument("--min-edges", type=int, default=2, metavar="N",
                    help="With --check-membership: minimum lineage edges into one "
                         "foreign category to report (default 2)")
    ap.add_argument("--check-temporal", action="store_true",
                    help="Report temporal reversals: date-inconsistent related[] kinds (A) "
                         "and prose that frames a future doc as an antecedent (B)")
    ap.add_argument("--fix-kinds", action="store_true",
                    help="With --check-temporal: rewrite the (A) date-inconsistent kinds "
                         "to match date order (holds the catalog lock)")
    args = ap.parse_args()

    cat = load_catalog()
    entries = cat["entries"]
    index_iso_dates(entries)

    # id <-> abs path resolution
    path_to_id = {}
    for e in entries:
        abs_path = (ROOT / e["file"]).resolve()
        path_to_id[abs_path] = e["id"]

    if args.census_delta:
        rows = line_census(entries, path_to_id, None, args.window)
        print(census_delta(rows, args.census_delta))
        return

    if args.write_census:
        rows = line_census(entries, path_to_id, None, args.window)
        out_path, text = write_census(rows, args.window, args.write_census)
        out_path.write_text(text, encoding="utf-8")
        from collections import Counter
        c = Counter(r["state"] for r in rows)
        rel = out_path.relative_to(ROOT) if out_path.is_relative_to(ROOT) else out_path
        print(f"wrote {rel} - {len(rows)} lines, DENSE {c['DENSE']} "
              f"({sum(r['members'] for r in rows if r['state'] == 'DENSE')} documents)")
        return

    if args.lines:
        rows = line_census(entries, path_to_id, args.category, args.window)
        if args.json:
            print(json.dumps(rows, ensure_ascii=False, indent=2))
            return
        print(f"{'state':8s} {'line':30s} {'category':20s} {'n':>4} {'body':>5} "
              f"{'+{}d'.format(args.window):>6} {'last':>11} {'nolink':>6}")
        for r in rows:
            print(f"{r['state']:8s} {r['line'][:30]:30s} {r['category'][:20]:20s} "
                  f"{r['members']:4d} {r['body']:5d} {r['recent']:6d} {r['last']:>11} "
                  f"{r['unlinked'] or '':>6}")
        from collections import Counter
        c = Counter(r["state"] for r in rows)
        print(f"\n{len(rows)} lines - DENSE {c['DENSE']} / SPARSE {c['SPARSE']} "
              f"/ OPENING {c['OPENING']} / CLOSED {c['CLOSED']} / other {c['-']}")
        print("DENSE  n>=11 (75th pct) and still accreting -> a natural extension "
              "is saturation-demoted two steps; a bridge across lines is not.")
        print("SPARSE n<6, OPENING line began inside the window -> the rule's "
              "own guard: never demote an early document here.")
        return

    if args.check_membership:
        rows = check_membership(entries, path_to_id, args.category, args.min_edges,
                                quiet=args.json)
        if args.json:
            print(json.dumps(rows, ensure_ascii=False, indent=2))
        return

    if args.check_temporal:
        kind_errs, _ = check_temporal(entries, path_to_id, args.category)
        if args.fix_kinds and kind_errs:
            bc = _load_build_catalog()
            # Serialize the whole load->modify->save: this tree has parallel writers.
            with bc.catalog_lock():
                cat2 = bc.load_catalog()
                by2 = {e["id"]: e for e in cat2["entries"]}
                fixed = 0
                for a, b, _old, _why in kind_errs:
                    ea = by2.get(a)
                    if not ea:
                        continue
                    da, db = norm_date_id(a), norm_date_id(b)
                    correct = "successor" if db > da else "predecessor" if db < da else "peer"
                    for r in (ea.get("related") or []):
                        if r.get("id") == b and r.get("kind") != correct:
                            r["kind"] = correct
                            fixed += 1
                bc.save_catalog(cat2)
            print(f"\n[A] rewrote {fixed} date-inconsistent kinds (catalog.json saved)")
        elif kind_errs:
            print(f"\n(pass --fix-kinds to rewrite the {len(kind_errs)} (A) kinds above)")
        return

    if args.candidates:
        candidates_view(args.candidates, entries, path_to_id)
        return

    if args.materialize or args.materialize_starred:
        if args.materialize_starred:
            anchors = [e["id"] for e in entries if e.get("starred")]
        else:
            anchors = [args.materialize]
            if args.materialize not in {e["id"] for e in entries}:
                m = [e["id"] for e in entries if e["id"].endswith(args.materialize)]
                if len(m) == 1:
                    anchors = m
                elif len(m) > 1:
                    print("Ambiguous id; matches:", *("  " + x for x in m), sep="\n", file=sys.stderr)
                    return
        materialize_docs(anchors, entries, path_to_id, args.apply)
        return

    scoped = [e for e in entries
              if not args.category or e.get("category") == args.category]

    per_doc = []
    for e in scoped:
        eid = e["id"]
        abs_path = (ROOT / e["file"]).resolve()
        prose = extract_prose_edges(abs_path, path_to_id, eid)
        graph = {r["id"] for r in (e.get("related") or []) if r.get("id")}
        per_doc.append({
            "id": eid,
            "category": e.get("category"),
            "type": e.get("type"),
            "prose": prose,
            "graph": graph,
            "prose_not_graph": prose - graph,
            "graph_not_prose": graph - prose,
        })

    if args.json:
        out = [{k: (sorted(v) if isinstance(v, set) else v) for k, v in d.items()}
               for d in per_doc]
        print(json.dumps(out, ensure_ascii=False, indent=2))
        return

    if args.list:
        key = {"prose-not-graph": "prose_not_graph",
               "graph-not-prose": "graph_not_prose",
               "isolated": None}[args.list]
        if args.list == "isolated":
            rows = [d for d in per_doc if not d["prose"] and not d["graph"]]
            for d in rows:
                print(f"{d['id']}  [{d['type']}]")
            print(f"\n{len(rows)} isolated docs (no prose, no graph edge)", file=sys.stderr)
        else:
            rows = [d for d in per_doc if d[key]]
            for d in rows:
                missing = ", ".join(sorted(d[key]))
                print(f"{d['id']}  [{d['type']}]  -> {missing}")
            print(f"\n{len(rows)} docs with {args.list} drift", file=sys.stderr)
        return

    # --- summary ---
    n = len(per_doc)
    with_prose = sum(1 for d in per_doc if d["prose"])
    with_graph = sum(1 for d in per_doc if d["graph"])
    isolated = sum(1 for d in per_doc if not d["prose"] and not d["graph"])
    prose_only = sum(1 for d in per_doc if d["prose"] and not d["graph"])
    graph_only = sum(1 for d in per_doc if d["graph"] and not d["prose"])
    both = sum(1 for d in per_doc if d["prose"] and d["graph"])

    total_prose_edges = sum(len(d["prose"]) for d in per_doc)
    total_graph_edges = sum(len(d["graph"]) for d in per_doc)
    drift_pn = sum(len(d["prose_not_graph"]) for d in per_doc)
    drift_gp = sum(len(d["graph_not_prose"]) for d in per_doc)
    docs_pn = sum(1 for d in per_doc if d["prose_not_graph"])

    scope = args.category or "ALL"
    print(f"=== progression drift — scope: {scope} ({n} docs) ===\n")
    print(f"  docs with prose lineage links : {with_prose:5d}  ({100*with_prose//n if n else 0}%)")
    print(f"  docs with related[] graph edge: {with_graph:5d}  ({100*with_graph//n if n else 0}%)")
    print()
    print(f"  prose & graph (both)          : {both:5d}")
    print(f"  prose only (NOT materialized) : {prose_only:5d}  <- loop-closing backlog")
    print(f"  graph only (no prose)         : {graph_only:5d}")
    print(f"  isolated (neither)            : {isolated:5d}  <- broken-link OR standalone")
    print()
    print(f"  total prose edges             : {total_prose_edges:5d}")
    print(f"  total graph edges             : {total_graph_edges:5d}")
    print(f"  prose edges NOT in graph       : {drift_pn:5d}  (across {docs_pn} docs)")
    print(f"  graph edges NOT in prose       : {drift_gp:5d}")
    if total_prose_edges:
        materialized = 100 * (total_prose_edges - drift_pn) // total_prose_edges
        print(f"\n  prose->graph materialization  : {materialized}%  "
              f"(how much prose lineage is mirrored in related[])")

    # Third axis, surfaced here rather than only under --check-membership.
    # It is the one drift a doc's own record cannot show (line membership lives
    # in a category's AGENTS.md, not in the doc), so nothing else in this summary
    # would hint at it -- and a backlog only visible behind a flag you have to
    # know to type is a backlog nobody sees. Counts only; --check-membership
    # prints the ranked worklist.
    mrows = check_membership(entries, path_to_id, args.category, quiet=True)
    m_orphan = {r["id"] for r in mrows if r["orphan"]}
    m_cross = [r for r in mrows if not r["orphan"]]
    m_strong = [r for r in m_cross if r["line_hits"] >= 2]
    print(f"\n  --- line membership (see --check-membership) ---")
    print(f"  foreign-line candidates       : {len(m_cross):5d}  "
          f"(neighbours agreeing on one line: {len(m_strong)})")
    print(f"  docs in NO AGENTS.md line     : {len(m_orphan):5d}  "
          f"<- fix at home first")


if __name__ == "__main__":
    main()
