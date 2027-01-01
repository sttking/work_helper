#!/usr/bin/env python3
"""Migrate `Title(YYMMDD)` text mentions to `[Title (YYMMDD)](path.md)` markdown links.

Source of truth for which mentions to migrate: find_inbound_refs.py output.
Run on zero-inbound docs to wire up missing cross-links.

Usage:
    python3 docs/research/scripts/migrate_text_mentions_to_links.py --dry-run [--category nl2sql]
    python3 docs/research/scripts/migrate_text_mentions_to_links.py --apply [--category nl2sql]
"""
import argparse
import json
import re
import subprocess
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DATE_PAREN_RE = re.compile(r"\((\d{6})\)")
MD_LINK_RE = re.compile(r"\[([^\]]*)\]\(([^)]+\.md)\)")
INLINE_CODE_RE = re.compile(r"`[^`\n]+`")

# Title-extraction patterns: walk backwards from `(YYMMDD)`
# Priority order matters: check bold first, then 「」, then bare word
BOLD_RE = re.compile(r"\*\*([^*\n]+?)\*\*\s*$")
KBRACKET_RE = re.compile(r"「([^」\n]+)」\s*$")
BARE_RE = re.compile(r"([A-Za-z0-9][\w\-\.]*(?:[ -][A-Za-z0-9][\w\-\.]*){0,3})\s*$")


def load_catalog():
    with open(ROOT / "catalog.json") as f:
        return json.load(f)


def build_date_to_target(category: str, cat: dict) -> dict:
    """Build {YYMMDD: (file_path, file_stem)} for zero-inbound docs in category."""
    out = {}
    for e in cat["entries"]:
        if e["category"] != category:
            continue
        if e.get("inbound_count", 0) > 0:
            continue
        stem = Path(e["file"]).stem
        m = re.match(r"^(\d{6})_", stem)
        if not m:
            continue
        date = m.group(1)
        # If duplicate date (rare), prefer first
        if date not in out:
            out[date] = (e["file"], stem)
    return out


def run_find_inbound(target_path_no_ext: str) -> dict:
    r = subprocess.run(
        ["python3", str(ROOT / "scripts" / "find_inbound_refs.py"), target_path_no_ext],
        capture_output=True, text=True, cwd=ROOT,
    )
    if r.returncode != 0:
        return {"text_mentions": [], "markdown_links": {"related_posts": [], "agents_md": [], "body": []}}
    return json.loads(r.stdout)


def make_replacement(line: str, date: str, target_file: str) -> tuple[str | None, str]:
    """Replace `Title(YYMMDD)` with `[Title (YYMMDD)](target_file)` for ONE date occurrence.

    Returns (new_line, mode) where mode is 'bold' / 'kbracket' / 'bare' / 'skip'.
    If no safe replacement found, returns (None, reason).
    """
    pat = f"({date})"
    idx = line.find(pat)
    if idx < 0:
        return None, "date-not-found"

    # Check if (YYMMDD) is already inside a markdown link `[...](...{date}...)`
    # by checking if there's a `[` before and `](` after this position structure
    # Simpler: check if the position is within an existing markdown link
    masked = INLINE_CODE_RE.sub(lambda m: " " * len(m.group(0)), line)
    for ml in MD_LINK_RE.finditer(masked):
        if ml.start() <= idx < ml.end():
            return None, "already-in-link"

    # Look at the chars right before `(YYMMDD)`:
    # If the preceding char is `]` (end of link bracket), this date may be part of link text
    # Skip in that case
    prefix = line[:idx]
    if prefix.rstrip().endswith("]"):
        return None, "after-bracket"

    # Now try to identify the title preceding the date
    # Title might be separated by zero, one, or multiple spaces from `(`
    # We allow 0-1 space between title and `(`
    # Try patterns in order
    title_end = idx  # the position of `(`
    # Strip optional 1-2 spaces between title and `(`
    if prefix.endswith(" "):
        prefix_no_space = prefix.rstrip(" ")
    else:
        prefix_no_space = prefix

    # Try bold **TITLE**
    m = BOLD_RE.search(prefix_no_space)
    if m:
        title = m.group(1).strip()
        title_start = m.start()
        # New: replace `**Title** (date)` or `**Title**(date)` with `**[Title (date)](file)**`
        before = line[:title_start]
        # date end position
        date_end = idx + len(pat)
        new_line = f"{before}**[{title} ({date})]({target_file})**{line[date_end:]}"
        return new_line, "bold"

    # Try 「TITLE」
    m = KBRACKET_RE.search(prefix_no_space)
    if m:
        title = m.group(1).strip()
        title_start = m.start()
        before = line[:title_start]
        date_end = idx + len(pat)
        new_line = f"{before}[「{title}」 ({date})]({target_file}){line[date_end:]}"
        return new_line, "kbracket"

    # Try bare word(s)
    m = BARE_RE.search(prefix_no_space)
    if m:
        title = m.group(1).strip()
        # Don't accept titles that are too generic (single very-short word)
        if len(title) < 2:
            return None, "title-too-short"
        title_start = m.start()
        before = line[:title_start]
        date_end = idx + len(pat)
        new_line = f"{before}[{title} ({date})]({target_file}){line[date_end:]}"
        return new_line, "bare"

    return None, "no-title-found"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--category", default="nl2sql")
    ap.add_argument("--apply", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--limit", type=int, default=None, help="Limit targets processed (debug)")
    args = ap.parse_args()
    if not (args.apply or args.dry_run):
        sys.exit("must specify --dry-run or --apply")

    cat = load_catalog()
    date_to_target = build_date_to_target(args.category, cat)
    print(f"# {args.category}: {len(date_to_target)} zero-inbound dates", file=sys.stderr)

    # For each target, gather text_mentions
    # plan[source_file] = list of (line_num, line_text, date, target_file, mode_or_reason)
    plan = defaultdict(list)
    skip_reasons = defaultdict(int)
    seen_targets = 0
    for date, (target_file, stem) in sorted(date_to_target.items()):
        if args.limit and seen_targets >= args.limit:
            break
        target_path_no_ext = f"{args.category}/{stem}"
        d = run_find_inbound(target_path_no_ext)
        if not d["text_mentions"]:
            continue
        seen_targets += 1
        for tm in d["text_mentions"]:
            src = tm["file"]
            ln = tm["line_num"]
            line = tm["line_text"]
            new_line, mode = make_replacement(line, date, target_file)
            if new_line:
                plan[src].append({
                    "line_num": ln, "old": line, "new": new_line,
                    "date": date, "target": target_file, "mode": mode,
                })
            else:
                skip_reasons[mode] += 1

    total = sum(len(v) for v in plan.values())
    print(f"# planned replacements: {total} across {len(plan)} source files", file=sys.stderr)
    for r, n in skip_reasons.items():
        print(f"#   skipped ({r}): {n}", file=sys.stderr)

    if args.dry_run:
        # Show first N per file as preview
        for src in sorted(plan.keys())[:20]:
            print(f"\n=== {src} ({len(plan[src])} changes) ===")
            for ch in plan[src][:3]:
                print(f"  L{ch['line_num']} [{ch['mode']}] {ch['date']}")
                print(f"    OLD: {ch['old'][:150]}")
                print(f"    NEW: {ch['new'][:150]}")
        return

    # Apply: read each file, apply replacements, write back
    applied = 0
    for src, changes in plan.items():
        src_path = ROOT / src
        try:
            with open(src_path, "r", encoding="utf-8") as f:
                lines = f.readlines()
        except Exception as e:
            print(f"  skip {src}: {e}", file=sys.stderr)
            continue

        # Sort changes by line_num desc to apply bottom-up so positions don't shift
        # Group by line_num — multiple dates could be on same line
        by_line = defaultdict(list)
        for ch in changes:
            by_line[ch["line_num"]].append(ch)

        for ln in sorted(by_line.keys(), reverse=True):
            line_changes = by_line[ln]
            # If multiple replacements on same line, apply by recomputing each time
            # Start from original line; apply replacements one by one in order
            current = lines[ln - 1]
            # Strip trailing newline for matching
            had_newline = current.endswith("\n")
            current_no_nl = current.rstrip("\n")

            # Verify current matches the recorded `old`
            if line_changes[0]["old"] != current_no_nl:
                # Source file changed since plan was computed — skip
                print(f"  drift @ {src}:{ln}", file=sys.stderr)
                continue

            # Apply each change cumulatively
            for ch in line_changes:
                new_line, mode = make_replacement(current_no_nl, ch["date"], ch["target"])
                if new_line is None:
                    print(f"  re-make failed @ {src}:{ln} ({mode})", file=sys.stderr)
                    continue
                current_no_nl = new_line
                applied += 1

            lines[ln - 1] = current_no_nl + ("\n" if had_newline else "")

        with open(src_path, "w", encoding="utf-8") as f:
            f.writelines(lines)

    print(f"# applied {applied} replacements across {len(plan)} files", file=sys.stderr)


if __name__ == "__main__":
    main()
