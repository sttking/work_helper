# Column Label (display names of result columns) — Business Intent

> ID prefix: CL
> Related: ADR [`8wzt3b`](../adr/8wzt3b-a-label-review-decides-what-a-column-name-keeps.md)
>   (the earlier label review; no LLM in quvi-data runs it, DEP-D22),
>   ADR [`0160`](../adr/0160-labels-are-approved-by-default-reject-teaches-the-next-one.md)
>   (the earlier promotion gate's design and why it went),
>   [`33yypy`](../adr/33yypy-column-labels-are-edited-by-operator-instruction-through-quvibot.md)
>   (operators also take down and pin through the operator tools).

## 1. Purpose / Why

The Column Label store keeps, per Universe, the display names people have set or approved for result columns that no
Semantic Layer label names. quvi-data calls no LLM (DEP-D22), so it neither generates nor reviews a label: a label is
set, approved and taken down by a person, on the screen or through the operator tools. Rows that were named or frozen
automatically before stay in the store until a person judges them.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| ACTIVE | In use: the store's name for its column. |
| PENDING | Kept, not in use. The rows generated before that nobody has judged; nothing generates a new one. |
| REJECTED | A person rejected this wording. |
| DEACTIVE | A person took the column's label down without judging the wording. |

### Actions

| Action | Meaning |
|---|---|
| set | A person adds a label for a column on the screen, or edits a row's wording or state there. |
| resolve | Decide which Column Label a result column has (CL-I6). |
| force-approve | A person sets a PENDING or REJECTED row to ACTIVE. |
| reject | A person sets a row to REJECTED. |
| deactivate | A person sets a row to DEACTIVE. |
| write | The operator tools set a column's label on an operator's instruction: on the semantic column the column traces back to, on the conversation's Branch, or in the Column Label store (CL-I13). |
| pin | An operator sets a column's label. It becomes a person-set ACTIVE row, which wins over rows frozen automatically before. A column that traces back to a semantic column is pinned on that semantic column instead, since resolution reads the Semantic Layer first and a store row would never show. |

Reject and deactivate are **taking a label down**, the domain's only judgment.

### Other terms

- **Column**: what a label row is keyed by. A result column that traces back to one origin column is that column's
  semantic column; any other is its alias. The result header is not the key: it is the name as
  written, so one column comes under different headers in different queries (SL-I3).

## 3. Invariants

#### CL-I1 · Only a person makes a label ACTIVE
- **Applies to**: every row of the Column Label store
- **Rule**: a row becomes ACTIVE only when a person sets, pins or force-approves it. No turn's label is generated,
  saved or frozen by quvi-data.
- **See**: DEP-D22 (no LLM) · CL-I4 (what each action does) · CL-I8 (through the agent)
- **Why**: naming a column from its question, and deciding what the name means for later questions, both need an LLM,
  and quvi-data calls none. An ACTIVE label names every later column with the same name, so without that judgment
  the decision is a person's.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabelManagementService#bulkApprove` · `ColumnLabelManagementService#createColumnLabel` · `ColumnLabelManagementService#pinLabel` · `ColumnLabelManagementService#updateColumnLabel`
- **Tests**: none
<!-- /generated -->

#### CL-I2 · An ACTIVE label stays until a person changes it
- **Applies to**: whether an ACTIVE label's wording is right, rows frozen automatically before included
- **Rule**: a wrong label is fixed by a person taking it down or pinning another; no machine judges it again.
- **Why**: a wrong label costs a wrong Column Label, not a wrong number, and it can be undone.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabelManagementService#pinLabel` · `ColumnLabelManagementService#rejectActive`
- **Tests**: none
<!-- /generated -->

#### CL-I4 · What a person's action does to a row
- **Applies to**: a force-approve, reject or deactivate on one row
- **Evaluation**: first matching row, top to bottom

| # | Condition | force-approve | reject | deactivate |
|---|---|---|---|---|
| 1 | the row is PENDING | ACTIVE | REJECTED | unchanged |
| 2 | the row is ACTIVE | unchanged | REJECTED | DEACTIVE |
| 3 | the row is REJECTED | ACTIVE | unchanged | DEACTIVE |
| 4 | otherwise | unchanged | unchanged | unchanged |

- **Also**: a DEACTIVE row comes back only when a person edits its state on the screen. Nothing automatic brings back
  what a person took down.
- **Why**: a take-down is a person's judgment, so only a person undoes it.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabelManagementService#bulk` · `ColumnLabelManagementService#deleteColumnLabel`
- **Tests**: none
<!-- /generated -->

#### CL-I6 · The Semantic Layer label comes first, then the store
- **When**: a result column's Column Label is resolved
- **If all**:
  - the column traces back to a semantic column in use that has a label
- **Then**: resolve to that semantic column's label
- **Otherwise**: resolve to the column's ACTIVE store row, a person-set one ahead of one frozen automatically before,
  then the most recently changed; with no ACTIVE row the column has no Column Label
- **Why**: the Semantic Layer label is reviewed on the Version axis, and a person's wording outranks one no person chose.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabelService#findCachedLabels` · `ListColumnLabelsHandler#byColumn`
- **Tests**: none
<!-- /generated -->

#### CL-I8 · Operators decide what is taken down, pinned or force-approved; the screen and the agent carry it out
- **When**: the agent takes down, pins or force-approves a label
- **If all**:
  - an operator named that column, **or** chose those rows, in the conversation
  - for a store write that has no Branch: the operator was shown, row by row, what will change **and** agreed by
    applying the confirmation card
- **Then**: carry out the force-approve, reject, deactivate or pin with the roles of the operator who applied it; the
  record names that operator
- **Otherwise**: do not write. the agent never takes a label down or force-approves one on its own while diagnosing.
- **Also**: a bulk force-approve, reject or deactivate through the operator tools is the screen's bulk action on the rows the card
  showed, under CL-I10. Rows the action does not take, and ids outside the caller's Universe, are named to the operator
  and left alone.
- **Why**: a take-down removes a name and a force-approve sets one for the whole Universe (CL-I1), so an agent
  doing either would be acting on its own judgment; the hands are handed over, the judgment is not. The agent is a
  channel because operators usually spot wrong names in conversation with it (ADR 33yypy), and every console screen
  operation is also an operator tool operation, so going over the store in bulk needs no switch to the screen: `ListColumnLabels`
  reads one page of a status, searched, with the count of every status for that search, or one page of wordings each
  with every row that carries it.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabelManagementService#bulk` · `ColumnLabelManagementService#pinLabel` · `ColumnLabelManagementService#rejectActive` · `EditColumnLabelHandler` · `ListColumnLabelsHandler` · `quvi-data/src/main/resources/seed/skills/column_label.md`
- **Tests**: `ColumnLabelBulkCardTest` · `ColumnLabelCardAppliesShownRowsTest` · `ColumnLabelOperatorCaseTest` · `ColumnLabelPinCardTest` · `EditColumnLabelHandlerTest` · `ListColumnLabelsHandlerTest` · `McpPersonDecisionTest`
<!-- /generated -->

#### CL-I9 · Every change to a label row's state or wording leaves one history line
- **Applies to**: every path that changes a row: the screen's add, edit, force-approve, reject and
  deactivate; pins, take-downs and bulk force-approve, reject and deactivate through the operator tools
- **Rule**:
  - one line holds who (Actor), when, which kind of change, and the row's wording, state and display
    type before and after
  - what a person writes is recorded under that person, including through the operator tools, where it is the operator
    who applied the confirmation card. Lines of the automatic saves and freezes made before stay under the system
    Actor `auto-gate`, the same name as the marker that separates automatic from human approval; no new line is
    written under it
  - the line is written in the same transaction as the change, so neither is left without the other
  - history only grows; it is removed only when its Universe is dissolved
  - it is read per row (that column's lines) or as the Universe's most recent lines
- **Why**: rows are edited in place, and the approval marker held only the last judge, so nobody
  could say what changed, from what to what, by whom, when.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabelHistoryService#recent` · `ColumnLabelHistoryService#record` · `ColumnLabelManagementService` · `ColumnLabelManagementService#history` · `ColumnLabelTeardown`
- **Tests**: `ColumnLabelBulkCardTest` · `ColumnLabelHistoryInvariantTest`
<!-- /generated -->

#### CL-I10 · Bulk actions change only the caller's Universe
- **When**: a bulk force-approve, reject or deactivate request carries a list of ids
- **If all**:
  - the id belongs to the caller's Universe
- **Then**: force-approve, reject or deactivate it
- **Otherwise**: skip it as if the id did not exist
- **Why**: single-row surfaces check scope per row and bulk ones do not, so narrowing the list is
  their only gate. Without it, another Universe's labels could be taken down by id.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabelManagementService#bulk` · `ColumnLabelManagementService#bulkApprove` · `ColumnLabelManagementService#bulkDeactivate` · `ColumnLabelManagementService#bulkReject` · `ColumnLabelManagementService#ownLabels`
- **Tests**: `ColumnLabelBulkCardTest` · `ColumnLabelBulkScopeTest`
<!-- /generated -->

#### CL-I13 · The operator tools read result column names and their history, and change only the columns or rows the operator named
- **Applies to**: Column Label reads and edits through the operator tools
- **Evaluation**: first matching row, top to bottom

| # | Condition | write |
|---|---|---|
| 1 | the operator did not name the column **or** choose the rows | no |
| 2 | the column traces back to a Semantic Layer semantic column | that semantic column's label, on the conversation's Branch |
| 3 | otherwise | the Column Label store — the whole Universe at once, only after operator confirmation |

- **Also**: the agent does not choose where the label is stored; the rows decide. Store rows the operator chose by
  their id — to force-approve, reject or deactivate in bulk, as on the screen — are written in the store (row 3), never
  traced back to a semantic column. A column with no store row gets its first one by a pin, with the Display Type
  the confirmation card shows. Who judges and the confirmation rules: CL-I8; the operator confirms on MSF-C16's
  confirmation card. When the operator names several Semantic Layer columns — or asks for every column — the names go
  in one list written to the Branch together (an upper bound per call, the rest in the next call); each entry is
  checked on its own, the ones that pass are written, and each that does not is named with its reason, so one wrong
  entry does not cancel hundreds. Entries that would be a store write are not written by the list. The read shows each
  store row with its id and, as a separate view, the store's history lines of the named columns or of the whole
  Universe (CL-I9), to every role that reads curation. The semantic column edit tool carries no label.
- **Why**: the semantic column edit tool is loaded often during diagnosis, while a label is a rare, separate job
  (ADR 33yypy D4). A store write is a global edit outside any Branch, but per column, so it fits a conversation, and
  operator confirmation takes the place of SV-I27's sandbox.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabelManagementService#bulk` · `ColumnLabelManagementService#history` · `ColumnRefResolver` · `EditColumnLabelHandler` · `ListColumnLabelsHandler`
- **Tests**: `ColumnLabelPinCardTest` · `EditColumnLabelHandlerTest`
<!-- /generated -->

## 4. Intended asymmetries

#### CL-A1 · Column Label is not on the Semantic Layer's Version axis
- **Applies to**: how a Column Label change is approved
- **Rule**: the Semantic Layer changes main only through an approved PR, but a Column Label has no Branch, no PR and no
  pending approval: a person's change applies to the whole Universe at once (CL-I1, CL-I4, CL-I8). In place of prior
  approval, every change is in the history (CL-I9), which answers what changed, by whom and when, instead of a
  Version diff.
- **Why**: this is not an omission. A Column Label names a result column that no semantic column owns, so it has no
  place in a Version, and a wrong one is undone at once.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabel` · `ColumnLabelHistoryService#record`
- **Tests**: none
<!-- /generated -->

## 5. Known limitations (accepted)

- **A wrong label is fixed after a person has seen it.** That is the direction CL-I2 chose.
- **One name can cover two meanings.** A computed column is keyed by its alias alone, so a label a person sets for an
  alias names every later column of that alias, whatever aggregate or scale it came from.
- **A column nobody named has no Column Label.** Nothing generates one for it (CL-I1).

## Appendix

### Open questions

- **Which answer shows a store label?** CL-I6 says how a Column Label is resolved, and the operator tools report it that
  way, but no result quvi-data returns carries a store label today. Either the result carries it or the agent that
  draws the table reads it; until one is chosen, a label set in the store is seen only on the Column Label screen and
  through the operator tools.
