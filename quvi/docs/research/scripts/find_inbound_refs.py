#!/usr/bin/env python3
"""
find_inbound_refs.py — Find inbound references to a target document.

Usage:
    python3 docs/research/scripts/find_inbound_refs.py <category>/<file_stem>
    python3 docs/research/scripts/find_inbound_refs.py agent_architecture/foo
    python3 docs/research/scripts/find_inbound_refs.py agent_architecture/foo.md   # extension stripped

Output: JSON to stdout
{
  "target": {"category": "...", "stem": "...", "date": "YYMMDD" or null, "title_tokens": [...]},
  "markdown_links": {
    "related_posts": [{"file": "...", "line_num": N, "line_text": "..."}, ...],
    "agents_md":     [...],
    "body":          [...]
  },
  "text_mentions": [
    {"file": "...", "line_num": N, "line_text": "...", "title_match_score": 0.0..1.0}, ...
  ]
}

Categories scanned: all category dirs (skips .claude/, scripts/, daily_check/, __pycache__).
Code blocks (```) are skipped.
"""

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

SKIP_DIRS = {".claude", "scripts", "daily_check", "__pycache__", ".git"}

MD_LINK_RE = re.compile(r"\[([^\]]*)\]\(([^)]+\.md)\)")
DATE_PAREN_RE = re.compile(r"\((\d{6})\)")
FENCE_RE = re.compile(r"^\s*```")
INLINE_CODE_RE = re.compile(r"`[^`\n]+`")


def mask_inline_code(line: str) -> str:
    return INLINE_CODE_RE.sub(lambda m: " " * len(m.group(0)), line)


def parse_target(arg: str) -> dict:
    """Parse 'category/stem' or 'category/stem.md' → {category, stem, file_path, date, title_tokens}."""
    if arg.endswith(".md"):
        arg = arg[:-3]
    parts = arg.split("/")
    if len(parts) != 2:
        sys.exit(f"Error: target must be '<category>/<file_stem>', got: {arg}")
    category, stem = parts
    file_path = ROOT / category / f"{stem}.md"

    # Extract YYMMDD prefix if present
    date_match = re.match(r"^(\d{6})_", stem)
    date = date_match.group(1) if date_match else None

    # Title tokens: from filename, strip date prefix and type tag (paper/blog)
    name = re.sub(r"^\d{6}_", "", stem)
    name = re.sub(r"^(blog|paper)_", "", name, flags=re.IGNORECASE)
    title_tokens = [t.lower() for t in re.split(r"[_\-]+", name) if len(t) >= 3]

    return {
        "category": category,
        "stem": stem,
        "file_path": file_path,
        "date": date,
        "title_tokens": title_tokens,
    }


def iter_md_files():
    """Yield all .md files under ROOT, skipping SKIP_DIRS."""
    for path in ROOT.rglob("*.md"):
        rel_parts = path.relative_to(ROOT).parts
        if any(p in SKIP_DIRS for p in rel_parts):
            continue
        yield path


def normalize_link(link_path: str, source_file: Path) -> Path:
    """Resolve a markdown link to an absolute path relative to source_file's dir."""
    try:
        return (source_file.parent / link_path).resolve()
    except Exception:
        return None


def title_match_score(line: str, target_tokens: list) -> float:
    """Token-overlap score between a line and target title tokens."""
    if not target_tokens:
        return 0.0
    line_lower = line.lower()
    hits = sum(1 for t in target_tokens if t in line_lower)
    return hits / len(target_tokens)


def scan_file(path: Path, target: dict) -> dict:
    """Scan one .md file for inbound refs to target. Returns {md_links: [...], text_mentions: [...]}."""
    md_hits = []
    text_hits = []
    target_path = target["file_path"].resolve()
    target_date = target["date"]
    target_tokens = target["title_tokens"]

    try:
        with open(path, "r", encoding="utf-8") as f:
            lines = f.readlines()
    except Exception:
        return {"md_links": [], "text_mentions": []}

    in_fence = False
    in_related_posts = False
    for i, line in enumerate(lines, start=1):
        if FENCE_RE.match(line):
            in_fence = not in_fence
            continue
        if in_fence:
            continue

        # Track Related Posts section
        if line.startswith("## "):
            heading = line[3:].strip().lower()
            in_related_posts = "related posts" in heading or "related" == heading

        # Find md links (mask inline code spans first)
        scan_line = mask_inline_code(line)
        link_matches = list(MD_LINK_RE.finditer(scan_line))
        line_has_md_link_to_target = False
        for m in link_matches:
            link_path = m.group(2)
            resolved = normalize_link(link_path, path)
            if resolved == target_path:
                line_has_md_link_to_target = True
                section = "related_posts" if in_related_posts else (
                    "agents_md" if path.name == "AGENTS.md" else "body"
                )
                md_hits.append({
                    "file": str(path.relative_to(ROOT)),
                    "line_num": i,
                    "line_text": line.rstrip("\n"),
                    "section": section,
                })
                break

        # Find text mentions: (YYMMDD) without same-line md link to target
        if target_date and not line_has_md_link_to_target:
            for dm in DATE_PAREN_RE.finditer(line):
                if dm.group(1) == target_date:
                    score = title_match_score(line, target_tokens)
                    if score >= 0.3:  # threshold to reduce false positives
                        text_hits.append({
                            "file": str(path.relative_to(ROOT)),
                            "line_num": i,
                            "line_text": line.rstrip("\n"),
                            "title_match_score": round(score, 2),
                        })
                    break  # one mention per line is enough

    return {"md_links": md_hits, "text_mentions": text_hits}


def main():
    ap = argparse.ArgumentParser(description="Find inbound references to a target document.")
    ap.add_argument("target", help="<category>/<file_stem>")
    args = ap.parse_args()

    target = parse_target(args.target)

    out = {
        "target": {
            "category": target["category"],
            "stem": target["stem"],
            "date": target["date"],
            "title_tokens": target["title_tokens"],
        },
        "markdown_links": {"related_posts": [], "agents_md": [], "body": []},
        "text_mentions": [],
    }

    for path in iter_md_files():
        # Skip the target file itself (self-references not interesting for rm)
        if path.resolve() == target["file_path"].resolve():
            continue
        result = scan_file(path, target)
        for hit in result["md_links"]:
            section = hit.pop("section")
            out["markdown_links"][section].append(hit)
        out["text_mentions"].extend(result["text_mentions"])

    print(json.dumps(out, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
