#!/usr/bin/env python3
"""
cleanup_dangling_refs.py — Detect and clean up dangling markdown links across the storage.

A dangling reference is a markdown link whose target does not exist on disk —
either a file link `[Title](path/to/file.md)` or a *directory* (category-pointer)
link `[Title](../category/)`. Directory links are checked because a category
rename/split leaves them dangling exactly like a moved file does; they are
reported but never auto-fixed, since choosing the successor category is a
judgment call the mover has to make.

Usage:
    python3 docs/research/scripts/cleanup_dangling_refs.py --check     # Report only
    python3 docs/research/scripts/cleanup_dangling_refs.py --fix       # Auto-remove dangling links
                                                          # in `## Related Posts` sections.
                                                          # Other dangling links are reported
                                                          # for manual review.

Scope:
    - the unit (research categories, AGENTS.md, competitors/, the unit's own docs)
    - the unit's skills under the repository's .claude/skills/ (scripts/unit_paths.py),
      which link into the unit from outside it

    Skill findings are REPORT-ONLY (never --fix'ed): a dangling link there is a
    procedure pointing at a moved file, and choosing its successor is the mover's
    judgment.

Output (--check):
    Stats by section, then a per-section listing.

Output (--fix):
    Edits files in place (Related Posts only, main corpus only). Reports the rest.
"""

import argparse
import os
import re
import sys
from collections import defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from unit_paths import ROOT, unit_skill_files  # noqa: E402


SKIP_DIRS = {".claude", "scripts", "daily_check", "__pycache__", ".git"}

# Matches both file links `[T](path/to/file.md)` and *directory* links `[T](../category/)`.
# Directory links matter because a category rename/retirement (e.g. the 2026-07-12
# agent_architecture split) leaves category-pointer links dangling; matching only
# `.md` made that whole class invisible to this checker.
MD_LINK_RE = re.compile(r"\[([^\]]*)\]\(([^)]+\.md|[^)\s]*/)\)")
FENCE_RE = re.compile(r"^\s*```")
INLINE_CODE_RE = re.compile(r"`[^`\n]+`")


def mask_inline_code(line: str) -> str:
    """Replace inline-code spans `...` with same-length spaces so regex offsets are preserved."""
    return INLINE_CODE_RE.sub(lambda m: " " * len(m.group(0)), line)


def iter_md_files():
    for path in ROOT.rglob("*.md"):
        rel_parts = path.relative_to(ROOT).parts
        if any(p in SKIP_DIRS for p in rel_parts):
            continue
        yield path
    yield from unit_skill_files()


def display_path(path: Path) -> str:
    try:
        return str(path.relative_to(ROOT))
    except ValueError:
        return os.path.relpath(path, ROOT)


def normalize_link(link_path: str, source_file: Path):
    try:
        return (source_file.parent / link_path).resolve()
    except Exception:
        return None


def classify_section(file_path: Path, in_related_posts: bool) -> str:
    if not file_path.is_relative_to(ROOT):
        return "skills"  # the unit's skills outside ROOT — report-only
    if in_related_posts:
        return "related_posts"
    if file_path.name == "AGENTS.md":
        return "agents_md"
    return "body"


def scan_all() -> list:
    """Return a list of {file, line_num, line_text, link_path, section, target_resolved}."""
    findings = []
    for path in iter_md_files():
        try:
            with open(path, "r", encoding="utf-8") as f:
                lines = f.readlines()
        except Exception:
            continue

        in_fence = False
        in_related_posts = False
        for i, line in enumerate(lines, start=1):
            if FENCE_RE.match(line):
                in_fence = not in_fence
                continue
            if in_fence:
                continue

            if line.startswith("## "):
                heading = line[3:].strip().lower()
                in_related_posts = "related posts" in heading or heading == "related"

            scan_line = mask_inline_code(line)
            for m in MD_LINK_RE.finditer(scan_line):
                link_path = m.group(2)
                # Skip URLs
                if link_path.startswith(("http://", "https://", "#")):
                    continue
                resolved = normalize_link(link_path, path)
                if resolved is None or not resolved.exists():
                    findings.append({
                        "file": display_path(path),
                        "line_num": i,
                        "line_text": line.rstrip("\n"),
                        "link_path": link_path,
                        "section": classify_section(path, in_related_posts),
                        "target_resolved": str(resolved) if resolved else None,
                        # dir links are never auto-fixed: picking the successor
                        # category after a rename/split is a judgment call
                        "kind": "dir" if link_path.endswith("/") else "file",
                    })
    return findings


def report(findings: list):
    by_section = defaultdict(list)
    by_target = defaultdict(int)
    for f in findings:
        by_section[f["section"]].append(f)
        by_target[Path(f["link_path"]).name] += 1

    print(f"=== Dangling markdown links: {len(findings)} total ===\n")
    for section in ["related_posts", "agents_md", "body", "skills"]:
        items = by_section[section]
        note = ""
        if section == "skills" and items:
            note = "  (report-only — the successor of a moved file is the mover's judgment)"
        print(f"[{section}] {len(items)} items{note}")
    print()

    print("=== Top 10 most-referenced missing targets ===")
    for name, count in sorted(by_target.items(), key=lambda x: -x[1])[:10]:
        print(f"  {count:3d}  {name}")
    print()

    for section in ["related_posts", "agents_md", "body", "skills"]:
        items = by_section[section]
        if not items:
            continue
        print(f"\n=== {section} ({len(items)} items) ===")
        for f in items:
            print(f"{f['file']}:{f['line_num']}  →  {f['link_path']}")


def fix(findings: list):
    """Auto-remove related_posts lines. Report others as manual review."""
    def auto_fixable(f):
        return f["section"] == "related_posts" and f.get("kind") != "dir"

    related = [f for f in findings if auto_fixable(f)]
    others = [f for f in findings if not auto_fixable(f)]

    # Group by file → set of line numbers to delete
    by_file = defaultdict(set)
    for f in related:
        by_file[f["file"]].add(f["line_num"])

    removed_total = 0
    for rel_file, line_nums in by_file.items():
        path = ROOT / rel_file
        try:
            with open(path, "r", encoding="utf-8") as f:
                lines = f.readlines()
        except Exception as e:
            print(f"WARN: cannot read {rel_file}: {e}", file=sys.stderr)
            continue

        new_lines = []
        for i, line in enumerate(lines, start=1):
            if i in line_nums:
                removed_total += 1
                continue
            new_lines.append(line)

        with open(path, "w", encoding="utf-8") as f:
            f.writelines(new_lines)

    print(f"=== --fix complete ===")
    print(f"Removed {removed_total} dangling lines from `## Related Posts` sections "
          f"across {len(by_file)} files.")
    print(f"\nRemaining for manual review: {len(others)} dangling refs")
    print(f"  agents_md: {sum(1 for f in others if f['section'] == 'agents_md')}")
    print(f"  body:      {sum(1 for f in others if f['section'] == 'body')}")
    print(f"\nRun --check again to see the remaining items.")


def main():
    ap = argparse.ArgumentParser(description="Find and clean up dangling markdown links.")
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--check", action="store_true", help="Report dangling links")
    g.add_argument("--fix", action="store_true", help="Auto-remove related_posts entries")
    args = ap.parse_args()

    findings = scan_all()

    if args.check:
        report(findings)
    elif args.fix:
        fix(findings)


if __name__ == "__main__":
    main()
