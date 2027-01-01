# TODO

Open debts that no skill run surfaces on its own. A debt belongs here when it is real, measurable,
and **nothing in the daily loop will ever print it** — anything a skill already reports (prune
candidates, drift counts, membership gaps) is not a TODO, it is output.

Every entry carries **a command that re-measures it**. A debt closes on a re-measure and a written
survivor list, never on a memory of having fixed it.

## Progression-line census debts

Opened **2026-08-29**, from the corpus line census that
[SATURATED_LINES.md](SATURATED_LINES.md) renders (`python3 docs/research/scripts/progression_drift.py --write-census`).
The census is regenerated output — it can *expose* these three, but it cannot hold them, because the
next run erases anything written into it. That is why they live here.

### 1. 383 member bullets carry no markdown link (11% of 3,505)

`<category>/AGENTS.md` progression members are written in two forms, and only one of them is
reachable:

```
- [paper] [Some Title](docs/docs/260720_Some_Title.md) — …     ← linked, every tool can follow it
- [paper] Some Title (260720) — …                    ← 383 of these, invisible to every link-based tool
```

The second form violates [SKILLS_OVERVIEW.md](SKILLS_OVERVIEW.md) → *Cross-Document Reference Convention*. The census itself is unaffected —
`parse_agents_lines()` recovers the date from the `(YYMMDD)` in the title, so member counts and
DENSE/SPARSE states are right. What is affected is **everything that walks links**: graph
materialization, link prediction, `--check-membership`, and inbound-reference discovery all skip
these documents entirely. 127 of them sit across 31 of the 89 dense lines — i.e. inside the
neighbourhoods the saturation rule reads hardest.

Concentration is category-shaped, not corpus-wide:

| category | unlinked / bullets | | category | unlinked / bullets |
|---|---:|---|---|---:|
| foundations | 75 / 204 (37%) | | ontology | 22 / 221 (10%) |
| inference | 98 / 443 (22%) | | methodology | 9 / 119 (8%) |
| context_memory | 82 / 372 (22%) | | model_training | 37 / 543 (7%) |
| nl2sql | 38 / 342 (11%) | | agent_orchestration | 12 / 303 (4%) |
| | | | agent_engineering | 8 / 635 (1%) |
| | | | agent_evaluation | 2 / 323 (1%) |

**Measure**: the `nolink` column of `python3 docs/research/scripts/progression_drift.py --lines [--category <cat>]`.

**Closes when**: `foundations`, `inference` and `context_memory` are converted (255 of the 383 bullets
sit in those three), and the survivors elsewhere are named in writing. Expect permanent survivors —
a bullet may point at something that was never a catalog entry; those are not defects, but they must
be **listed, not counted** — a debt closes on a read and a written survivor list, never on a grep count.

### 2. `research-progression/reference.md` covers 14.7% of the corpus and still names a retired category

It lists 669 filenames, of which 577 resolve to catalog entries — **577 of 3,936 documents**. The four
categories created by the 2026-07-12 split of `agent_architecture` are its thinnest: `agent_evaluation`
5.1%, `agent_orchestration` 5.4%, `context_memory` 7.8%, `agent_engineering` 8.7%. And its section
headings still read `#### Agent Architecture (Papers)` / `(Blogs)` — the category retired on that date.

The risk is not the coverage number, it is that the file **reads like an index**. `research-curate` Step 3 and
the nightly verdicts both send a reader to it to locate a candidate's progression line; at 5% in
the four newest categories, a reader who trusts it concludes the line does not exist and opens a
duplicate. `<category>/AGENTS.md` is the real membership index — the census reads that, not
`reference.md`.

**Measure**:
```bash
grep -c '^#### Agent Architecture' .claude/skills/research-progression/reference.md   # → 2, want 0
```

**Closes when**: the two retired headings are renamed to the four current categories, **and** the file
states its own coverage at the top so a reader stops treating it as complete. Backfilling it to full
coverage is *not* the closing condition — duplicating AGENTS.md would create a second index that
drifts. If the right answer turns out to be deleting the per-document tables and leaving only the
line commentary, that closes it too; record which was chosen.

### 3. `parse_agents_members()` attributes each document to the first line that lists it

A document listed under three progression lines is counted under one, and the other two measure
smaller than they are (`ASE-1` measured 7 when it held 11). **78 documents (3%) are listed under more
than one line inside their own category**, plus an unknown number cross-category.

`--lines` is already immune: it uses `parse_agents_lines()`, which keeps a document under every line
that lists it. The remaining consumer is **`--check-membership`**, whose whole job is deciding whether
a foreign category's line should list a document — asked against a `line_of` map that can only hold
one answer per document. A document already multiply-listed is exactly the shape most likely to
belong to a foreign line too, so the defect is concentrated where the check is most needed.

**Measure**:
```bash
python3 docs/research/scripts/progression_drift.py --check-membership --min-edges 2
```

**Closes when**: `check_membership()` reads membership per line rather than per document — either by
switching to `parse_agents_lines()` or by making `line_of` a set-valued map — and a before/after diff
of the reported worklist is recorded. ⚠️ The worklist **will change**; the debt is not closed by the
count going down, it is closed by reading the documents that appear or disappear.
