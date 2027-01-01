#!/usr/bin/env python3
"""
validate_catalog.py — structural validator for catalog.json's Tier 4 graph.

Checks three classes of issues:

1. **Dangling related refs** — `entry.related[*].id` that don't exist in catalog.
2. **Bidirectionality drift** — A.related contains B, but B.related does not contain A.
3. **Cluster fragmentation** — entries sharing >= MIN_OVERLAP keywords/topics with
   zero cross-references between them. Informational only (heuristic).

Exit codes:
    0 — no issues (or warnings only, default mode)
    1 — issues found AND --strict was passed

Usage:
    python3 docs/research/scripts/validate_catalog.py
    python3 docs/research/scripts/validate_catalog.py --strict
    python3 docs/research/scripts/validate_catalog.py --skip-fragments     # only dangling + bidi
    python3 docs/research/scripts/validate_catalog.py --min-overlap 3      # tighten fragment heuristic
    python3 docs/research/scripts/validate_catalog.py --top 20             # cap fragment report
    python3 docs/research/scripts/validate_catalog.py --category coding_agent  # limit fragment scan
"""

import argparse
import json
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATALOG_PATH = ROOT / "catalog.json"


def load_catalog() -> dict:
    if not CATALOG_PATH.exists():
        print(f"Error: {CATALOG_PATH} does not exist", file=sys.stderr)
        sys.exit(2)
    with open(CATALOG_PATH, "r", encoding="utf-8") as f:
        return json.load(f)


def check_dangling(entries: list[dict]) -> list[tuple[str, str]]:
    """Find related.id references that don't exist in the catalog."""
    ids = {e["id"] for e in entries}
    dangling = []
    for entry in entries:
        for ref in entry.get("related") or []:
            target = ref.get("id")
            if target and target not in ids:
                dangling.append((entry["id"], target))
    return dangling


def check_bidirectionality(entries: list[dict]) -> list[tuple[str, str, str]]:
    """Find A→B references where B does NOT contain a reverse reference to A.

    Returns list of (source_id, target_id, forward_kind).
    """
    by_id = {e["id"]: e for e in entries}
    drift = []
    for entry in entries:
        a_id = entry["id"]
        for ref in entry.get("related") or []:
            b_id = ref.get("id")
            if not b_id or b_id not in by_id:
                continue  # dangling — handled separately
            b_related = by_id[b_id].get("related") or []
            has_reverse = any(r.get("id") == a_id for r in b_related)
            if not has_reverse:
                drift.append((a_id, b_id, ref.get("kind", "?")))
    return drift


def check_fragments(entries: list[dict], min_overlap: int, category_filter: str | None) -> list[dict]:
    """Find pairs of entries sharing >= min_overlap keywords/topics with no cross-ref.

    Returns list of {a_id, b_id, shared_terms} dicts, sorted by overlap desc.
    """
    # Pre-compute lowered term sets and related-id sets
    pool = []
    for e in entries:
        if category_filter and e.get("category") != category_filter:
            continue
        terms = set()
        for k in (e.get("keywords") or []):
            if k:
                terms.add(k.lower().strip())
        for t in (e.get("topics") or []):
            if t:
                terms.add(t.lower().strip())
        related_ids = {r.get("id") for r in (e.get("related") or []) if r.get("id")}
        pool.append({"id": e["id"], "terms": terms, "related_ids": related_ids, "category": e.get("category")})

    # Term-to-entries index for efficient pairing (skip pairs with no shared terms)
    term_to_entries = defaultdict(list)
    for idx, p in enumerate(pool):
        for t in p["terms"]:
            term_to_entries[t].append(idx)

    candidate_pairs = set()
    for indices in term_to_entries.values():
        if len(indices) < 2:
            continue
        # Skip super-common terms that would explode pairs
        if len(indices) > 50:
            continue
        for i in range(len(indices)):
            for j in range(i + 1, len(indices)):
                a, b = indices[i], indices[j]
                if a > b:
                    a, b = b, a
                candidate_pairs.add((a, b))

    fragments = []
    for a_idx, b_idx in candidate_pairs:
        a = pool[a_idx]
        b = pool[b_idx]
        shared = a["terms"] & b["terms"]
        if len(shared) < min_overlap:
            continue
        # Skip if already cross-referenced (in either direction)
        if b["id"] in a["related_ids"] or a["id"] in b["related_ids"]:
            continue
        fragments.append({
            "a_id": a["id"],
            "b_id": b["id"],
            "shared_count": len(shared),
            "shared_terms": sorted(shared),
            "same_category": a["category"] == b["category"],
        })

    fragments.sort(key=lambda f: (-f["shared_count"], f["a_id"], f["b_id"]))
    return fragments


def main():
    parser = argparse.ArgumentParser(
        description="Structural validator for catalog.json (Tier 4 graph)"
    )
    parser.add_argument("--strict", action="store_true", default=False,
                        help="Exit nonzero if any issues found")
    parser.add_argument("--skip-fragments", action="store_true", default=False,
                        help="Skip cluster-fragmentation heuristic")
    parser.add_argument("--min-overlap", type=int, default=4,
                        help="Min shared keywords/topics for fragment detection (default: 4)")
    parser.add_argument("--top", type=int, default=15,
                        help="Max fragments to display (default: 15)")
    parser.add_argument("--category", default=None,
                        help="Limit fragment scan to one category")
    parser.add_argument("--json", action="store_true", default=False,
                        help="Emit machine-readable JSON report to stdout")
    args = parser.parse_args()

    catalog = load_catalog()
    entries = catalog.get("entries", [])

    report = {
        "total_entries": len(entries),
        "with_related": sum(1 for e in entries if e.get("related")),
        "dangling": check_dangling(entries),
        "bidirectionality_drift": check_bidirectionality(entries),
        "fragments": [] if args.skip_fragments else check_fragments(entries, args.min_overlap, args.category),
    }

    if args.json:
        json.dump(report, sys.stdout, ensure_ascii=False, indent=2, default=list)
        print()
    else:
        print(f"catalog.json: {report['total_entries']} entries, {report['with_related']} with related refs")
        print()

        # 1. Dangling refs
        if report["dangling"]:
            print(f"❌ {len(report['dangling'])} DANGLING related refs (target does not exist):")
            for src, tgt in report["dangling"]:
                print(f"   {src} → {tgt}")
            print()
        else:
            print("✓ No dangling related refs")

        # 2. Bidirectionality
        if report["bidirectionality_drift"]:
            print(f"⚠ {len(report['bidirectionality_drift'])} one-way related refs (missing reverse):")
            for src, tgt, kind in report["bidirectionality_drift"]:
                print(f"   {src} -[{kind}]→ {tgt}   (no reverse)")
            print(f"\n   Fix with:  python3 docs/research/scripts/build_catalog.py relate <a> <b> --kind <K>")
            print()
        else:
            print("✓ All related refs are bidirectional")

        # 3. Fragments
        if not args.skip_fragments:
            frags = report["fragments"]
            if frags:
                shown = frags[:args.top]
                print(f"💡 {len(frags)} candidate fragmentation pairs "
                      f"(shared >= {args.min_overlap} terms, no cross-ref). Showing top {len(shown)}:")
                for f in shown:
                    badge = "[same-cat]" if f["same_category"] else "[cross-cat]"
                    print(f"   {badge} {f['a_id']} ↔ {f['b_id']}  ({f['shared_count']} shared)")
                    print(f"        shared: {', '.join(f['shared_terms'][:6])}"
                          f"{'...' if len(f['shared_terms']) > 6 else ''}")
                if len(frags) > args.top:
                    print(f"   ({len(frags) - args.top} more — pass --top to see more)")
                print(f"\n   These are *heuristic* candidates — review and link with `relate` if appropriate.")
                print()
            else:
                print(f"✓ No fragmentation candidates at --min-overlap {args.min_overlap}")

    has_errors = bool(report["dangling"])
    has_warnings = bool(report["bidirectionality_drift"])

    if args.strict and (has_errors or has_warnings):
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
