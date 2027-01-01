"""Where this unit sits inside the repository — the one place that knows.

The research unit lives at `docs/research/` of the product monorepo. Every script resolves its paths from
its own location, so it runs the same from the repository root, from `docs/research/`, or from anywhere
else:

- `ROOT` — the unit (`docs/research/`). `catalog.json`, `removed.json`, the category directories,
  `competitors/`, `sources/` and `daily_check/` are under it, and every `file` value in the catalog is
  relative to it.
- `REPO` — the repository root. The product's `README.md`, `docs/spec/` and `docs/adr/` are under it,
  and so are this unit's skills (`.claude/skills/`).

Nothing else may hardcode either location.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REPO = ROOT.parent.parent
SKILLS_DIR = REPO / ".claude" / "skills"

# The skills that operate on this unit. They live at the repository's `.claude/skills/`, outside ROOT, and
# link into it — the link checkers and `build_catalog.py mv` read them as part of the unit's link surface.
UNIT_SKILLS = (
    "daily-news",
    "research-add",
    "research-curate",
    "research-rm",
    "research-star",
    "research-progression",
    "competitor-sync",
    "read-pdf",
)


def unit_skill_files():
    """Every .md file of this unit's skills."""
    for name in UNIT_SKILLS:
        d = SKILLS_DIR / name
        if d.is_dir():
            yield from sorted(d.rglob("*.md"))


def repo_rel(path) -> str:
    """A path as the repository names it (`docs/research/catalog.json`)."""
    return Path(path).resolve().relative_to(REPO).as_posix()
