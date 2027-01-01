# Curation Report Formats

Output templates for the [curate](SKILL.md) skill. Split out of SKILL.md on 2026-08-27:
SKILL.md declares itself the canonical source for *difficulty levels, classification rules,
fitness criteria, and assessment matrices* — report layout is none of those four, and at ~85
lines it was the largest thing in the file that no classification decision depends on.
[reference.md](reference.md) holds the other half of the overflow (classification signals,
calibration examples, edge cases).

Nothing here changes a verdict. If a template and a rule ever disagree, the rule in SKILL.md wins.

## Step 6 — Report Output

Output the report in the following sections. Include the `Type` column so papers and blogs appear in a single table.

**1) Category Summary Table**

```
## Category Summary

| Category | Papers | Blogs | Total | CORE | KEEP | PERIPHERAL | REVIEW | MISPLACED | REMOVE |
|----------|--------|-------|-------|------|------|------------|--------|-----------|--------|
| nl2sql | 20 | 16 | 36 | ... | ... | ... | ... | ... | ... |
| ontology | 15 | 25 | 40 | ... | ... | ... | ... | ... | ... |
| ... | ... | ... | ... | ... | ... | ... | ... | ... | ... |
```

When Step 5.5 auto-relocate applies, the item is counted in the **target category** row rather than the origin. Details are recorded in the (3) Relocation Audit section.

**2) Per-Item Evaluation Table**

```
## Per-Item Evaluation

| # | Type | File | Category | Difficulty | Theme | Rigor/Eng. | Novel | FR | Verdict | Relocated From |
|---|------|------|----------|-----------|-------|------------|-------|----|---------|----------------|
| 1 | Paper | 260125_SQL_Trail... | nl2sql | L3 | Y | Y | Y | Y | CORE | — |
| 2 | Blog | 240402_Pinterest... | nl2sql | L3 | Y | Y | Y | Y | CORE | — |
| 3 | Paper | 251016_Agentic_NL2SQL... | nl2sql | L1 | Y | N | N | Y | REVIEW | — |
| 4 | Paper | (high-rigor·flywheel-inert example) | agent_architecture | L3 | Y | Y | Y | **N** | **REVIEW (FR cap)** | — |
| 5 | Paper | (in-theme but touches nothing held: MAS coordination) | agent_architecture | L2 | Y | Y | Y | **Y(cond.4)** | **KEEP (candidate-Q)** | — |
| ... | ... | ... | ... | ... | ... | ... | ... | ... | ... | ... |
```

`Relocated From` column: only items relocated in Step 5.5 record the origin category. Otherwise `—`.

**3) Relocation Audit (Step 5.5 result)**

```
## Relocation Audit

| # | Type | File | Origin → Target | Origin verdict | Final verdict | Rationale summary |
|---|------|------|----------------|----------------|---------------|----------------|
| ... | ... | ... | ... | ... | ... | ... |
```

Items that remain `MISPLACED` (no target specified · Theme=N again at the target) are shown in the (4) Removal/Reclassification Candidate Details section.

**4) Removal/Reclassification Candidate Details**

For items with `REVIEW`, `MISPLACED` (relocation failed), or `REMOVE` verdicts:
- Type + filename + title
- 3-axis assessment rationale (which axis is N, why it is N)
- For MISPLACED: why auto-relocate failed (no target specified / Theme=N even at the target, etc.)
- Recommended action (remove / reclassify via user review / keep after deepening)

**5) Statistics**

```
## Statistics
- Total: N items (Papers N / Blogs N)
- Difficulty distribution (papers): L1 N / L2 N / L3 N / L4 N
- Difficulty distribution (blogs): L1 N / L2 N / L3 N / L4 N
- Verdict distribution: CORE N / KEEP N / PERIPHERAL N / REVIEW N / MISPLACED N / REMOVE N
- Flywheel-Relevance: FR=Y N / FR=N N (of which FR=N→REVIEW cap applied to M; horizon-exempt K; **candidate-Q seed J** — KEEP-capped, with proposed question)
- Relocation: N items auto-relocated (origin → target distribution)
- Research rigor ratio (papers): N/N (N%)
- Engineering depth ratio (blogs): N/N (N%)
