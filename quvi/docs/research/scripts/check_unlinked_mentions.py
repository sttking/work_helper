#!/usr/bin/env python3
"""Find plain-text mentions of registered documents that should be markdown links.

A markdown link is already machine-resolvable (find_inbound_refs.py picks it up via
`markdown_links`), and `progression_drift.py` can only reach a doc that already has
graph edges. The one citation shape no tool sees is an *unlinked* mention — a doc
named by title in prose, with no link and no `(YYMMDD)`. That is how a genuine
lineage edge stays invisible indefinitely.

This finds them. A line is reported when it contains **every** title token of a
registered doc and each of those tokens is rare enough corpus-wide to make the
coincidence implausible (per-token IDF floor). Measured 2026-08-30 on 3,930
entries: 21 candidates at --floor 4.5, of which 13 were genuine (62%).

Usage:
    check_unlinked_mentions.py <category/stem>...   # both directions for these docs
    check_unlinked_mentions.py --all                # whole corpus sweep
    check_unlinked_mentions.py --category nl2sql
    check_unlinked_mentions.py --all --floor 4.0    # wider net, lower precision
"""
import argparse, collections, json, math, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SKIP_DIRS = {"daily_check", ".tmp", ".git", ".claude",
             "node_modules", "competitors", "scripts"}
STOP = set("""a an the of for and or in on to with without is are be been as at by from that this these those
it its we our your their they he she his her not just how what why when where which who whom can could do does
did via using use used new towards toward into over under about more less than then so but if else all any some
one two three no yes vs versus""".split())

WORD = re.compile(r"[A-Za-z0-9]+")
MD_LINK = re.compile(r"\[([^\]]*)\]\(([^)]+\.md)\)")


def title_tokens(stem):
    out, seen = [], set()
    for part in re.split(r"[_\-]", re.sub(r"^\d{6}_", "", stem)):
        t = re.sub(r"[^a-z0-9]", "", part.lower())
        if t in ("paper", "blog") or len(t) < 3 or t in STOP or t in seen:
            continue
        seen.add(t)
        out.append(t)
    return out


def load_targets():
    cat = json.load(open(os.path.join(ROOT, "catalog.json")))
    targets = {}
    for e in cat["entries"]:
        stem = os.path.splitext(os.path.basename(e["file"]))[0]
        m = re.match(r"^(\d{6})_", stem)
        targets[e["file"]] = {"stem": stem, "date": m.group(1) if m else None,
                              "toks": title_tokens(stem)}
    return targets


def scan_files():
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS and not d.startswith(".git")]
        for fn in filenames:
            if not fn.endswith(".md") or fn == "AGENTS.md":
                continue
            yield os.path.relpath(os.path.join(dirpath, fn), ROOT)


def find(targets, want, floor):
    """want: set of target ids to look for, or None for all."""
    df = collections.Counter()
    for t in targets.values():
        df.update(set(t["toks"]))
    n = len(targets)
    idf = lambda w: math.log(n / (1 + df[w]))

    pool = {f: t for f, t in targets.items()
            if len(t["toks"]) >= 4 and min(idf(w) for w in t["toks"]) >= floor
            and (want is None or f in want)}
    by_rare = collections.defaultdict(list)
    for f, t in pool.items():
        by_rare[min(t["toks"], key=lambda w: df[w])].append(f)

    hits = []
    for rel in scan_files():
        try:
            text = open(os.path.join(ROOT, rel)).read()
        except OSError:
            continue
        fenced = False
        for i, raw in enumerate(text.split("\n"), 1):
            if raw.lstrip().startswith("```"):
                fenced = not fenced
                continue
            if fenced or len(raw) < 40:
                continue
            words = {w.lower() for w in WORD.findall(raw)}
            cands = set()
            for w in words:
                cands.update(by_rare.get(w, ()))
            if not cands:
                continue
            linked = {m.group(2) for m in MD_LINK.finditer(raw)}
            linked_stems = {os.path.splitext(os.path.basename(d))[0] for d in linked}
            for f in cands:
                t = pool[f]
                if f == rel or t["stem"] in raw:
                    continue
                if any(t["stem"] in dest for dest in linked):
                    continue
                if not all(w in words for w in t["toks"]):
                    continue
                # Sibling suppression: the line already links a *different* registered doc
                # whose title overlaps this one heavily — that sibling is the real referent,
                # not this doc. (Measured: this is the single largest false-positive source,
                # e.g. "Catastrophic Forgetting / Low-Rank PEFT" vs "Low-Rank Adaptation
                # Reduces Catastrophic Forgetting", 7 of 13 corpus hits on 2026-08-30.)
                sibling = False
                for other, ot in targets.items():
                    if other == f or ot["stem"] not in linked_stems or not ot["toks"]:
                        continue
                    shared = len(set(t["toks"]) & set(ot["toks"])) / len(t["toks"])
                    if shared >= 0.6:
                        sibling = True
                        break
                if sibling:
                    continue
                hits.append((f, rel, i, raw.strip()))
    return hits


def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("docs", nargs="*", help="category/stem of docs to check (both directions)")
    ap.add_argument("--all", action="store_true", help="sweep the whole corpus")
    ap.add_argument("--category", help="limit targets to one category")
    ap.add_argument("--floor", type=float, default=4.5,
                    help="per-token IDF floor; lower = wider net, lower precision (default 4.5)")
    ap.add_argument("--max-per-target", type=int, default=3,
                    help="a title matching more lines than this is topic vocabulary, not a "
                         "citation name; such targets are summarized instead of listed (default 3)")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args()

    targets = load_targets()
    if args.all:
        want = None
    elif args.category:
        want = {f for f in targets if f.startswith(args.category + "/")}
    elif args.docs:
        want = set()
        for d in args.docs:
            d = d[:-3] if d.endswith(".md") else d
            match = [f for f in targets if os.path.splitext(f)[0] == d]
            if not match:
                print(f"not in catalog: {d}", file=sys.stderr)
                return 2
            want.update(match)
    else:
        ap.error("give one or more docs, or --all / --category")

    hits = find(targets, want, args.floor)

    # When specific docs were named, also report mentions *inside* those docs.
    if want is not None:
        inside = [h for h in find(targets, None, args.floor)
                  if h[1] in {os.path.splitext(f)[0] + ".md" for f in want}]
        hits = {(h[0], h[1], h[2]): h for h in hits + inside}.values()
        hits = sorted(hits)

    # A title that matches many lines is domain vocabulary, not a name anyone cites
    # (e.g. "Catastrophic Forgetting / Low-Rank PEFT" matches every sentence on the topic).
    counts = collections.Counter(h[0] for h in hits)
    noisy = {t for t, c in counts.items() if c > args.max_per_target}
    listed = [h for h in hits if h[0] not in noisy]

    if args.json:
        print(json.dumps({"mentions": [{"target": t, "file": f, "line": i, "text": s}
                                       for t, f, i, s in listed],
                          "generic_titles": {t: counts[t] for t in sorted(noisy)}}, indent=1))
        return 0

    if not listed and not noisy:
        print(f"no unlinked mentions (floor={args.floor})")
        return 0
    hits = listed
    print(f"{len(hits)} unlinked mention(s) — a registered doc named in prose with no link "
          f"(floor={args.floor}, ~62% genuine at 4.5; verify each before acting)\n")
    for t, f, i, s in hits:
        print(f"  {t}")
        print(f"    named in {f}:{i}")
        print(f"    {s[:220]}")
        print(f"    → if genuine: linkify the phrase, then")
        print(f"      python3 docs/research/scripts/build_catalog.py relate {os.path.splitext(f)[0]} "
              f"{os.path.splitext(t)[0]} --kind <predecessor|successor|peer> --note '...'")
        print()
    print("Not genuine when: the phrase is the citing doc's own section heading; the target "
          "postdates the citing doc; a near-identical sibling title is the real referent.")
    if noisy:
        print(f"\nSuppressed — title reads as topic vocabulary, not a citable name "
              f"(>{args.max_per_target} matches; raise --max-per-target to see them):")
        for t in sorted(noisy):
            print(f"  {t}  ({counts[t]} matches)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
