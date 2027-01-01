# Saturated progression lines

> Generated 2026-12-30 by `python3 docs/research/scripts/progression_drift.py --write-census`.
> **Regenerate, never hand-edit** — every number here is measured off `<category>/AGENTS.md`
> membership bullets and `catalog.json` dates, and both move daily.

## What this is for

Saturation demotion (`.claude/skills/research-curate/rubric.md` → *Saturation demotion*) fires on the
**progression line** a candidate attaches to, not on its category and not on its nearest-neighbour
list. This file is the census of the lines where it applies.

Two readings that the line unit exists to prevent:

- **Category averages invert the answer.** `agent_engineering` is the least dense category in the archive
  at 4.2 documents per line — and `Standalone items` inside it carries 14.
- **A `search --top 5` cannot see density at all.** It returns five rows for a 28-member line and
  for a 6-member one alike. While the daily curate prompt read density that way, the four most
  saturated lines in the corpus were never once named in a saturation read across the retained
  daily reports (checked 2026-08-27), while `AA-MA-Advantage`, then a 15-member line, was
  named five times. Today those four are `NL-9` (28), `Reliability/boundary awareness` (24), `ON(blog)-7` (21), `NL-6` (19).

## How to read a row

| column | meaning |
|---|---|
| `n` | members listed under that line in `<category>/AGENTS.md` |
| `body` | members older than the 60-day window — the incumbent mass a new document would extend |
| `+60d` | members added in the last 60 days — how likely the next candidate lands here |
| `recent%` | `+60d / n`. High means the line is mostly recent: crowded, but the direction may not be settled |

States across all 227 lines: **DENSE 7** / SPARSE 20 / OPENING 3 / CLOSED 151 / other 46.

- **DENSE** — `n ≥ 11` (75th percentile; the median line has 5) and still accreting. A candidate
  whose delta is a *natural extension* of one of these is demoted two steps (`CORE → PERIPHERAL`).
- **SPARSE** (`n < 6`) and **OPENING** (the line itself began inside the window) are the rule's own
  guard — never demote an early document there.
- ⚠️ **The bridge exemption is not in this table.** A document connecting multiple lines is exempt
  no matter how dense each line is, and no census can judge that. The state answers *is the
  neighbourhood crowded*; whether the delta merely extends it stays a curator's call.

## The 7 dense lines (138 documents)

Ranked by `+60d` — where the next candidate is most likely to land.

| line | category | n | body | +60d | recent% | last | theme |
|---|---|---:|---:|---:|---:|---|---|
| `Reliability/boundary awareness` | nl2sql | **24** | 18 | 6 | 25% | 2026-11-23 |  |
| `NL-9` | nl2sql | **28** | 23 | 5 | 18% | 2026-12-03 | schema linking: separated filter → recall is the binding constraint → scale… |
| `ON(blog)-7` | ontology | **21** | 17 | 4 | 19% | 2026-12-10 | semantic layer as LLM grounding: vendor vision → without-it-is-guessing → l… |
| `NL-6` | nl2sql | **19** | 15 | 4 | 21% | 2026-11-24 | benchmark evolution: cross-domain → multi-turn → conversational → naturally… |
| `NL(blog)-2` | nl2sql | **18** | 15 | 3 | 17% | 2026-12-03 | semantic layer approach (*content* axis — what the layer holds, and whether… |
| `NL-8` | nl2sql | **17** | 14 | 3 | 18% | 2026-11-27 | candidate selection/consistency: execution consistency → multi-prompt → SLM… |
| `NL-3` | nl2sql | **11** | 8 | 3 | 27% | 2026-11-19 | NL2SQL experience reuse: online domain-knowledge accumulation → autonomous … |

### By category

| category | dense lines | documents held |
|---|---:|---:|
| nl2sql | 6 | 117 |
| ontology | 1 | 21 |

Read this as address, not as a verdict on the category — `nl2sql` holds 6 dense lines
because it is subdivided into 44, which is the healthy shape.

## What this census cannot see

214 member bullets corpus-wide carry no markdown link (`- [paper] Some Title (250720) — …`),
13 of them across 6 of the 7 dense lines. The census recovers their dates
from the `(YYMMDD)` in the title, so the counts above are right — but no link-based tool can
reach those documents. That debt, and the two others this census exposed, are open in
[TODO.md](TODO.md) → *Progression-line census debts*. Fix them there, not here: this file is
regenerated output and any note added to it is erased on the next run.
