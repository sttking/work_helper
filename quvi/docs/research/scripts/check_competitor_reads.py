"""Verify that no competitor snapshot narrates the product.

Why this exists: a `## Competitive read` used to state the product's side of a comparison in prose beside a
pointer to the document that holds it ("QUVI gates AI-generated labels"). The product's documents move with
every change to the product, and the pointer survives that while the sentence beside it silently stops being
true — nothing re-reads every vendor file when a spec moves. So the rule (competitors/AGENTS.md -> The
Competitive read bar) is that a competitor document states the vendor's fact, the question it bears on, and
the product document that holds the product's answer, as a repo-relative path in backticks
(`docs/spec/semantic_layer.md`) — and says nothing about the product itself. A comparison worth keeping goes
to competitors/COMPARISONS.md, the one file where one may be written. This script is the enforcement: after
markdown links and inline code are stripped, any remaining mention of QUVI or a first-person plural is a
restatement and fails. Whether each cited path still resolves is `check_product_refs.py`'s job.

Scope: every `competitors/<vendor>/*.md`. `competitors/AGENTS.md` (the convention file and a dated capture
log) and `competitors/COMPARISONS.md` sit at the directory's top, outside that scope.

Usage:
    python3 docs/research/scripts/check_competitor_reads.py            # whole directory
    python3 docs/research/scripts/check_competitor_reads.py <files...>  # just these

Exit code is 0 when nothing is flagged, 1 otherwise, so a sync can gate on it.
"""
import os
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from unit_paths import ROOT  # noqa: E402

LINK = re.compile(r'\[[^\]]*\]\([^)]*\)')            # [text](url) — text and url both dropped
CODE = re.compile(r'`[^`]*`')                         # inline code (a path like docs/spec/semantic_layer.md)
FLAG = re.compile(r'QUVI|quvi|Quvi|\bwe\b|\bour\b|\bours\b|\bus\b|\bourselves\b')
TOP_LEVEL = {'AGENTS.md', 'COMPARISONS.md'}


def scan(path):
    hits = []
    for n, line in enumerate(open(path, errors='ignore'), 1):
        stripped = CODE.sub('', LINK.sub('', line))
        m = FLAG.search(stripped)
        if m:
            hits.append((n, m.group(0), line.rstrip()[:140]))
    return hits


files = sys.argv[1:] or sorted(str(p) for p in (ROOT / 'competitors').glob('*/*.md'))
bad = 0
for f in files:
    if not os.path.isfile(f) or (os.path.basename(f) in TOP_LEVEL and Path(f).resolve().parent == ROOT / 'competitors'):
        continue
    for n, word, line in scan(f):
        print(f"NARRATES {f}:{n} [{word}] {line}")
        bad += 1
print("narrating lines:", bad)
sys.exit(1 if bad else 0)
