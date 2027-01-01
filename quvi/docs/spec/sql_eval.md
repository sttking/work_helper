# SQL Eval — Result-set equivalence (Business Intent)

> ID prefix: SE
> Related: `eval_infrastructure.md` (TI — the harness: outcome-kind classification and axis combination TI-I34,
>   multi-turn driving, the answer sentence TI-I86; the two files share one rule-number space),
>   `code_mapping.md` (the code values gold writes, and their labels), `access_shaping.md` (shaping).

## 1. Purpose / Why

The comparison judges objectively whether what the answering agent produced matches the expected answer a
user registered. A user expects "this result for this question", not "use this SQL verbatim", so **the results of
executing the SQL are compared, not SQL text**. This domain owns:

- executing gold and pred together and comparing their results (one moment, one data state);
- comparison by column-vector matching (alias, column order and extra columns carry no evaluation meaning);
- letting the user state comparison criteria as options (`condition_cols`, `ignoreRowOrder`, `ignoreColumnOrder`,
  `allowExtraColumn`, `allowWiderRange`, `codeLabelEquivalent`, `tolerance`);
- putting gold in the same transformation space as pred (date template, name resolution, Access Rule shaping).

The judgment is **deterministic**: a pure function that never calls an LLM (SE-I79).

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| Pass | Every gold target column vector matches some pred column vector (SE-C1). |
| Grain | Values match after roll up. Not a pass: a review bin, shown with which side is coarser. |
| Range | pred declared a wider range than gold on the same column, and pred's result trimmed to gold's range matches. Not a pass: a review bin, shown with the ranged column. |
| Undecidable | Roll up cannot hold in principle, so right or wrong cannot be said. Not a Fail. |
| Fail | A gold target column is still unmatched after normalization and roll up: a real wrong answer. |

### Actions

| Action | Meaning |
|---|---|
| execute | Run a SQL against its source at evaluation time. |
| substitute | Replace gold's date-template tokens with dates (SE-I44). |
| expand | Resolve Semantic Layer names into physical names; a physical name resolves to itself. |
| shape | Apply Access Rule shaping to a SQL. |
| normalize | Transform both results losslessly into one shape before comparing: turn a widened result long, remove SQL-declared total rows, align values to a semantic column's declared Notation (SE-I76). |
| roll up | Re-aggregate the finer result by the coarser one's grouping key and compare. A match proves the calculation is not wrong and only the grouping unit differs. |
| trim | Cut pred's result to gold's declared range and compare again (SE-I81). |
| match | Pair a gold target column vector with a pred column vector holding the same values. |
| judge | Give one of the five verdicts. |
| refuse | Give no verdict, and say why. |
| error out | End the case as an error, with no verdict. |
| spill | Move rows beyond the heap budget to disk. |
| report | Put a reason, or a per-column diagnosis line, in the result. |
| record | Persist something with the result: authored SQL, the rewrite list, the normalization record. |
| register | Save an alternative gold to a case. |
| resolve | Choose the value a comparison option takes for one comparison. |

### Other terms

- **gold**: the registered expression of the right answer, as SQL text.
- **alternative gold**: a legitimate variant expressing the same question's answer with other columns or filters.
  A case has one primary gold and zero or more alternatives.
- **pred**: the SQL the answering agent submits for a case (`eval_infrastructure.md` §14).
- **gold result / pred result**: the rows from executing gold and pred at the same moment.
- **evaluate**: the single comparison function that takes the two results and gives a verdict (SE-C1).
- **condition_cols**: the index list of gold columns that are the criterion for a right answer; the **target
  columns**. Empty means every gold column is a target.
- **review bin**: Grain and Range — verdicts that are neither pass nor fail and go to a person.
- **additivity**: whether a value keeps its meaning when summed along an axis: along every axis / not along time /
  along no axis / undeclared. Owned by `semantic_layer.md` (SL-I16).

## 3. Invariants

#### SE-I1 · gold and pred execute together, at evaluation time, on the same data
- **When**: a case is evaluated
- **Rule**: execute gold and pred together at evaluation time, against data of one moment.
- **Why**: production data changes over time; a result snapshot saved yesterday cannot be compared with today's
  data. Storing only SQL and executing both at each evaluation makes both results be about the same moment by
  construction.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#executeGold` · `EvalComparisonJudge#predResultOf`
- **Tests**: none
<!-- /generated -->

#### SE-I2 · An empty gold result never passes
- **Applies to**: every comparison
- **If all**:
  - the gold result has zero rows
- **Then**: judge Fail
- **Otherwise**: compare as SE-C1 says
- **Also**: so Eval does not lock questions whose right answer is zero rows. Saying zero rows as "nothing
  found" is the answering orchestrator's (TI-I86), and with a 0-row gold every pred SQL yielding zero rows gives the
  same result, so the comparison cannot tell right SQL from wrong.
- **Why**: accepting an empty result as right lets a gold SQL that was written wrong and yields 0 rows through as a
  false pass.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#compareAfterNl2sqlResponse` · `SqlResultEvaluator#evaluate`
- **Tests**: `SqlResultEvaluatorTest`
<!-- /generated -->

#### SE-I3 · The comparison unit is the column vector
- **Applies to**: matching gold target columns with pred columns, and the reason a match fails
- **Rule**:
  - alias, column order and extra columns are the NL2SQL author's freedom and carry no evaluation meaning; column
    names are not compared
  - **`ignoreRowOrder` compares multisets of values**: two column vectors with the same multiset get the same
    verdict whatever the row order. NULL and '' are different values
  - **the verdict is by vector, but the reason points at the place to fix.** A column pred did not carry is reported
    as "missing", not as differing values. With fixed column positions, a missing middle column puts every later
    column against the wrong partner, so report the shift and **do not report value differences of the later
    columns**. When names differ too and the shift cannot be told, report it on the value side
  - **each failing column gets one line of "why"** in its per-column match detail, and a column classified as
    "column data mismatch" also in the reason: column order differs (fixed column order; a column with the same
    values stands elsewhere) / row order differs (fixed row order; same multiset) / values differ (counts per kind —
    empty NULL↔'', whitespace, case, number, other — plus one example pair)
  - the pred column diagnosed against: with fixed column order, the one at that position; otherwise the same name
    (case-insensitive), then the unused column with the most overlapping values, then an unused column whose name is
    not in gold
  - the "check the WHERE condition" hint is given only for number or other value differences. Spelling differences
    (NULL/'', whitespace, case) and order are not what WHERE fixes
  - a column classified missing or shifted has a detail stating that classification, with no value sample
  - diagnosis is an auxiliary computation and takes no part in the verdict
- **Why**: column-name comparison is noise unrelated to correctness. A sort that ties two different values leaves
  the tie in input order, so one multiset splits PASS/FAIL by row order — sorting NULL as '' did that to columns
  mixing both (2026-09 inquiry). Reporting a one-column shift as "column data mismatch — check the WHERE condition"
  sends the reader to WHERE when the fix is the SELECT list; operators and staff misread it twice in an observed
  deployment. When it cannot be told, the value side is safer: saying a missing column exists is the bigger error.
  A column name alone does not say what is wrong, so operators could not find NULL/'' differences that look blank
  alike on screen and repeated agent fixes (2026-09 inquiry). Only the reason string persists, so the diagnosis
  must be in the reason to stay in history.

<!-- generated: spec-links — do not edit -->
- **Code**: `SqlResultEvaluator#buildColumnMismatchReason` · `SqlResultEvaluator#diagnose` · `SqlResultEvaluator#partnerColumn` · `SqlResultEvaluator#vectorsMatch`
- **Tests**: `MissingColumnIsNotAValueMismatchTest` · `SqlResultEvaluatorTest`
<!-- /generated -->

#### SE-I4 · tolerance defaults by column kind — exact for a plain column, 0.01 for a computed one
- **Applies to**: numeric value comparison
- **Rule**:
  - the product default of `tolerance` depends on what the gold SQL makes of the column. A **plain column** is one the
    gold takes straight from a stored table column (renaming it is still plain): its default is 0, so a different
    stored value is a different value. A **computed column** is any other: an aggregate, an arithmetic or function
    result, or a column the gold cannot be read for. Its default is 0.01, as decide: an absolute difference / a
    relative difference.
  - **the kind is read from the gold alone.** The pred's SQL never moves it: the gold is the reference, and a column
    the pred computes is judged by what the gold says it should be.
  - **a `tolerance` that is set is one value for every column** and replaces both defaults (SE-C2). Setting one is how
    a caller asks for a different bound on a plain column, or exact comparison on a computed one.
  - **a result compared after its shape was changed has no plain column.** A pivot written as unpivoted rows, and a
    result rolled up to a coarser grain, no longer hold stored values; every column takes the computed default.
  - **a string is not a number by its looks.** Two strings compare as written (`'007'` ≠ `'7'`, `'1.0'` ≠ `'1'`), so a
    code or an account number keeps its leading zeros. A string against a number cell is a different value, however
    it is spelled; `tolerance` applies between numbers only, never to a string. The row order of `ignoreRowOrder`
    sorts by the same split.
  - **a label of an unpivoted side takes the other side's type.** A pivot condition value (`IN ('1', '2')`) is a
    literal's text with no cell type, so when a side is unpivoted into rows its labels become numbers if the other
    side has a column that holds every one of them as a number (not with a leading zero: `'01'` is a code), and stay
    text otherwise.
- **Why**: decimal calculations (amounts, ratios) differ slightly by SQL engine and calculation order, so a default
  of 0 on a computed column makes unintended false fails frequent. A stored value comes out of the database as it is,
  so no engine or order makes it differ by a hair; an ID, a count or a stored rate that is off by a little is a wrong
  answer, and a bound of 0.01 would pass it. Reading every string as a number made `'007'` and `'7'` the same value
  even at `tolerance` 0, so the exact comparison this card points to for IDs could not be had. A pivot label is the one
  place a value's type is unknown, so it is typed where the two sides meet, not by reading strings as numbers later.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#buildEvalOptions` · `EvalOptions` · `LabelCells#against` · `SqlResultEvaluator#singleValueMatch`
- **Tests**: `EvalComparisonServiceEvalOptionsFallbackTest` · `PivotLabelTypeTest` · `SqlResultEvaluatorTest` · `StringValuesAreNotReadAsNumbersTest` · `ToleranceByColumnKindTest`
<!-- /generated -->

#### SE-I5 · Every row is compared, without holding every row in heap
- **Applies to**: the gold and pred rows of one comparison, however large
- **Evaluation**: first matching row, top to bottom

| # | Condition | spill | error out |
|---|---|---|---|
| 1 | the deployment set no spill path | no: rows stay in heap | no |
| 2 | spilled rows exceed the disk cap | — | yes: no verdict from a partial comparison |
| 3 | otherwise | rows beyond the heap budget (a count of value cells) | no |

- **Also**: there is no row-count truncate: every gold and pred row is compared. Normalization, roll up and
  column-vector sorting follow the same budget, and the verdict and reason are the same whether rows are in heap or
  on disk. Path, budget and cap: `/deploy-tuning` skill. A pred whose rows grading reads back from the result store
  (an item that cannot run again keeps every row there, NR-I17) gets each cell with the type and value it had in heap,
  so the verdict does not change with the pred's row count. The one loss is a timestamp's fraction of a second, which
  the stored form does not keep.
- **Why**: a truncate before the row-count check risks false passes. A question asking for a full list normally
  yields thousands or millions of rows; cutting the comparison by size or requiring LIMIT on gold pushes those
  questions out of evaluation. Yet every row in heap lets one result exhaust the server's heap and stop the server's
  conversations and other runs, multiplied per concurrent comparison. The usable disk path is packaging's: a default
  path on tmpfs or a read-only rootfs would kill comparison on that deployment. A date read back as its stored text,
  or a wide decimal read back as a double, fails the same answer that passed with fewer rows.

<!-- generated: spec-links — do not edit -->
- **Code**: `GradingSpill` · `Nl2sqlResultStorageService#readAllRowsAsWritten` · `SpillScope` · `Spools` · `SqlResultEvaluator` · `StoredCells`
- **Tests**: `GradingVerdictIndependentOfSpillTest` · `SpillScopeBoundsTest` · `StoredPredGradesLikeTheCarrierTest`
<!-- /generated -->

#### SE-I35 · A case may have alternative golds, and pred equivalent to any gold passes
- **Applies to**: the Result axis of a case with one or more alternative golds
- **Evaluation**: first matching row, top to bottom

| # | Condition | execute | judge |
|---|---|---|---|
| 1 | the primary gold passes | no alternative | Pass |
| 2 | pred is not a valid SQL result (clarification, no SQL, error) | no alternative | the primary's verdict |
| 3 | a multi-turn follow-up turn (alternatives are case-level: single turn and multi-turn turn-0 only) | no alternative | the primary's verdict |
| 4 | the primary's verdict is Grain, Range or Undecidable | decide: as row 5 / no alternative | decide: as row 5 / the primary's verdict |
| 5 | otherwise | the alternatives, in order (the primary failed the Result axis) | Pass at the first one pred is equivalent to, showing its 1-based index; else the primary's verdict |

- **Also**: each alternative goes through the primary's steps — substitute, then shape, then code→label reverse
  mapping — and is compared with pred in the same value space (SE-I44, `code_mapping.md`, `access_shaping.md`).
- **Also**: **an alternative gold covers definition choice only.** Shape differences (wide/long) and grouping-unit
  differences are absorbed by normalize and roll up (SE-I76, SE-I77) and are not registered as alternatives.
  Code-value spelling differences do not come here either: normalized where the semantic column declares a Notation,
  otherwise the values differ (SE-I76). What remains is the kind where both answers are legitimate and no rule can
  judge: seasonally adjusted or raw series for one indicator, where a period boundary falls.
- **Why**: where one business meaning has several legitimate column/filter expressions (material WIP as
  `item_category='material'` or `gbn_name LIKE '%material%'`), an agent choosing one other than gold's gets different
  value vectors and a false fail. Comparison reads value vectors, not names (SE-I3), so name mapping cannot fix it;
  the accepted result expression itself must be registered plurally. Passing cases never run alternatives, so cost
  is unchanged: only real comparison failures are rescued. Each alternative adds a pass path and weakens the test;
  sending what rules absorb here as well would grow combinatorially into a test anything passes.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#applyAltGoldRetry`
- **Tests**: none
<!-- /generated -->

#### SE-I44 · gold's date-template variables are substituted at execution time, in Asia/Seoul
- **When**: gold SQL is read to flow into shaping, execution and display
- **Rule**:
  - substitute once, in Asia/Seoul, just before those three steps, so all three see the same substituted text
  - **`{{...}}` expression**: the outermost wrapper decides the digits. An outermost `dash(...)` chooses the
    separator, an inner `ym(...)`/`y(...)` the digits; with neither, `yyyyMMdd`
  - base expr (arithmetic from `today`, `+` and `-`): `today` / `today ± N` (days) / `today ± Nd` (days) /
    `today ± Nw` (weeks) / `today ± Nm` (months) / `today ± Ny` (years)
  - functions (argument: a base expr or a nested function): `month_start(d)`·`month_end(d)` (that month's first/last
    day), `year_start(d)`·`year_end(d)` (1/1, 12/31 of that year), `week_start(d)`·`week_end(d)` (that week's
    Monday/Sunday), `quarter_start(d)`·`quarter_end(d)`, `half_start(d, 1|2)`·`half_end(d, 1|2)` (start/end of the
    year's first or second half), `month_first(relYear, month)`·`month_last(relYear, month)` (first/last day of that
    month in `today.year + relYear`; `month_first(-1, 12)` → last year's 12/1). Nesting: `month_start(today - 1m)`
  - digit wrapper: `ym(inner)` → `yyyyMM`, `y(inner)` → `yyyy`; meaningful only at top level
  - separator wrapper: `dash(inner)` puts `-` into the inner digits; a year has no place for one, so `dash` leaves it
    unchanged
  - legacy single-brace aliases `{today}` (yyyyMMdd) and `{today_dash}` (yyyy-MM-dd) still work
  - a token sits inside a string literal (`rch_st_dt <= '{{today - 30}}'`), so analysis and catalog checks at save
    time parse a normal string. A token that fails to evaluate or is unsupported keeps its original `{{...}}`
  - **the same engine produces the values of the Saved SQL `SERVER_RELATIVE` catalog** (`report.md`'s
    `SERVER_RELATIVE` parameters), declared in these expressions, so "last day of last month" is never computed two ways.
    Only failure differs: gold keeps the original token; a catalog expression is a code literal, so its failure is a bug

  | Expression | Result (today = 2026-06-22) |
  |---|---|
  | `{{today}}` | `20260622` |
  | `{{today - 30}}` | `20260523` |
  | `{{month_start(today - 1m)}}` | `20260501` |
  | `{{year_end(today - 1y)}}` | `20251231` |
  | `{{ym(today)}}` | `202606` |
  | `{{dash(today)}}` | `2026-06-22` |
  | `{{dash(ym(today))}}` | `2026-06` |
  | `{{y(today)}}` | `2026` |

- **Why**: a literal date filter must be fixed by hand on every run. The convention, `today`'s format and the time
  zone match the `today` in the NL2SQL agent prompt, so gold and agent see the same "today"; if they drift, SE-I1's
  same-moment guarantee breaks into false fails.

<!-- generated: spec-links — do not edit -->
- **Code**: `DateExpressionEvaluator` · `FormatFieldResolver` · `GoldSqlTemplateResolver`
- **Tests**: `DateExpressionEvaluatorTest` · `GoldSqlTemplateResolverTest`
<!-- /generated -->

#### SE-I45 · gold is written in code values and goes through pred's transformations
- **When**: gold SQL is executed
- **Rule**:
  - gold runs its literals as written. A code-column condition in gold is written with the code value the column
    holds (`WHERE BANK_CD = '004528'`, the value `RetrieveCodeMapping` returns for 'KakaoBank'), as pred writes it
    (CM-I13). A gold that compares a registered name against a code column is not converted: it compares that name
  - **expand applies to gold and pred alike.** gold is stored with only its `EXPRESSION()` calls expanded (SL-I28), so
    its semantic table and semantic column names resolve at run time against the Semantic Layer then, as pred's do.
    The difference between a semantic name and its physical name is small, so gold is not kept in physical form. A
    gold written in physical names works too: the Semantic Layer blocks name overlap at authoring time, so a physical
    name resolves to itself (SL-I5)
  - **shape applies to gold and pred alike**, so what is verified and what is executed agree (AS-I10)
  - the three are consequences of one requirement: gold and pred in the same transformation space
- **Also** (trap): comparison runs on Eval's own thread pool, with no security context. An analyzer that
  derives from that context breaks resolution on this thread, expansion fails entirely, and the case falls back to a
  permanent Fail; the user id and dialect are passed explicitly.
- **Why**: gold is written with code values in practice, and the agent writes the code values it retrieved, so
  both already sit in the DB's value space with nothing to convert. A gold whose literal the system rewrote would
  be graded on a statement nobody wrote, and a similarity pick that misreads the name would silently change the
  expected answer. The stored form being physical and reruns expanding are separate axes; turning expansion off
  because of the stored form would silently make only **old golds that missed the stored form** unrunnable. They
  would live only by editing their body at every rename, and that edit is the answer moving with the Semantic Layer;
  expanding solves the same **without editing the body**.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#goldRequest` · `SemanticSqlGateway#rewrite` · `SemanticSqlGateway#toExecutable`
- **Tests**: none
<!-- /generated -->

#### SE-I46 · Both gold and pred keep their authored text; the only executed statement stored is the pre-shaping one
- **Applies to**: the gold and pred SQL a result carries
- **Rule**:
  - record each as authored — gold by a person in physical-schema terms, pred by the agent in semantic names, physical
    names or both (SL-I3). The naming may differ, but both are **"exactly what that author produced"**. One exception: gold is
    recorded with its date tokens already filled in, the text shaping, execution and display all see (SE-I44).
    The one executed statement stored is each side's **pre-shaping** statement (after name resolution and date
    substitution, before access shaping), per result and per turn, for the Eval Case's executed layer
    (TI-I33). The shaped statement is never stored
  - instead, record the changes from authored text to executed statement as a list of `{kind, from, to, target}`
    items, one list per side, applied just before pred's executed SQL is prepared and just before gold executes. The
    authored text and the lists persist with the result
  - **whether `from` appears in the result's SQL is the consumer contract.** It does for **substitution** `SL`
    (name resolution: semantic table → physical table, semantic column → physical column, expression → its body), so a
    consumer can locate it in the SQL. `CODE` (a natural-language value replaced with a code value) is no longer
    produced; results stored while Code Mapping still converted carry it and still render as substitutions. It does not for `DATE` (date token): the recorded gold already
    holds the date, so the item is read only as its pair (`from → to`). Nor for **injection**, with no `from`:
    the authored text has no spot for it (`ACCESS_RULE`, which adds a condition that was not there), and consumers
    carry it apart from the SQL
  - each path returns what it substituted or injected, so the list is **what actually happened in this run**, not
    the registered catalog
  - old runs stored pred's executed statement under the pred key, so the authored pred goes under a new key;
    reusing the key would make past results pose as authored text. Reading falls back to the old key when the new
    one is absent
  - **consumers get not the list but a comment block at the SQL's tail**: one renderer appends
    `-- 실행 직전 변형:` and the items to the authored text, and **the agent sees that string**, as does the screen everywhere but an Eval Case's turn-0 Gold SQL (TI-I33).
    One renderer means the two cannot diverge in format, and as a comment the output stays valid SQL (copy and run).
    Storage stays authored text + list; the comment is derived at assembly, since mixing a derivation into storage
    loses the original. An item's kind label (`code`/`date`/`sl`/`access`) says what can be acted on: `code` (old
    results only) and `sl` can be fixed in the Semantic Layer, `access` is a permission setting and cannot. Screen display: TI-I33
- **Also**: the executed statement cannot be rebuilt **byte for byte**. The list says what was added, not where in
  the original it went, so a DB error pointing at a character position disagrees with the original; that can be
  matched only within the Workflow's Trace (168 h by default).
- **Why**: reading a failure most often needs "what each side meant to do". Keeping only the executed statement
  loses the agent's intent, so the authored text is what a result is read by. Every change is **text substitution**:
  the SL rewrite only replaces identifiers (no JOIN, CTE or subquery), date is a value substitution, and an Access
  Rule's injection list is the added condition. Yet the list cannot rebuild the statement (an SL expansion has no
  anchor), and operators paste the statement into a DB
  tool, where authored text in Semantic Layer vocabulary does not run — so the pre-shaping statement is the one
  executed statement kept. The shaped one is not: access shaping's injections are on no answer surface, and pasted
  into a DB tool it would be shaped twice. The list is cheaper than another SQL and tells **which rule or expansion**
  a change came from, which an executed statement cannot. Substitution depends on registered data, so it is not
  reproducible afterwards, and injection is bound to that run's user and version: the list must
  be recorded at execution time or it cannot be rebuilt.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService` · `GoldSqlTemplateResolver#resolveWithTrace` · `SqlRewriteAnnotator`
- **Tests**: `SqlRewriteAnnotatorTest` · `SubmittedSqlIsJudgedThroughTheGoldsGateTest`
<!-- /generated -->

#### SE-I75 · Result comparison has five verdicts: Pass, Grain, Range, Undecidable, Fail
- **Applies to**: every verdict evaluate gives
- **Rule**:
  - Undecidable is not Fail; Grain and Range are not Pass. Grain is shown with which side is coarser, Range with the
    ranged column
  - **Undecidable is *where roll up cannot hold in principle*** — not where answers look different and pred might
    have a point. That kind, where both answers are legitimate and no rule decides, goes to alternative gold (SE-I80)
  - **a review bin exists only when all three hold**: (1) the comparator, reading what the two SQLs declare, can
    prove "pred carried something different (or more), and with that difference removed it equals gold"; (2) whether
    the difference changes the answer depends on reading the question; (3) nobody has decided that in advance. A
    difference failing (1) — undeclared by SQL, so it would take guessing from data — is Fail or Undecidable, not a
    bin. A difference failing (2) — one that changes no answer whatever the question — is normalized with no bin
    (SE-I76)
  - **when a comparison option has decided it, the option gives the verdict**: allowed → Pass, disallowed → Fail,
    never a bin. Options resolve as SE-C2; an option with a product default has thereby decided — `allowExtraColumn`
    defaults to allowed, so extra columns never send a case to a bin. Only an option with no product default, left
    empty, sends it to the bin
- **Why**: two verdicts would drop every measure where roll up cannot hold into Fail, making row-axis rescue
  pointless; folding them into Pass lets under- and over-aggregation pass silently. A roll-up match means the
  calculation is not wrong, not that it grouped as the question asked: gold carries the deployment's convention, and
  over-aggregation is a common real error. Both Undecidable kinds in one bin would break the reading that narrowing
  the bin is growing capability, and acquit wrong answers a rule could judge. An option is a person's judgment about
  that question and deployment, with nothing left to ask, and a bin would let the comparator overturn it; a Pass or
  Fail where nobody decided lets a rule make a judgment that needs the question. A judgment made at the bin and left
  as an option keeps that case out of the bin from the next run, so reviewing costs once. Where a difference rarely
  changes the answer the product default is allowed; where it often does there is no default, so it goes to the
  bin. Sending the rare side to the bin would fill it with nothing to review.

<!-- generated: spec-links — do not edit -->
- **Code**: `ResultComparison#compare` · `SqlEvalResult` · `Verdict`
- **Tests**: `ResultComparisonMatrixTest`
<!-- /generated -->

#### SE-I75b · Both SQLs are read in the dialect of gold's source, or the case errors out
- **When**: the comparison reads gold and pred SQL
- **If any**:
  - the dialect of the source gold executed on is absent
  - its token is not ported
- **Then**: error out, saying why; never read with an approximate dialect
- **Otherwise**: read both SQLs in that dialect
- **Why**: reaching comparison means gold already executed on that source, so the dialect is known; missing, it
  means upstream broke, and reading approximately changes the verdict silently instead of exposing the break. The case
  ends as an error like any other case that cannot be scored (a gold that fails to execute), not as a verdict. One SQL
  reads differently by dialect: in MySQL `"January"` is a string literal, not an identifier, and Oracle folds
  unquoted identifiers to upper case.

<!-- generated: spec-links — do not edit -->
- **Code**: `Dialect#of` · `EvalComparisonJudge#dialectOf` · `ResultComparison#compare`
- **Tests**: `ResultComparisonMatrixTest`
<!-- /generated -->

#### SE-I76 · Normalization before comparison keeps only lossless transformations
- **Applies to**: everything normalize does to either result
- **Rule**:
  - **wide to long**: the information to turn a widened result long is already declared by gold SQL's expressions,
    so it is read, not guessed
  - the block it is read from does not depend on SQL shape: when the pivot expression is inside a CTE or derived
    table and the outer block only picks columns (no condition, join, aggregate or deduplication), strip the outer
    block and read the inner projection; result-column positions follow the order the outer block chose
  - spelling: `AGG(m) FILTER (WHERE dim = 'v')` yields the same values as `AGG(CASE WHEN dim = 'v' THEN m END)` (both
    leave the rest NULL, and aggregates neither count nor add NULL), so it is the same pivot; both mixed in one query
    are one group. A dialect's `PIVOT` clause is the same, and the **most explicit declaration** ((dimension, values,
    measure) written in the clause). Its spread columns attach at the end and the leading ones come from the source
    schema, so their positions come from the actual result width, not the SQL. `UNPIVOT` is already long. Recursive
    CTEs are not read
  - **lossless means the filtered-out value equals absence for that aggregate**: for a set `S`,
    `F(S) = F(S ∪ {filtered value})`. NULL satisfies it for every aggregate, **0 only for `SUM`** (`COUNT` counts a
    0, `MIN`/`MAX` take it as a candidate, `AVG` puts it in the denominator). So `ELSE 0` is read as a pivot only
    under `SUM`
  - **a 0 cell is a row, not absence**: turning long drops only all-NULL cells. When gold fills empty pivot cells
    with 0 (`SUM(… ELSE 0)`, `COALESCE(…, 0)`) and the other side is long, a 0 there meets no row and the pair
    mismatches; the verdict stands, and the normalization record warns that such a gold can break evaluation
  - **a `UNION ALL` branch's constant label is a dimension declaration.** SQL with one branch per category has no
    (dimension column = value) triple: the branch literal is the dimension value and the branch's FROM and WHERE its
    meaning. A wide side counting each column under its own condition is paired with those declarations **by
    expression shape**, takes their labels and stands long (§4.1). Pairing:
    - a branch's (source, condition) pairs with a column's (source, condition) when they are the same by expression
      shape; source includes tables read by subqueries inside conditions (`IN (SELECT …)`)
    - a declaration common to all of one side (every branch reads one CTE, every subquery has the same
      reference-date condition) cannot separate that side's categories and is dropped from both sides' keys
    - with no pair equal on condition as well, pair on source alone (where each category counts its own table, the
      table is the category)
    - when everything else pairs by declaration and one remains on each side, those two pair
    - otherwise every pair must be 1:1. With two or more left over, or a label fitting two, attach no label: the
      results are compared without this normalization and the reason goes into the normalization record
    - neither values nor column names are keys
  - **total rows are declared by SQL, never searched for in the table**: `ROLLUP`, `CUBE`, `GROUPING SETS` in the
    grouping clause; a `GROUPING(k)` flag in the projection; `COALESCE(k,'Total')` or
    `CASE WHEN GROUPING(k)=1 THEN 'All'` covering the key; a `UNION ALL` branch with a constant in the key slot and
    no grouping, reading the same rows as the grouped branch. **Without a readable declaration nothing is removed,
    and rows are removed only on the side that declares** (with `ROLLUP` on one side only, only that side shrinks),
    each side read in its own spelling. Total rows can be rebuilt from the rest, so removing them is lossless
    - `GROUP BY k WITH ROLLUP` (MySQL, MariaDB, old T-SQL) is the same declaration leaving the rolled-up axes in the
      grouping clause; every grouping key is then read as rolled up
    - a `UNION ALL` branch reads the same rows when its FROM, JOIN and WHERE are those of the grouped branch by
      expression shape; it may add only conditions fixing one of its constant keys to one value (`'Seoul', 'Subtotal'`
      with `WHERE region = 'Seoul'`). Any other branch (`'Overseas'` read from another table) is a row of the answer
      and stays
    - limit: a `ROLLUP` grand total has NULL keys and **cannot be told from a NULL key already in the data**.
      Telling them apart takes the SQL projecting `GROUPING()`, which is the SQL's choice
  - **a dimension axis created by normalization is a key, not an order; `ignoreRowOrder` does not cover it.** Once
    long, compare (identifier columns + dimension column + measure) as one row group, not column by column; labelled
    rows likewise compare as (label, measure) groups. Row order is still ignored; row correspondence comes back
  - **code-value spelling is normalized only when the column's source semantic column declares a Notation; without one
    the values differ.** Trace the result column back to its source column (through functions too) and convert to the
    separator-free form only values that **fit that semantic column's Notation position by position** (`####-##`: `#`
    is one character of the value, anything else a separator position; one of several patterns). The separator kind
    (`-`, `/`, `.`, space) does not matter. Columns not traced back, undeclared columns and values fitting no pattern
    stay as they are; what was converted goes into the normalization record
- **Why**: result comparison inherently gives false passes, and a device that aligns shapes to pass pushes that risk
  up; with lossless transformations, results that pass after aligning were the same results, and a lossy one loses
  that guarantee. Wrapping a query in a CTE is only a different expression, yet reading only the outermost projection
  would leave the wrapped one unnormalized and Undecidable. `MIN(… ELSE 0)` over all-positive values prints 0 in
  every cell and **falsely passes** a pred holding 0 — unlike a false fail, nobody looks at it. Reading a 0 cell
  as no row would pass a pred that drops a real zero-sales row; the warning sends the fix to the gold instead.
  `COUNT(CASE WHEN cond THEN 1 ELSE 0 END)` is common in the field but counts every row; reading it as a pivot would
  make the author's misconception fact. Pairing by value would never show changed values, by name would contradict
  SE-I3's keeping alias out; pairing only when all pair 1:1 leaves no path to a wrong pairing passing, and failing to
  pair costs only staying Undecidable. Finding total rows by a label list ("Total", "total"…) or "all measures zero"
  marks region code `ALL` or a legitimate zero-sales department as a total and **drops it from comparison**, so pred
  passes even with that row wrong — and misses the real `ROLLUP` grand total, whose key is NULL, not a label.
  Losslessness only at the moment of turning long is no use: a next step sorting each column vector separately loses
  which row a value came from, so a wrong answer with values swapped across the axis passes, and that hole grows as
  normalization reaches more queries. `ignoreRowOrder` means "row order is not part of the answer", not "which row a
  value belongs to is not part of the answer". Deleting separators without positions is not injective: `1010-01` and
  `10-1001` become one value, and a result aggregating another account passes. Converted values never contain a
  separator and have some pattern's character count; values left alone contain one or differ in length from every
  pattern; the two never overlap, so it is lossless. Values fitting two patterns that differ only in layout becoming
  equal is what the declaration says. Value shape is not used, as with total rows: `202601` can overlap amounts or
  counts, and guessing from data gives false passes. When an undeclared column's spelling differs, the fix belongs in
  whichever SQL is wrong, not in the comparator.

<!-- generated: spec-links — do not edit -->
- **Code**: `DeclaredNotation` · `PivotShape#fillsEmptyCellsWithZero` · `PivotShape#skippedBy` · `ResultCanonicalizer` · `RollupShape`
- **Tests**: `ColumnNotationLookupTest` · `DeclaredNotationTest` · `LabelPairingTest` · `PivotShapeTest` · `ResultCanonicalizerTest` · `ResultComparisonMatrixTest` · `RollupShapeTest` · `UnpivotedAxisRowCorrespondenceTest` · `UnpivotedRowCountDifferenceTest` · `ZeroFilledPivotWarningTest`
<!-- /generated -->

#### SE-I77 · A row-count difference alone does not end in Fail
- **Applies to**: a comparison whose results differ in row count
- **Rule**:
  - roll up the finer side by the coarser side's grouping key, compare, and only then judge
  - **roll up presumes both SQLs split the same base row set by different keys, confirmed by structure**: FROM, JOIN
    and WHERE must be the same. When a FROM source is a CTE or derived table, compare **bodies, not names** (same
    name with another body is another set; other names with the same body are the same set). When the aggregate is
    inside a CTE and the outer block only reads it (no condition, join or aggregate), read the inner block.
    Additivity is looked up by tracing CTEs back to physical columns; an expression that reaches no physical column
    counts as undeclared
  - **the grouping key is what the grouping clause splits rows by, projected or not**: an unprojected key still makes
    that side finer. When the coarser side does not project one of its keys, its rows cannot be told apart and the
    pair is Undecidable (`SHAPE`)
  - **"same" is asked of expression shape, not SQL text**: fold only column qualifiers and the case of unquoted
    identifiers; never fold string literals or quoted identifiers
  - **a row-count difference that is no roll-up question ends in Fail, and the reason quotes why from where the SQL
    said it.** With the same grouping keys on both sides there is nothing to roll up, so the answer differs; a WHERE
    condition on one side only declares the difference and goes into the reason (split by AND only; an OR stays
    whole, since splitting it would read an unapplied condition as applied). **The verdict does not change**
  - **a side turned long by normalize is read in its long shape**: its grouping keys include the axis normalization
    created (SE-I76), so equal keys end in Fail as above. Roll up keeps that axis and compares row groups; a roll up
    that would remove it is Undecidable (`BASE_ROWSET`), since a pivot reads only the values it lists
  - **the statements whose shape is read are both after name resolution (before Access Rule shaping), not authored
    text.** Pivot, label pairing, total rows, roll up's base row set and one-sided WHERE all
    read these two. The gold and pred SQL on screen and in history stay authored; the rewrite lists link the two
    (SE-I46)
  - **expressions in a reason are shown in SQL spelling**: compared in normal form, shown as the SQL wrote them
- **Why**: grouping the same calculation by another key is a legitimate difference when the question named no unit;
  ending at a row-count mismatch would make that whole axis wrong. Rolling up two results whose join, filter or CTE
  body differs lets inflated or filtered values match by chance, a false pass; names are chosen by people and are not
  a set's identity. Reading a long-turned side by its authored projection count sends a plainly wrong answer to
  Undecidable; its listed values are a condition no WHERE shows. A regex over text misses Korean aliases, leaving
  qualifiers, and stripping whitespace reaches inside literals and makes different values equal. With only "row count mismatch (gold=3, pred=2)", telling a
  mistake from a definition choice takes opening the results; where that judgment is made is the entry point for
  registering an alternative gold (SE-I80). Authored pred uses Semantic Layer names (`salary_transfer_daily`), gold
  physical names (`tb_adw_mve105l`), so one table and condition become different text and nothing compares in one namespace (2026-10-11: every run with equal
  values went Undecidable). Statements after shaping are not read because shaping wraps the FROM table in a derived
  table, moving the source's identity from name to body: wrapped on both sides it is not wrong, but it is not the
  shape the author declared. A normal form printed verbatim gives lines like
  `AVG recompute lacks SUM·COUNT: (Avg this=(Column this=(Identifier this="amount")))` that tell the reader nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#predShapeSqlOf` · `FilterShape#onlyHere` · `ResultCanonicalizer` · `ResultComparison#compare` · `ResultDerivability#derive`
- **Tests**: `FilterDifferenceInReasonTest` · `ResultComparisonMatrixTest` · `ResultDerivabilityTest` · `UnpivotedRowCountDifferenceTest`
<!-- /generated -->

#### SE-I81 · When pred declares a wider range on gold's column, trim and compare again; a match is Range
- **Applies to**: a comparison whose row counts differ, before roll up
- **Rule**:
  - trim pred's result to gold's range and compare again; on a match, judge Range
  - **the range is read only from what the two SQLs' WHERE declare**: conditions of one column and literals only
    (`BETWEEN`, comparison operators, `IN` lists, `=`); an open-ended range (`>= 2020`) is a range. Conditions in one
    block combine by AND; when every block, CTEs and subqueries included, declares the same range, that is the SQL's
    range. Not read when blocks declare different ranges, when two or more columns were widened, or when pred has no
    range on that column at all. A range is never guessed from result values
  - the rest of the structure (FROM, JOIN, CTE) need not match
  - **trim only when trimmable**: the column comes out as a pred result column as is (through alias and cast only),
    and every pred row classifies inside or outside gold's range. Numbers compare as numbers, strings lexicographically
    only when their character shape (digit positions, separators) matches, date-times as dates only at midnight. With
    any row unclassifiable, do not trim; with no row outside the range, do not trim either
  - **SQL with a row limit (`LIMIT`, `FETCH`, `TOP`, `OFFSET`, `QUALIFY`, `ROWNUM`) in its outer block is not read**
  - **a trimmed comparison that does not match gives this axis no verdict**; roll up and what follows judge as usual
  - **never folded into Pass**
  - **`allowWiderRange`, when set, is followed**: true → Pass when the trim matches (what was trimmed goes into the
    normalization record); false → this axis is skipped and roll up and what follows judge. Empty on the Eval Case →
    the global value; empty there too → Range. **There is no product default** (SE-C2)
- **Why**: a verdict dropping to Undecidable or Fail only because context rows that change no answer (base year,
  prior year) were attached makes a person open the results to learn the answer is right; how far a period widens is
  combinatorial, so alternatives registered one by one cannot keep up. A boundary guessed from data gives false
  passes, as with total rows; a missing condition is not a widened range but a dropped condition. The real shape of
  this axis is structurally different — gold ranging in two CTEs, pred in one block (2026-10-07, demo finance run 35,
  case 28) — so requiring equal structure would miss it; it still cannot become a false pass, because the trimmed
  values must match gold exactly and even then it is not Pass. `'2024-01-01'` and `'20240101'` do not sort as dates;
  sending an unclassified row either way makes a match no proof. Out-of-range rows push in-range ones out: a top 3
  picked over a wider range, trimmed to match, is not the same question's answer. Calculations leaning on
  out-of-range rows (vs prior year, running totals) may legitimately differ on the widened side, so calling a failed
  trim Fail would turn an Undecidable into a Fail. A question whose answer spans the whole result (row count, rank,
  average) is changed by a widened range; SQL cannot tell all of it and the question must be read, so it is a review
  bin like Grain. Widened ranges change answers often enough that a default of allowed would pass such wrong answers
  silently, and disallowed would return to before this axis; a person who sees Range and decides "context rows are
  fine for this question" sets true on that case only.

<!-- generated: spec-links — do not edit -->
- **Code**: `RangeShape#trim` · `ResultComparison#rangeWider`
- **Tests**: `ResultComparisonMatrixTest`
<!-- /generated -->

#### SE-I78 · Roll up is an allowlist; every form not listed is Undecidable
- **Applies to**: whether roll up may judge a pair
- **Rule**:
  - recoverable: `SUM` of a value additive along the axis removed; `COUNT(*)` and `COUNT(column)`; `MIN` and `MAX`
    (additivity not asked); `AVG`, as a weighted average from the `SUM` and `COUNT` the finer side carries;
    `SUM(a)/SUM(b)` ratios (a literal multiplier such as `× 100` is stripped). The finer side may be raw rows, not an
    aggregate: then rows are counted and averaged directly. Either side may be the finer
  - Undecidable, among others: results filtered after aggregation, per-row computed values, deduplicated results,
    results inflated by a join, ratios whose numerator and denominator are not in the result, values whose
    additivity is undeclared or that cannot be summed along the axis roll up removes. Reasons and kinds: SE-I87
- **Why**: a denylist lets unlisted forms pass silently. A narrow boundary costs one more review item; a wide one
  costs false passes.

<!-- generated: spec-links — do not edit -->
- **Code**: `ResultDerivability#derive` · `ResultDerivability#planMeasure`
- **Tests**: `ResultComparisonMatrixTest` · `ResultDerivabilityTest`
<!-- /generated -->

#### SE-I87 · An Undecidable reason carries a kind, and the kind says what a person does
- **Applies to**: every reason roll up gives for Undecidable
- **Rule**: report each reason with its kind along with the verdict, in the verdict detail as
  `[KIND] prose / [KIND] prose`; run summaries, history and admin tools split by kind and never parse the prose.

  | What trips it | Why | Kind |
  |---|---|---|
  | `HAVING`, a row limit on the result (`LIMIT`, `FETCH`, `TOP`, `OFFSET`, `QUALIFY`) when either side aggregates, a `JOIN` on one side only, window functions, `SELECT DISTINCT`, `COUNT(DISTINCT)`, a scalar subquery in the projection, a non-pass-through `SELECT *`, a condition, join or aggregate over an aggregated CTE, a grouping key the coarser side does not project, a subtotal axis (`ROLLUP`, `CUBE`, `GROUPING SETS`) not projected, a finer side that groups without an aggregate | roll up's premise broke, or what was projected cannot be read | `SHAPE` |
  | `WHERE` differs · same CTE name, different body | the base row set cannot be confirmed the same | `BASE_ROWSET` |
  | roll up would remove the axis normalize created by turning a side long | a pivot reads only the values it lists, a condition no WHERE shows, so the base row set cannot be confirmed the same | `BASE_ROWSET` |
  | grouping keys overlap but neither is a subset | which side to roll up is undefined | `KEYS` |
  | rolling up a non-additive value (margin) · rolling up a semi-additive value (balance) with the **time axis** removed | the value cannot be summed; time is told by key-name hints and column type (DATE); a removed key that is not projected has no column type to read and counts as time | `NON_SUMMABLE` |
  | additivity **undeclared** | before authoring every `SUM` comes here; this reason list is the authoring priority | `ADDITIVITY` |
  | `AVG` without `SUM`·`COUNT` · a ratio without its denominator · the finer side lacks the coarser side's `SUM(amount)` | the result lacks what recovery needs | `MEASURE` |
  | an aggregate argument that is not a column: `SUM(amount * rate)`, `COUNT(expr)`, `MAX(expr)` | the conversion rule is inside the expression, so the sums cannot be known equal | `MEASURE` |

  What each kind asks of a person:
  - `SHAPE`, `MEASURE`: **rewrite** that side's SQL into a judgeable shape (gold if gold is outside the allowlist,
    pred if pred is)
  - `BASE_ROWSET`, `KEYS`: **look at pred** — structure confirmed the base row set or grouping key differs; a defect,
    or a definition choice and then the entry point for an alternative gold
  - `ADDITIVITY`: **author additivity** in the Semantic Layer
  - `NON_SUMMABLE`: **check whether the grouping-unit difference fits the question** — additivity is declared and
    blocked the roll up; a pred defect, or a definition choice and then the entry point for an alternative gold
- **Why**: with prose only, consumers see a "cannot judge" suffix and open the SQL per case to decide whether to
  rewrite gold or fix pred — and that decision is why the Undecidable bin exists. Undeclared and declared
  non-additive are not one kind: an authored column would keep surfacing as authoring work, and the reason list could
  not serve as authoring priority. `BASE_ROWSET` is not promoted to Fail because "different" is asked of expression
  shape (SE-I77): conditions equal in meaning but spelled differently would falsely fail.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalResultShape#kindsOf` · `ResultDerivability#derive` · `UndecidableReason`
- **Tests**: `TestToolsKeepEveryVerdictTest` · `UndecidableReasonKindTest`
<!-- /generated -->

#### SE-I80 · An alternative gold carries the definition choice it represents, and is not registered without it
- **When**: an alternative gold is saved
- **If all**:
  - it is newly registered
- **Then**: register it only with its reason: which definition choice it represents
- **Otherwise**: alternatives stored without a reason are read as they are; no bulk conversion fills reasons in
- **Why**: each alternative adds one pass path, and the case catches that many fewer wrong answers. Judging that
  trade later needs a record of what was accepted as right; with only SQL there is nothing to judge by, and failures
  are buried silently. Accumulated reasons become an asset: the deployment's definition conventions. A bulk
  conversion would fill in reasons no person gave, the opposite of what this rule seeks.

<!-- generated: spec-links — do not edit -->
- **Code**: `AltGoldSql` · `EvalCaseSheetFormat` · `EvalCrudService#serializeAltGoldSqls`
- **Tests**: `AltGoldSqlShapeTest` · `NewAlternativeGoldNeedsAReasonTest`
<!-- /generated -->

#### SE-I79 · The verdict is deterministic
- **Applies to**: every verdict
- **Rule**: the same input gives the same verdict. The one exception is, within a case split as Grain, deciding
  *which grouping unit the question asked for*.
- **Why**: a verdict that wavers on the same input is noise, not a regression signal, and gives no ground when
  discussing a verdict with a customer. The exception is confined to Grain because only that judgment cannot be made
  without the question, the bin is small so the cost is small, and any wavering stays inside it.

<!-- generated: spec-links — do not edit -->
- **Code**: `ResultComparison` · `SqlResultEvaluator`
- **Tests**: `GradingVerdictIndependentOfSpillTest` · `StoredPredGradesLikeTheCarrierTest`
<!-- /generated -->

#### SE-I88 · With `codeLabelEquivalent` on, a code and its Code Mapping label are the same value — judged per column pair, by the values
- **Applies to**: comparing one gold target column with one pred column when `codeLabelEquivalent` resolves to true
  (SE-C2) and the two columns do not already match
- **Rule**: the pair matches when there is one registered Code Mapping dictionary such that **every** non-null value
  of both columns is a code or a label of that dictionary, and turning codes into labels on both sides makes the
  columns match. Which dictionary is decided by the two columns' values, not by the SQL that produced them. A pair
  that already matches is untouched, and where normalization created a dimension axis the row groups are compared
  in the same label space. Off (the product default) changes nothing.
- **Why**: reverse labeling follows the SQL's column lineage, so the same code can come out as a label from one SQL
  and stay a code from another that spells the same intent differently (a constant column, a computed branch). Gold
  and pred go through the same labeling and still differ — a false Fail that no setting on a column list can
  express without dropping the column from the check. Deciding from the values instead of guessing a label for the
  constant keeps a wrong label from becoming a wrong pass: a column with any value outside the dictionary does not
  qualify. Opt-in because it deliberately treats a code and its name as one answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeLabelEquivalence` · `EvalComparisonJudge#withCodeDictionaries` · `ReverseCodeMappingApplier#dictionaries` · `SqlResultEvaluator#evaluate`
- **Tests**: `CodeLabelEquivalenceTest`
<!-- /generated -->

## 4. What it judges beyond EX

Plain EX (exact match) compares the two result tables as they are, so **matching values in another shape are
wrong**. Each case below is Fail under it; quvi-data tells them apart by reading what the two SQLs declare. Because it
reads, **identical result tables can get different verdicts when the SQL differs** (§4.4).

### 4.1 The same answer laid out wide or long → Pass

```
gold                          pred
account  Jan  Feb  Mar        account  month  amount
sales    100  120   90        sales    1      100
purchase  40   50   45        sales    2      120
                              sales    3       90
                              purchase 1       40
                              …
```

Row and column counts differ, but the answer is the same. gold's `SUM(CASE WHEN month = '1' THEN amount END) AS "Jan"`
already declares **(dimension = month, value = '1', measure = amount)**, so it is turned long by that declaration,
without guessing. `SUM(amount) FILTER (WHERE month = '1')`, a CTE-wrapped pivot and
`PIVOT (SUM(amount) FOR month IN ('1','2'))` read the same (SE-I76). `AVG(CASE WHEN month='1' THEN amount ELSE 0 END)`
is not January's average but an average with zeros mixed in; folding it back as January's average would make
normalization produce a false table.

**Some wide results have no dimension column**: columns counting different tables or conditions —
`SELECT (SELECT COUNT(DISTINCT c) FROM salary WHERE …) AS salary, (SELECT … FROM pension WHERE …) AS pension`, or
`COUNT(DISTINCT CASE WHEN p1 THEN c END), COUNT(DISTINCT CASE WHEN p2 THEN c END)`. What splits the columns is the
condition and source themselves. When the other side stands the same categories long as `UNION ALL` branches
(`SELECT 'salary' AS category, COUNT(…) FROM salary WHERE … UNION ALL SELECT 'pension', …`, or that in a derived
table regrouped outside by `GROUP BY category`), branch labels pair with columns by declaration (SE-I76).

### 4.2 A total row on one side only → Pass

```
gold                pred
dept    amount      dept    amount
sales   100         sales   100
admin    50         admin    50
Total   150
```

gold declares the total with `GROUP BY ROLLUP(dept)` and covers its key with `COALESCE(dept,'Total')`; only that row
is removed before comparing (SE-I76).

### 4.3 The same calculation grouped by another unit → Grain

```
gold                          pred
account_code  account_no  amount    account_code  amount
1010          A1          100       1010          150
1010          A2           50       1020           70
1020          B1           70
```

Re-summing the finer side (gold) by the coarser side's (pred's) key matches exactly. **Not folded into Pass**: the
calculation is right, which does not mean it grouped by the unit the question asked, so it goes to a person, shown
with which side is coarser. Either direction works (pred may be the finer).

`AVG` is not a simple average:

```
gold                                   pred
branch  month  total  count  avg       branch  avg
Seoul   1      300    3      100       Seoul   160
Seoul   2      500    2      250       Busan   100
```

`160` is `(300+500)/(3+2)`, not `(100+250)/2 = 175`. The finer side carries `total` and `count`, so the weighted
average is recovered exactly; without them nothing can be recovered and it is Undecidable.

**A semi-additive value depends on the axis.** Rolling balances up from `branch, account` to `branch` (account balances
at one moment into branch balances) is a right calculation and comes here. Rolling the same value up with the **time
axis** removed (adding monthly balances) yields a number that means nothing: Undecidable (§4.4). CTE names differing
(`a` vs `b`) over the same body are the same set; the same name over different bodies is refused (§4.4).

### 4.4 What must not be re-summed → Undecidable

**The result tables are exactly those of §4.3, and the verdict differs.**

```
gold                          pred
account_code  account_no  amount    account_code  amount
1010          A1          100       1010          150
1010          A2           50       1020           70
1020          B1           70
```

Only gold's SQL differs: `FROM ledger l JOIN account a ON a.account_no = l.account_no`. The join may have inflated
rows, so re-summing would pass double counting, and a comparator reading only tables cannot tell the two apart. **A
narrow boundary costs one more review item; a wide one costs false passes** (SE-I78). Reasons and kinds: SE-I87.

### 4.5 Undeclared rows are not removed → Fail

```
gold                pred
region  amount      region  amount
Seoul   100         Seoul   100
Busan    50         Busan    50
ALL      70
```

`ALL` is not a total (a total would be `150`): it is a legitimate region code for nationwide contracts, and pred
dropped it with `WHERE region <> 'ALL'`. No SQL declares a total, so **nothing is removed**. Searching by label list
("Total", "total", "ALL"…) or "all-zero row" would drop it from both sides and give a **false pass**.

**Two more of the same shape**: pred dropping a zero-sum department with `WHERE amount > 0` (zero is part of the
answer), and pred filtering rows with `WHERE amount >= 50`, unrelated to labels. In all three **both grouping keys are
the same, so there is nothing to roll up**: not Undecidable, a different answer (SE-I75). The one-sided WHERE goes into
the reason, so a mistake can be told from a definition choice without opening the results (SE-I77):

```
행 수 불일치 · Gold 3행 / 예측 2행 — 예측 SQL 에만 있는 조건: region <> 'ALL'
```

### 4.6 A query range read wider → Range

The question is "account A's month-end balance trend, Jan–Jun 2024", and pred read the month before to show the
starting point:

```
gold: WHERE base_month BETWEEN '2024-01' AND '2024-06'     pred: WHERE base_month BETWEEN '2023-12' AND '2024-06'
base_month  balance                                          base_month  balance
2024-01     100                                              2023-12      80
2024-02     120                                              2024-01     100
…                                                            …
2024-06     130                                              2024-06     130
```

pred's range contains gold's, and `base_month` is a result column. Trimmed to gold's range, the six rows match.
**Not folded into Pass**: whether the attached row is context or changes the answer depends on reading the question
(SE-I81). The same widening gives no Range when:

- **trimmed values still differ** — the in-range answer is wrong; roll up and what follows judge as usual;
- **another condition went missing too** — for "January withdrawals", pred dropping `type = 'withdrawal'` and reading
  from December leaves deposit rows in range after trimming;
- **a row limit applies** — "top 3 withdrawals in H1" picked from December lets December transactions into the top;
- **the range column is not in the result** — "withdrawal total per account in H1" has no date column to trim by,
  and the wider range changes the totals.

## 5. Contracts

#### SE-C1 · evaluate(gold result, pred result, options) gives Pass / Grain / Range / Undecidable / Fail
- **Applies to**: every comparison of two result row lists under the comparison options (`condition_cols`,
  `ignoreRowOrder`, `ignoreColumnOrder`, `allowExtraColumn`, `allowWiderRange`, `codeLabelEquivalent`,
  `tolerance`)
- **Evaluation**: first matching row, top to bottom

| # | Condition | judge |
|---|---|---|
| 1 | the gold result is empty | Fail (SE-I2) |
| 2 | after normalize (SE-I76), every gold target column vector matches some pred column vector, and where normalization created a dimension axis the row groups match too | Pass |
| 3 | row counts differ and trim matches (SE-I81) | Range |
| 4 | row counts differ and both grouping keys are the same (SE-I77) | Fail |
| 5 | row counts differ and roll up cannot hold (SE-I78) | Undecidable |
| 6 | row counts differ and roll up matches (SE-I77) | Grain |
| 7 | otherwise | Fail |

- **Also**: where a comparison option has decided a review-bin difference, it gives Pass or Fail instead (SE-I75).
  Side effects: none. The comparison is a pure function and touches no pipeline or DB state; additivity lookups only read.
- **Why**: one function, one order, so every consumer gets the same verdict for the same pair (SE-I79).

<!-- generated: spec-links — do not edit -->
- **Code**: `ResultComparison#compare` · `ResultDerivability#derive` · `SqlResultEvaluator#evaluate` · `Verdict`
- **Tests**: `ResultComparisonMatrixTest` · `SqlResultEvaluatorTest` · `UnpivotedAxisRowCorrespondenceTest`
<!-- /generated -->

#### SE-C2 · Eval options resolve per option, the Eval Case first
- **Applies to**: each comparison option of one comparison
- **Evaluation**: first matching row, top to bottom

| # | Condition | resolve |
|---|---|---|
| 1 | the Eval Case sets the option | the Eval Case's value, always |
| 2 | the global Eval Settings passed in the call set it | the global value |
| 3 | the option has a product default | the product default: `tolerance` 0 for a plain column and 0.01 for a computed one (SE-I4); `ignoreRowOrder`, `ignoreColumnOrder`, `allowExtraColumn` true; `codeLabelEquivalent` false |
| 4 | otherwise | null (`allowWiderRange` has no product default): the verdict is Range (SE-I81) |

- **Why**: each Eval Case owns its comparison criteria. The global setting supplies defaults for new tests and fills
  unset items; it is not an override channel.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#buildEvalOptions` · `EvalOptions`
- **Tests**: `EvalComparisonServiceEvalOptionsFallbackTest` · `GlobalEvalSettingsServiceTest`
<!-- /generated -->

#### SE-C3 · One test comparison: input, output, and which verdict is canonical
- **Applies to**: comparing one Eval Case
- **Rule**:
  - input: an Eval Case and a user id. Output: the comparison result — pass flags for the Result, Time and Trajectory
    axes and the overall flag, pred and gold SQL, the evaluation result, gold and pred results, error message,
    Workflow id, execution time
  - **the five verdicts pass through unfolded**: consumers (persistence, history, run summary)
    receive all five
  - **the overall flag is the canonical case verdict**: persistence, history and reporting (run
    summary, agent summary) all read it. No consumer reads the Result flag alone
- **Why**: showing Grain, Range or Undecidable folded into failure would void SE-I75. The Result flag is only one of
  three axes.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#finalizeAxes` · `EvalComparisonResult` · `EvalRunResultRepository`
- **Tests**: `TestToolsKeepEveryVerdictTest`
<!-- /generated -->

## 6. Intended asymmetries

#### SE-A1 · gold SQL is stored split in the text store
- **Applies to**: storing gold SQL
- **Rule**: CTEs and complex queries take SQL past 4000 characters, so gold SQL follows the split-storage pattern.
- **Why**: the text store is used only for fields that need size splitting; splitting short fields too only adds
  joining cost on read and transaction noise.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCase` · `EvalCrudService`
- **Tests**: none
<!-- /generated -->

#### SE-A2 · The comparison input is unbounded; the response preview is capped at the first 5 and last 5 rows
- **Applies to**: rows compared versus rows returned
- **Rule**: comparison sees every row (SE-I5); the response carries the head 5 and tail 5.
- **Why**: completeness versus response size. Comparison judges correctness and must not be cut; the payload needs
  only a diagnostic sample from both ends.

<!-- generated: spec-links — do not edit -->
- **Code**: `ResultPreview#of`
- **Tests**: `EvalResultPreviewTest`
<!-- /generated -->

#### SE-A3 · The tolerance default equals the onboarding recommendation
- **Applies to**: the `tolerance` product defaults (SE-I4)
- **Rule**: the value recommended to users and the product default are the same, for each column kind.
- **Why**: if they differed, the silent path where a user set nothing would compare more strictly than intended.
  Separating them makes callers remember two contracts and becomes a silent cause of false fails in production.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#buildEvalOptions` · `EvalOptions`
- **Tests**: `EvalComparisonServiceEvalOptionsFallbackTest`
<!-- /generated -->

## 7. Out of scope

- **Evaluating intermediate representations**: AGENT writes raw SQL itself, so there is no IR-level evaluation
  channel; semantic correctness is absorbed by the final SQL result's verdict. Why SMQ IR went:
  `../adr/0001-smq-deprecation.md`.
- **Judging the natural-language answer sentence** — not done (TI-I86). This file judges result-set equivalence only.
- **Execution, payload, persistence, classification, routing** — `eval_infrastructure.md` (three-depth result rows TI-I6b, the single source of Settings defaults TI-I8, outcome-kind classification and axis
  combination TI-I34, and so on).

## Appendix

### Open questions

- **SE-I4 — is `tolerance` an absolute or a relative difference?** The rule names a default of 0.01 for computed
  columns but not what it bounds. Option "absolute": two numbers match when they differ by at most 0.01. Option
  "relative": the bound scales with the value. Today the code compares the absolute difference.
- **SE-I35 row 4 — do alternative golds run when the primary's verdict is Grain, Range or Undecidable?** The rule
  says they run "only when the primary fails the Result axis", and Grain, Range and Undecidable are not Pass but are
  not Fail either (SE-I75). Option "as row 5": they run, and pred equivalent to an alternative passes. Option "no
  alternative": the review bin or Undecidable stands. Today the code runs them on every verdict other than Pass and
  adopts an alternative only when it passes.
