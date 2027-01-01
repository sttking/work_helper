#!/usr/bin/env python3
"""Enforce the blog `## Summary` shape: 3 flat bullets, <=200 char each, <=600 char total.

Why this exists: the previous spec said "3-5 sentences", which bounds punctuation but not
information. The corpus obeyed it while doubling in length (2024 median 777 char -> 2026 median
1,269, at a flat 4-5 sentences the whole way). Nothing measured Summary length, so the drift was
invisible until someone counted. This is the thing that counts — run it and the drift cannot come
back silently, whatever the template says.

  check_summary_shape.py                 report violations, exit 1 if any
  check_summary_shape.py --summary       band counts only (no per-doc lines)
  check_summary_shape.py --band '>2500'  restrict to one length band
  check_summary_shape.py --json          machine-readable, for batching a retrofit
  check_summary_shape.py --quiet         exit code only

Scope: blog-side `## Summary` only. Papers use `## Abstract` and are deliberately out of scope --
the Abstract reads well as prose and is not the section readers skip (TODO.md, "Settled -- papers
keep prose"). Do not extend this check to `## Abstract` on consistency grounds.

Section boundary: the Summary ends at the NEXT HEADING OF ANY LEVEL, so the `### Progression`
subsection that sits under it is excluded. Progression is its own field with its own rules; folding
it into the measurement inflates every doc into the top band and makes the number useless.

catalog.json is only ever READ here, so this needs no catalog lock.
"""

import argparse
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

MAX_TOTAL = 600
MAX_BULLET = 200
MAX_BULLETS = 3

SUMMARY_RE = re.compile(r"^## Summary\s*$\n(.*?)(?=^#{1,6} |\Z)", re.S | re.M)
BULLET_RE = re.compile(r"^- (.*)$", re.M)
SUBBULLET_RE = re.compile(r"^(?:\s{2,}|\t)[-*+] ", re.M)
BOLD_RE = re.compile(r"\*\*(.+?)\*\*", re.S)

BANDS = [
    ("<=600", lambda n: n <= 600),
    ("601-1200", lambda n: 601 <= n <= 1200),
    ("1201-2500", lambda n: 1201 <= n <= 2500),
    (">2500", lambda n: n > 2500),
]


def band_of(n):
    for name, pred in BANDS:
        if pred(n):
            return name
    return "?"


def check(path):
    """Return a finding dict, or None if the doc carries no `## Summary` at all."""
    with open(path, encoding="utf-8") as fh:
        text = fh.read()
    m = SUMMARY_RE.search(text)
    if not m:
        return None
    body = m.group(1).strip()
    bullets = [b.strip() for b in BULLET_RE.findall(body)]

    # Prose detection: any non-blank line that is not a top-level bullet and not a
    # continuation indented under one.
    prose_lines = [
        ln for ln in body.split("\n")
        if ln.strip() and not ln.startswith("- ") and not ln.startswith(" ") and not ln.startswith("\t")
    ]

    violations = []
    if len(body) > MAX_TOTAL:
        violations.append(f"total {len(body)} > {MAX_TOTAL}")
    if prose_lines:
        violations.append(f"not bullet-shaped ({len(prose_lines)} prose line(s))")
    elif len(bullets) > MAX_BULLETS:
        violations.append(f"{len(bullets)} bullets > {MAX_BULLETS}")
    over = [len(b) for b in bullets if len(b) > MAX_BULLET]
    if over:
        violations.append(f"{len(over)} bullet(s) > {MAX_BULLET} (max {max(over)})")
    if SUBBULLET_RE.search(body):
        violations.append("sub-bullets present")
    # A "bold run" is a long emphasised span, not incidental **term** markup.
    long_bold = [s for s in BOLD_RE.findall(body) if len(s) > 60]
    if long_bold:
        violations.append(f"{len(long_bold)} bold run(s) > 60 char")

    return {
        "chars": len(body),
        "bullets": len(bullets),
        "band": band_of(len(body)),
        "violations": violations,
    }


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--summary", action="store_true", help="band counts only, no per-doc lines")
    ap.add_argument("--band", choices=[b[0] for b in BANDS], help="restrict output to one band")
    ap.add_argument("--category", help="restrict output to one category")
    ap.add_argument("--json", action="store_true", help="emit findings as JSON")
    ap.add_argument("--quiet", "-q", action="store_true", help="exit code only")
    ap.add_argument("--limit", type=int, default=0, help="show at most N per-doc lines (0 = all)")
    args = ap.parse_args()

    with open(os.path.join(ROOT, "catalog.json"), encoding="utf-8") as fh:
        entries = json.load(fh)["entries"]

    findings, clean, no_summary = [], 0, 0
    for entry in entries:
        path = os.path.join(ROOT, entry["file"])
        if not os.path.exists(path):
            continue
        result = check(path)
        if result is None:
            no_summary += 1
            continue
        result["file"] = entry["file"]
        result["category"] = entry["category"]
        if result["violations"]:
            findings.append(result)
        else:
            clean += 1

    shown = findings
    if args.band:
        shown = [f for f in shown if f["band"] == args.band]
    if args.category:
        shown = [f for f in shown if f["category"] == args.category]
    shown.sort(key=lambda f: -f["chars"])

    if args.json:
        json.dump(shown, sys.stdout, indent=2, ensure_ascii=False)
        print()
        return 1 if findings else 0

    if not args.quiet:
        total = clean + len(findings)
        print(f"blog `## Summary` shape check — {total} docs carry one "
              f"({no_summary} do not: papers use `## Abstract`, out of scope)")
        print(f"  compliant: {clean}   violating: {len(findings)}")

        counts = {name: 0 for name, _ in BANDS}
        for f in findings:
            counts[f["band"]] += 1
        print("\n  violations by band")
        for name, _ in BANDS:
            n = counts[name]
            pct = (100.0 * n / len(findings)) if findings else 0.0
            print(f"    {name:<10} {n:>5}  {pct:>4.0f}%")

        by_cat = {}
        for f in findings:
            by_cat[f["category"]] = by_cat.get(f["category"], 0) + 1
        print("\n  violations by category")
        for cat, n in sorted(by_cat.items(), key=lambda kv: -kv[1]):
            print(f"    {cat:<22} {n:>5}")

        if not args.summary and shown:
            label = f" [{args.band}]" if args.band else ""
            label += f" [{args.category}]" if args.category else ""
            print(f"\n  offenders{label} — {len(shown)} shown")
            for f in (shown[:args.limit] if args.limit else shown):
                print(f"    {f['chars']:>6} {f['bullets']:>2}bul  {f['file']}")
                print(f"           {'; '.join(f['violations'])}")

    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
