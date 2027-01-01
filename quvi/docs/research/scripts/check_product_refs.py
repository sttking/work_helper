"""Verify that every repo-relative document path this unit cites resolves to a file.

Why this exists: the unit points at the product's own documents — a competitor read at the spec that holds
the product's answer, a category's admission test at the spec of the surface it bears on — as repo-relative
plain paths in backticks (`docs/spec/semantic_layer.md`, `docs/adr/<id>-….md`, `docs/research/…`). A spec
that is renamed, split or retired leaves such a citation pointing at nothing while it still *reads* as a
working citation, and nothing in the product's own checks looks inside `docs/research/`. This is that look.

What it checks: every backticked `docs/spec/…`, `docs/adr/…`, `docs/research/…` or top-level `docs/<NAME>.md`
path (optionally followed by `#anchor`) in the given files, or by default in every .md of the unit and of its
skills (`scripts/unit_paths.py`). The path must name a file that exists under the repository root. Anchors are
not checked — the product's documents cite each other by file and rule ID, not by heading.

Usage:
    python3 docs/research/scripts/check_product_refs.py            # the unit and its skills
    python3 docs/research/scripts/check_product_refs.py <files...>  # just these

Exit code is 0 when every path resolves, 1 otherwise, so a sync can gate on it.
"""
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from unit_paths import ROOT, REPO, unit_skill_files  # noqa: E402

# The product documents' own directories and the top-level `docs/*.md`; a vendor repository's path quoted in a
# competitor snapshot (`docs/core/guides/…`) is not this repository's and is left alone.
REF = re.compile(r"`(docs/(?:(?:spec|adr|research)/[A-Za-z0-9_./-]+?|[A-Z][A-Z_]*)\.md)(?:#[^`]*)?`")
SKIP = {"daily_check", "__pycache__", ".tmp"}


def default_files():
    for p in sorted(ROOT.rglob("*.md")):
        if not any(part in SKIP for part in p.relative_to(ROOT).parts):
            yield p
    yield from unit_skill_files()


def main(argv):
    files = [Path(a) for a in argv] if argv else list(default_files())
    bad = 0
    for f in files:
        if not f.is_file():
            continue
        for n, line in enumerate(f.read_text(encoding="utf-8", errors="ignore").splitlines(), 1):
            for m in REF.finditer(line):
                if not (REPO / m.group(1)).is_file():
                    print(f"BAD {f.resolve().relative_to(REPO)}:{n} {m.group(1)}")
                    bad += 1
    print("bad:", bad)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
