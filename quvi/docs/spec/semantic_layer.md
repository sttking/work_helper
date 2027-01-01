# Semantic Layer — Business Intent

> ID prefix: SL
> Related: ADR [`0001`](../adr/0001-smq-deprecation.md), `nl2sql_runtime.md`, `code_mapping.md`, `sl_version.md`,
>   `federation.md` (FED-I7, the load namespace),
>   ADR [`0105`](../adr/0105-no-metric-dimension-pre-classification.md) (no roles on the schema; grounds §1 and §3).

## 1. Purpose / Why

The Semantic Layer is a **catalog that curates and transforms the raw DDL schema for the NL2SQL agent**. A
typical NL2SQL agent receives raw `CREATE` statements; quvi-data puts a curated, transformed schema in their place.
It dresses the DDL's columns with **descriptions written by the operator** (what the column means to the
business) and decides which columns the NL2SQL work needs directly, which matter only as building blocks of
SQL snippets, and which must be hidden.

**Its core value is the description.** Whether a semantic column keeps its original name or is wrapped (§1.5), the
description carries the domain meaning the operator teaches the LLM. Without it a semantic column has no reason to
exist, and it exists independently of wrapping. Alongside, the Semantic Layer exposes a **library of commonly
used SQL snippets** (expressions) and **recommended join patterns between semantic tables** (the join graph), so the
agent can draw on domain context and patterns when it writes SQL.

The Semantic Layer is not the input manifest of a compiler but **the agent's prompt context**: the agent reads
the catalog and writes raw SQL itself.

## Vocabulary

### States

A semantic column's visibility (`ColumnVisibility`) has three values:

| State | Meaning |
|---|---|
| INCLUDED | In the DDL and needed for NL2SQL; listed in the semantic table's semantic column list. "A column the agent may use in SQL." |
| EXCLUDED | In the DDL but outside NL2SQL scope; not exposed. "Known, and hidden on purpose": PK/FK noise, sensitive columns, business meanings no longer used. |
| DEPRECATED | No longer in the DDL (drift); not exposed, and the admin UI shows the drift. A stale entry awaiting cleanup. |

A semantic table has one state of its own:

| State | Meaning |
|---|---|
| Unverified | Made by DDL import (SL-I70) and not yet seen by import-from-db: its physical axis came from a pasted DDL, not the target DB. Exposed to the agent like any semantic table. |

### Actions

| Action | Meaning |
|---|---|
| expose | Put into what the NL2SQL agent reads: the prompt context (`{table_list}`, `{table_schema}`) and `GetTableSchema` for the query consumer. |
| rewrite | Replace names in SQL on its AST, or the name part of a citation; all other text stays. |
| expand | Replace an `EXPRESSION('name')` call with that expression's body. |
| refuse | Write or execute nothing and return the reason. |
| warn | Go ahead, and return a warning that names the item. |
| flag | Show an issue or marker to the operator; nothing changes. |
| preview | Return what a change would touch and change nothing (`cascade=false`, or an unconfirmed first call). |
| execute | Carry out a change, as opposed to previewing it. |
| cascade-delete | Delete a change's dependents: expressions (with their text store body) and joins. |
| exclude | Set a semantic column EXCLUDED; the row stays. |
| include | Set a semantic column INCLUDED. |
| deprecate | Set a semantic column DEPRECATED; the row and the operator's metadata stay. |
| delete | Remove the row. |
| keep | Leave the item unchanged. |
| update | Overwrite an existing item's fields from a payload. |
| add | Create a new item from a payload. |
| derive | Set a semantic table's source coordinate from its version (SL-I7). |
| wrap | Mark SQL so the gateway encrypts a condition value, or decrypts a result column, under the semantic column's key name. |
| display | Give a result column the type its consumers format it by. |
| strip | Remove a citation's brackets and keep the name. |
| mark | Set a semantic table Unverified. |
| verify | Replace an Unverified semantic table's physical axis with what import-from-db read, and clear Unverified (SL-I71). |

### Other terms

- **Semantic name / physical name**: a semantic table's and a semantic column's `name` are semantic; a semantic
  table's `tableName` and a semantic column's `column` are physical.
- **Wrapping**: a semantic name that differs from the physical one (`name != tableName`, `name != column`). It is
  read off by comparing the two values; no flag records it. An expression is always defined by the operator and
  has nothing to wrap.
- **Query surface**: the semantic columns the agent can see when it answers, the INCLUDED ones. Other specs use this
  name; a semantic column that goes EXCLUDED or DEPRECATED "leaves the query surface".
- **Semantic schema**: a version's semantic tables with their query surface. A column is outside it when it is
  EXCLUDED, DEPRECATED or never imported; a table is outside it when no semantic table points at it (SL-I69).
- **Binding**: a Universe's tie to one DB Source. A semantic table's **source coordinate** is a binding (§2).
- **Dependent**: an expression or join that references a semantic table or semantic column. An expression that
  calls another is that one's dependent (SL-I37).
- **Citation**: `[[Table]]`, `[[Table.column]]` or `[[name]]` in free text (§5.5); a name is an expression's, a
  join's or a Semantic Context item's (`agent_custom_context.md`, ACC-I24).
- **Group**: the tables that can go into one statement; `GetTableSchema` returns them as a unit (§8).
- **Physical axis / semantic axis**: what the target DB is canonical for, and what the JSON payload is (SL-I56).
- **Reference extraction**: static analysis of an SQL fragment that yields the tables and columns it
  references (SL-C2).
- **Referenceable**: an expression the operator turned on so that SQL can call it by `EXPRESSION('name')` (§4).

## 1.5. Wrapping — original names are the default, wrapping the exception

#### SL-I1 · Original names are the default; wrapping is the exception
- **Applies to**: every semantic table `name` and semantic column `name`
- **Rule**:
  - a name is the DB's original name (table name, column name) by default. import-from-db brings names in as
    they are, with no case conversion, so every semantic table and semantic column starts unwrapped. No naming
    case is enforced
  - a semantic column always exists and carries description, visibility and type, wrapped or not; wrapping only
    marks that the name is curated too. An unwrapped semantic column still teaches meaning through its
    description, and its visibility still decides its exposure
  - the operator wraps, explicitly in the admin UI, only when the table name is not natural language (legacy
    `T002M235` → `AcctTransaction`), **or** a column's meaning is unclear or same-named columns confuse (two
    `acct_no` columns, a transaction's account number and a customer's last four digits → `accountNumber` /
    `customerAccountLast4`), **or** physical names collide (SL-I4)
- **Why**: an original name that reads naturally costs the LLM least, and needs no artefact such as case conversion.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticTable#fillDerivedName` · `SlImportService#addNewColumnsOnly` · `SlImportService#importFromDb`
- **Tests**: `SlImportServiceTest`
<!-- /generated -->

#### SL-I2 · The pre-execution rewrite turns semantic names back into physical ones
- **When**: right before `ExecuteSql`, the SQL analyzer rewrites the agent's SQL
  (`SELECT customer_acct_4 FROM AcctTransaction …` → `SELECT acct_no FROM T002M235 …`): a semantic table name, or a
  physical table name with or without its schema, in a table or qualifier position; and a semantic column name whose
  semantic table the qualifier or the statement's FROM/JOIN binds (SL-A1). In a write (SX-C6) the table it writes and
  the tables its UPDATE … FROM, DELETE … USING or MERGE … USING read bind too, and a SET target or an INSERT column
  list names a column of the table it writes
- **Evaluation**: first matching row, top to bottom

| # | Condition | rewrite |
|---|---|---|
| 1 | a schema-less table name matches two or more tables of the statement's source: one semantic table's semantic name and another's physical table name, or the physical table name of several of which not exactly one is in the source's default schema (DB-C7) or the one that is differs from the table the written semantic name matches | no: refuse the statement and ask for the schema |
| 2 | the name matches exactly, case included; an alias or CTE spelled exactly like a semantic table counts as that semantic table (`WITH Orders AS (…) … FROM Orders`) | yes. A physical table name is qualified with its database and schema |
| 3 | the identifier is quoted | no |
| 4 | the unmatched table or qualifier case-folds to a name the query defines itself (table or derived alias, CTE): `orders.amount` in `FROM Orders AS orders` | no |
| 5 | case-folding matches exactly one item | yes, to the stored spelling, even when the item is unwrapped |
| 6 | otherwise | no (folding matches two or more, or nothing) |

- **Also**: a schema-less physical table name that matches several tables of one source, exactly one of them in the
  source's default schema, resolves to that one. A semantic name equal to its own physical name counts as a physical
  name here, and the name resolves only when that table is the one in the default schema. An unqualified column is
  matched exactly only. An unwrapped item rewrites to itself (a no-op). An unqualified ORDER BY key standing alone
  and spelled like an alias of the same SELECT is that alias and is not rewritten: every dialect resolves it to the alias first, and rewriting it would sort by the column instead of the
  aliased expression (`COALESCE(balance, 0) AS balance … ORDER BY balance DESC` would put the NULL rows on top). In
  GROUP BY, HAVING and inside an ORDER BY expression the dialects resolve the input column first, so those rewrite.
  `EXPRESSION('name')` calls are expanded in this rewrite's first step and then go through it (SL-I25); an
  expression name written bare in a column position is not expanded, since it may be a same-named column. An
  `expr` body the agent copies is already in semantic names and goes through this rewrite as is.
- **Why**: source resolution folds case and lands on the same semantic table, so exact-only matching would pick the
  right source and still send the wrapped semantic name to the DB. Folding onto an alias the query defines would
  cut that alias off. A physical name the agent writes (SL-I3) must reach the same table a semantic name does;
  left unqualified it would read the connection's default schema, or be refused by a DB that needs the qualifier.
  An ambiguous name is refused because either choice can be the wrong table with no error (SL-I5). A physical name
  matched in the default schema is not such a choice: it is the table a DB reads for a schema-less name in a session
  that starts in the DB Source's default schema (DB-C7), and the rewrite writes that schema out.

<!-- generated: spec-links — do not edit -->
- **Code**: `AstNodes#namesOrderByAlias` · `SemanticRewrite#ambiguousTable` · `SemanticRewrite#matchName` · `SemanticRewrite#semanticTableOf` · `SemanticRewrite#substituteColumn` · `SemanticRewrite#substituteInsertColumns` · `SemanticRewrite#tableByPhysical` · `SemanticRewrite#tableOfBareColumn` · `SemanticRewrite#writtenTable` · `SlVersionSerializer`
- **Tests**: `PhysicalAndSemanticNamesShapeAlikeTest` · `PinnedSourceQualifiesASharedPhysicalNameTest` · `SemanticRewriteCaseTest` · `SemanticRewriteOrderByAliasTest` · `SemanticRewritePhysicalNameTest` · `SemanticRewriteTest` · `WriteNameResolutionTest`
<!-- /generated -->

#### SL-I3 · The agent may see physical names; the semantic name comes first and the physical name is its alias
- **Applies to**: what the NL2SQL agent and the operator tools are given and shown (prompt context, tool responses, refusals,
  the SQL as it ran, the next turn's replay), and the result header of a statement
- **Rule**:
  - a physical name is no secret. Any surface the agent reads may carry one: the SQL as it ran, a DB error, a refusal,
    an expression or join body written in physical names. No setting hides physical names
  - where the agent reads the Semantic Layer (`{table_schema}`, `GetTableSchema`), a semantic table and a semantic
    column are given by their semantic name, and the physical name follows as an alias only when the two differ: a
    table as `schema.table` (the bare table name in a Universe that binds several sources), a column as its physical
    column name. `{table_list}` carries no alias (SL-I52)
  - the alias is built from the narrowed manifest (AS-I17), so a table refused to the asker or a column closed to
    them shows no alias
  - the agent may write either name. Both resolve to the same physical table and column (SL-I2), and shaping,
    Masking and encryption key on the physical one, so what a person may read does not depend on the name written
  - the result header is the name as written. A bare wrapped semantic column name that the rewrite replaces gets
    `AS` its semantic name, which keeps that header; a physical name gets no `AS`
  - the operator tools carry physical names wherever they show SQL, a diff or a column. There is no name-mapping
    hand-over; federation load names still derive from semantic table names (FED-I7)
- **Why**: the Semantic Layer's value is the description and, where needed, a clearer name; neither is lost when the
  original is also shown. Documents and SQL from other systems use physical names, so the agent and the operator meet
  them anyway, and hiding them cost answers (refusals mapped back, unmappable names blanked, DB errors dropped). What
  the hiding protected, only by accident, was a hidden column; SL-I69 protects it on purpose. The alias appears only
  when it differs, so an unwrapped name (the default, SL-I1) costs nothing, and it stays out of `{table_list}` for
  size. A forced `AS` on a physical name would break grammar where an alias is not allowed, so the header follows the
  writer (ADR [xcm1gx](../adr/xcm1gx-semantic-tables-and-columns-replace-models-and-elements-and-the-agent-may-see-physical-names.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnRefResolver` · `LoadName#derive` · `SemanticRewrite#isBareOutputColumn` · `SemanticSchemaBuilder`
- **Tests**: `ColumnRefResolverTest` · `GetTableSchemaResponseShapeTest` · `SemanticRewriteResultHeaderTest`
<!-- /generated -->

### Semantic table name uniqueness — the federation load namespace stands on it

#### SL-I4 · Semantic table names are unique per version, and colliding physical names require wrapping
- **Applies to**: the semantic tables of one version
- **Rule**:
  - semantic: (version, semantic table name) is unique. It is the agent's handle, and FED-I7 loads slices under
    semantic table names with this uniqueness as the only guard against collisions, so it grounds the load
    namespace; it is not a convenience
  - physical: one semantic table per physical table, scoped by source, since `ORDERS` in two sources is no collision.
    decide: a schema unique constraint on (version, source binding, table name) / uniqueness over (source,
    database, schema, table) owned by the application (SL-I6)
  - the naming default (SL-I1) carries a physical same-name into the semantic name, so two `ORDERS` both try to
    become `ORDERS`. Where physical names collide, wrapping is required: import-from-db detects the collision,
    refuses that registration and asks the operator for a name. No sequence number is appended
- **Why**: an automatic number is a meaningless name that flows up to the agent's surface. Without detection the
  semantic-name unique constraint still blocks the row, but the operator sees only a constraint violation with no
  reason.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#rejectIfPhysicalTableTaken` · `SemanticTable` · `SemanticTablePhysicalTables#find` · `SlImportService#importFromDb`
- **Tests**: `SameSourceOtherSchemaDiffTest` · `SemanticTablePhysicalTableUniquenessTest` · `SlImportServiceTest`
<!-- /generated -->

#### SL-I5 · A semantic name cannot shadow another semantic table's physical table name
- **When**: a semantic table is saved, and in version-wide validation
- **If any**:
  - this semantic table's semantic name equals another semantic table's physical table name
  - another semantic table's semantic name equals this semantic table's physical table name
- **Then**: refuse the save; version validation reports ERROR `TABLE_NAME_SHADOWS_PHYSICAL_TABLE` (SL-I65)
- **Otherwise**: no refusal
- **Also**: only names the operator chose count. A semantic table whose name was left empty and filled from its
  physical name is no overlap. The run-time ambiguity this leaves (a schema-less name that is one semantic table's
  semantic name and another's physical table name in the same source) is refused, not resolved (SL-I2 row 1). The
  rule cannot be a unique constraint (`UNIQUE` binds a column tuple, not the union of two columns; triggers and
  function indexes are vendor-specific, ADR [0004](../adr/0004-vendor-neutral-db-portability.md)), so the
  application owns it, beside referential integrity.
- **Why**: re-running stored SQL applies the Semantic Layer expansion again. For it to point at the same thing
  (for the expansion to be idempotent), a statement in physical names must always resolve to that physical
  table. With an overlap the semantic name wins and the statement silently resolves to another semantic table: no
  error, another table's result. Mediating at run time would make one name mean different things on different
  surfaces, so the overlap is never allowed to form (ADR [0163](../adr/0163-name-shadowing-blocked-at-authoring-time.md)).
  Both directions are checked because an existing semantic table passed its own check when the other did not exist yet;
  one direction leaks the later physical name. The empty-name exception exists because same-named tables in
  different sources or schemas, each named after its physical table, are the physical axis's normal state;
  without it every multi-source deployment would be blocked. A name that could mean either table is refused at run
  time rather than given to one of them, since a guess is exactly the silent wrong table this rule exists to prevent.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticIdentityHelper#findTableNameShadowConflict` · `SemanticLayerService#rejectIfTableNameShadowsPhysical` · `SlValidationService#collectTableNameShadowIssues`
- **Tests**: `ImportTableNameShadowTest` · `SemanticRewritePhysicalNameTest` · `TableNameShadowOnMergeTest` · `TableNameShadowRejectionTest`
<!-- /generated -->

#### SL-A1 · The column axis has no shadowing rule
- **Applies to**: semantic column names against other semantic columns' physical columns
- **Rule**: SL-I5 is not applied to semantic columns. A column reference is resolved inside the semantic table its
  qualifier or the statement's FROM/JOIN binds, never by name across semantic tables. Inside that table the physical
  column wins, the physical column of an EXCLUDED or DEPRECATED semantic column included, and the semantic name is
  the fallback.
- **Why**: with precedence reversed, SQL stored in physical terms cannot be captured by a semantic name. An inactive
  column is still a physical column of its table; if a same-named semantic name won over it, a statement written in
  physical names would read another column. Picking the semantic table by column name alone turns an unqualified
  column into another table's same-named one. Locking one axis of two is a finding, not an omission.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticIdentityHelper#findTableNameShadowConflict` · `SlValidationService#collectTableNameShadowIssues`
- **Tests**: `CascadeResolvesColumnPhysicalFirstTest` · `SemanticRewriteColumnAxisTest` · `SemanticRewritePhysicalNameTest` · `SlValidationInactiveReferenceTest`
<!-- /generated -->

## 2. Graph Structure

```
Universe                             ← bundle of sources (ADR 0087)
└── version                          ← snapshot unit; what is deployed and rolled back
    ├── semantic table               ← one DB table/view
    │   ├── semantic column          ← one DB column (INCLUDED / EXCLUDED / DEPRECATED)
    │   └── physical column metadata ← introspection cache
    ├── expression                   ← SQL snippet library
    └── join                         ← recommended join between semantic tables
```

| Concept | Belongs to | Cardinality | Role |
|---|---|---|---|
| version | Universe | 1 : N | graph snapshot; records deploy time and deployer |
| semantic table | version | 1 : N; deleted with its version | a DB table/view; which source is its source coordinate |
| semantic column | semantic table | 1 : N; deleted with its semantic table | a DB column; visibility is its curation category |
| expression | version | 1 : N | SQL snippet, independent of semantic tables |
| join | version | 1 : N | recommended join pattern |
| physical column metadata | semantic table | 1 : N | introspection cache |

### Source coordinate — which source's physical table a semantic table points at

#### SL-I6 · A semantic table's physical table is (source, database, schema, table)
- **Applies to**: identifying the physical table behind a semantic table
- **Rule**:
  - a version belongs to a Universe that bundles several sources, so database/schema/table alone do not locate
    a table. The semantic table's source coordinate does, and its value is the Universe's binding, not the DB
    Source, so a semantic table pointing at a source its Universe does not bind cannot arise
  - the coordinate qualifies the physical namespace and is not an anchor: a semantic table's anchor is its version
    (deletion follows the version), and a change of coordinate is not a version diff
  - four values identify the table. A same-named table in another schema of the same source is another semantic
    table. An empty database or schema means the source's default, so empty and the spelled-out default are the
    same table; names are case-insensitive. One physical table has one semantic table, and the application owns
    that uniqueness
  - version diff pairs semantic tables by these four, except that when exactly one semantic table on each side has
    the same source and table, it is one semantic table modified even if the schema differs
  - a physical name without a schema that is the table of several semantic tables resolves to none of them
    (cascade, reference counts, search scope). Semantic names, unique per version, always resolve. At run time: AS-I19
- **Why**: identifying by three values lets an import from another schema mix its columns into an existing semantic
  table and demote the columns only that semantic table had to "not in DB", taking the expressions and joins on them
  along. The equivalence above is no column-tuple `UNIQUE`, and composite uniques over NULLs judge differently per DBMS.
  Diffing a schema-only edit as delete + add would make merge remove the expressions and joins on that semantic table.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#rejectIfPhysicalTableTaken` · `SemanticTablePhysicalTables` · `SlVersionDiffService`
- **Tests**: `ImportReadsOnlyTheTablesCatalogTest` · `OutsideSemanticSchemaRefusalTest` · `SameSourceOtherSchemaDiffTest` · `SemanticTablePhysicalTableUniquenessTest` · `SlImportOtherSchemaTest`
<!-- /generated -->

#### SL-I7 · Every write derives the source coordinate from the version
- **Applies to**: every write path that sets a semantic table's source coordinate
- **Rule**: a semantic table reaches its Universe two ways, `semantic table → version → Universe` and
  `semantic table → binding → Universe`, and the DB does not enforce that they agree. So every writer derives the
  coordinate from the version:

| Write path | Derivation |
|---|---|
| semantic table creation | version → Universe → its only DB binding (SL-I8 when there are several) |
| import-from-db | version → Universe → the binding of (Universe, chosen DB Source); a DB Source the Universe does not bind is refused |
| a branch diff's ADDED, applied | version → Universe → the binding the diff entry carries; a binding the Universe does not hold is refused |

  A fourth write path follows the same rule. Screens and requests name a source by its **physical connection**
  (the DB Source), and the server maps it through the version's Universe to the binding; a binding id is never
  taken from the request.
- **Why**: if the two paths disagree, queries silently go to another DB (wrong results, no error). Taking the
  binding id from the caller drops the derivation, and neither a DB constraint nor a type would catch it. The
  physical connection is used because the value the table list was read from must be the value stored as the
  coordinate; otherwise one source is read and another's coordinate stored, silently.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#resolveSourceCoordinate` · `SlImportService#resolveSourceCoordinate` · `SlPayloadSourceResolver#resolve` · `SlVersionDiffApplyService#applyTableDiff`
- **Tests**: `MultiSourceTableDiffIdentityTest` · `TableSourceDesignationTest`
<!-- /generated -->

#### SL-I8 · In a multi-source Universe, a semantic table not made from a physical table needs a named source
- **When**: a semantic table is created that does not come from a physical table
- **If all**:
  - the Universe binds two or more sources
  - the request names no source
- **Then**: refuse the creation
- **Otherwise**: derive the coordinate (SL-I7)
- **Why**: nothing exists there to derive from. Picking any source would surface only when queries come back empty.

---

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#resolveSourceCoordinate` · `UniverseService#findSoleDbBindingIdForUniverse`
- **Tests**: `TableSourceDesignationTest`
<!-- /generated -->

## 3. ColumnVisibility — DDL curation category

The three values and what each exposes are in the States table.

#### SL-I9 · Visibility is a path, not a role
- **Applies to**: the visibility axis
- **Rule**:
  - the axis says by which door a semantic column reaches the agent. So a value like DEPRECATED, where the kind
    comes first and non-exposure follows, lives here, apart from a role axis (metric/dimension, flipping per
    question), which ADR 0105 forbids. A proposal to put a role or aggregation type back on semantic columns must
    first rebut ADR 0105 §3(2). How the earlier values went: ADR 0001 §5/§9 and ADR 0105
  - saving context (hiding PK/FK and internal counters) belongs to EXCLUDED, set explicitly by the operator in
    the admin UI
  - EXCLUDED and DEPRECATED keep a column out of what the agent reads and, while the Version refuses (SL-I69), out of
    what any statement may reference. Hiding is a fence at execution, not only an absence from the prompt
  - a prose column that a Document Query reads is no value of this axis. Documents are defined by a Document
    Query, not a semantic column, and that statement references no semantic column (DOC-I1). Hiding a prose
    column from the query surface is EXCLUDED's job, as for any column, since the hiding behaves the same (not
    exposed, derived definitions cleaned up) (DOC-I2)
- **Why**: a path axis keeps roles, which depend on the question, off the catalog (ADR 0105).

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnVisibility` · `SemanticColumn`
- **Tests**: none
<!-- /generated -->

#### SL-I10 · Import never classifies
- **Applies to**: the columns import-from-db brings in
- **Rule**: every new column enters INCLUDED, and the operator moves noise columns to EXCLUDED in the admin UI.
  No rule classifies by type (such as `integer`/`number` as internal).
- **Why**: the grounds are in ADR 0001.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlImportService#addNewColumnsOnly` · `SlImportService#importFromDb`
- **Tests**: `SlImportServiceTest`
<!-- /generated -->

#### SL-I11 · Only import-from-db deprecates a drifted semantic column
- **When**: import-from-db runs (`POST /api/semantic-layer/import`)
- **If all**:
  - the semantic column is in the Semantic Layer but its physical column is no longer in the DB
- **Then**: deprecate the semantic column, keeping its row and the operator's metadata such as its description, and
  cascade-delete its dependents (SL-I41); the preview shows the candidates and dependent counts before confirmation
- **Otherwise**: keep the semantic column
- **Also**: drift is detected in two places: import-from-db, and Drift Watch where a Universe turned it on (SL-I67). Only
  import deprecates; Drift Watch flags (SL-I68). There is no synchronous cleanup. The operator reviews the DEPRECATED list
  and decides physical deletion (SL-I47).
- **Why**: synchronous cleanup is risky (the operator may miss an external change), and an automatic trigger such
  as cron can change state unintentionally. Running import-from-db is the operator's explicit intent to sync with
  the DB. Marking instead of deleting keeps the metadata the operator built from being lost silently; deleting
  dependents removes references to a column that is gone, so the two do not conflict. A scheduled read that only
  flags changes no state, so it does not reopen that risk (ADR [techch](../adr/techch-drift-watch-flags-source-db-drift-on-a-schedule-a-universe-turns-on.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `DriftWatchService` · `SlCascadeService#executeInactiveCascade` · `SlImportService#deprecateMissingColumns` · `SlImportService#previewImport`
- **Tests**: `SlImportServiceTest`
<!-- /generated -->

### Outside the semantic schema — refused at execution

#### SL-I69 · A statement that references anything outside the semantic schema is refused unless its Version allows it
- **When**: a statement runs on any path but the DB browser's (the query agent's and the operator tools' `ExecuteSql`, a Report's or
  Saved SQL's re-run, Gold SQL execution), after the rewrite (SL-I2) and before encryption wrapping (SL-I13) and
  access shaping; each table and column reference is judged, and one refused reference refuses the statement
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | a dialect pseudo-column or niladic constant (`ROWNUM`, `LEVEL`, `ROWID`, `CURRENT_DATE`, `SYSDATE`, …), as the parser reads it | no: it is no column reference |
| 2 | a name the statement defines (CTE, derived table, select alias), a federation load name, or a catalog that is not the Semantic Layer (attachments and the like) | no |
| 3 | a table no semantic table points at | yes, while the Version refuses |
| 4 | a column bound to one table that is not an INCLUDED semantic column of it: EXCLUDED, DEPRECATED or never imported | yes, while the Version refuses |
| 5 | an unqualified column found among the INCLUDED semantic columns of none of its block's sources | yes, while the Version refuses |
| 6 | an unqualified column found among those of two or more of its block's sources | no: the DB judges the ambiguity |
| 7 | a relationship path (SOQL `Account.Owner.Name`) with a hop whose lookup field is not an INCLUDED semantic column of the object it leaves, whose related object no semantic table points at, or that cannot be followed at all; **or** whose last field is not an INCLUDED semantic column of the object it ends on | yes, while the Version refuses |
| 8 | the object metadata a relationship path needs cannot be read | yes, while the Version refuses: it cannot be judged |
| 9 | a select item that reads fields by scope, not by name (SOQL `FIELDS(ALL)`) | yes, while the Version refuses: it names no column to judge |
| 10 | otherwise | no |

- **Also**:
  - `SELECT *` and `t.*` are rewritten to the physical columns of the INCLUDED semantic columns, with no `AS`, so their
    headers are the physical column names (SL-I3)
  - a `t.*` of a semantic table that is not itself a select item (`row_to_json(t.*)`) is refused as a column outside the
    semantic schema: it reads every physical column, and spelling it out would change the call's arguments. `COUNT(t.*)`
    only counts rows and passes; so does a table whose column permissions already narrow it to its semantic columns
  - a `*` on the alias of a parenthesized join or a PIVOT (`j.*`) is refused the same way, a select item included, when a
    semantic table under the alias is not so narrowed: the alias gives that table's physical columns under one name, and
    spelling them out would make a column both sides have ambiguous, or name one the PIVOT no longer gives
  - the refusal repeats the reference as written and says only that it is not in the semantic schema. An EXCLUDED
    column and a typo get the same words. It is a grade of its own, apart from a column-permission refusal (AS-I14)
  - the value is per Version and moves like UNI-I9's settings. The product default is refuse, and a Version with no
    value refuses, existing deployments included. It changes on a confirmation card or the Settings screen
    (UX-A13), each confirming before switching to allow; the agent never changes it itself and no external API does
  - under allow, such a column goes out as the DB gives it, except that Masking and encryption key names an EXCLUDED
    or DEPRECATED semantic column kept from when it was INCLUDED still apply (SL-I13 row 2). Column permissions and
    table denial apply under either value
  - Gold SQL that uses a column outside the semantic schema fails under refuse like any other statement
  - a relationship path starts at the name FROM sets (alias or object name) when it begins with one, else at its
    block's FROM object, and is judged at any depth and in any clause, semi-join subqueries included. A hop is followed
    through the source's own object metadata (the lookup field and the objects it points at), not through a Semantic
    Layer join, which is a hint for the agent and need not exist; a polymorphic hop needs every object it points at
    to qualify
- **Why**: while the agent did not know physical names, the only thing keeping a hidden column out of answers was
  that ignorance: the manifest did not carry it, so nothing stopped it at run time, unmasked and with a PROXY condition
  in plaintext. Showing physical names (SL-I3) ends that accident, so the fence is explicit and stands before wrapping
  and shaping, which act only on what the manifest carries. One wording for hidden and misspelt keeps the refusal
  from being a probe for hidden columns. The parser decides what is a column, so the check keeps no list of
  exceptions that would drift from the grammar. The value is a setting for customers whose Gold, Reports or Saved SQL
  rely on columns never imported, and only a person lowers it, on a card or the screen: an agent must not be able to
  switch off what fences it. The DB browser is a look at the physical DB itself, where the semantic schema has no say.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSchemaGuard` · `SemanticSchemaRefusal` · `SemanticSqlGateway#relationshipsOf`
- **Tests**: `BigQueryDateUnitOutsideSemanticSchemaTest` · `CteNameOutsideItsScopeTest` · `NestedFieldOutsideSemanticSchemaTest` · `OutsideSemanticSchemaRefusalTest` · `SoqlPathOutsideSemanticSchemaTest` · `StoredStatementAccessGradeTest` · `VersionSettingsOnVersionAxisTest`
<!-- /generated -->

### 3.1 Encrypted column names — Encryption Key Name / Decryption Key Name

Where the canonical DB keeps some columns encrypted, the semantic column records it. **Neither the keys nor
the encryption logic are quvi-data's**: the gateway (PROXY) holds them, and quvi-data only marks "this position holds a value to
encrypt under this name / decrypt this column under this name". Wire contract: `proxy.md` §4.5 (PX-IENC1–4).

| Name | Direction | Meaning |
|---|---|---|
| Encryption Key Name (`encKey`) | input (condition) | the name the gateway encrypts the value under when the column is used in a query condition; absent means a plaintext column |
| Decryption Key Name (`decKey`) | output (result) | the name the gateway decrypts under when the column appears in a result; absent means no decryption |

#### SL-I12 · Key names are free text, and neither is derived from the other
- **Applies to**: a semantic column's two key names
- **Rule**:
  - each is free text per column. Its grammar and list are the gateway's and differ per customer (`table.column`
    such as `order.acno`, or a short alias). quvi-data does not validate the format and carries it as written (up to
    200 characters). They sit on each semantic table's semantic column, since the same column name in another
    table may take another name
  - they do not reference each other, and all three combinations exist: both (`account.enc_acct_no`, used in
    conditions and shown); Encryption only (`member.enc_rrn`, for conditions only, never shown); Decryption only
    (`log.enc_payload`, output only; using it in a condition is refused, PX-IENC3)
  - quvi-data never copies one into the other
- **Why**: some customers do use equal names, but that is their convention. Following automatically would
  release a condition-only column onto the screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `EncWrapper` · `SemanticColumn#updatePolicyKeys`
- **Tests**: `EncWrapperTest` · `SlColumnPolicyKeyMergeTest`
<!-- /generated -->

#### SL-I13 · When quvi-data asks the gateway to wrap
- **Applies to**: a semantic column with a key name, in SQL that runs
- **Evaluation**: first matching row, top to bottom

| # | Condition | wrap |
|---|---|---|
| 1 | the DB Source the semantic table points at (a Universe may hold several) is not a PROXY connection | no. Setting the key names and previewing are not available; values already stored (by JSON import, or before the connection type changed) are kept, with a warning |
| 2 | the semantic column is EXCLUDED or DEPRECATED | yes, under the names it kept from when it was INCLUDED. Only a statement SL-I69 allows reaches this point |
| 3 | otherwise | yes, under the stored names |

- **Why**: the names mean something only to a gateway. A save that edits another field must not silently clear a
  name. Row 2: hiding a column must not turn its condition into plaintext once the Version lets a statement name it;
  the catalog of names carries inactive semantic columns for that reason.

<!-- generated: spec-links — do not edit -->
- **Code**: `EncWrapper#wrap` · `SemanticSqlGateway#encWrap` · `SlVersionSerializer`
- **Tests**: `EncKeysComeFromTheStatementSourceTest` · `KeyNamesAreSetOnlyOnAGatewaySourceTest` · `SemanticSqlPipelineOrderTest`
<!-- /generated -->

#### SL-C1 · The Encryption preview shows what the gateway would receive
- **Applies to**: the Encryption preview of a semantic table
- **Rule**: on the same sample as the Access Rule test (the top 20 Gold entries referencing the semantic table,
  or SQL typed in), it shows, under the **stored** names, the wrapped SQL, refusal reasons and the gateway request JSON
  (`sql` + `params`). It only wraps: nothing runs, no access shaping applies, and unsaved form values are not used.
- **Why**: the operator sees the effect of what is stored without touching data.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticAccessRuleService#goldTargets` · `SemanticEncPreviewService#preview`
- **Tests**: `EncPreviewWrapsWhatTheGatewayReceivesTest`
<!-- /generated -->

### 3.2 Masking · Masking Format

| Name | Meaning |
|---|---|
| Masking | not hidden (default) · `Hide from users` (general users only, on screens) · `Hide on screens` (every person, on screens only) · `Hide from everyone` (every person, remaining records included). Two settings: who, and how far |
| Masking Format | the shape left when hidden: a listed method (`FULL` (default, all `***`) · `HEAD_TAIL` · `LAST4` · `NAME` · `ACNO` · `CARD` · `PHONE`), or a rule written **by position** or **by regex**. Separator handling (left out of the count / removed / counted) is chosen apart |
| API masking policy name | a policy name (free text). quvi-data does not interpret it; it is carried as `mask`·`maskPolicy` in result column metadata, and the column is masked by quvi-data's Masking like any other (DM-I8). Independent of Masking |
| Preview samples | examples run through the rule (description, value, expected). Not used to decide masking. Exported, so they hold values of the same shape, not real customer values |

#### SL-I14 · Masking asks quvi-data, not the gateway
- **Applies to**: a semantic column's Masking and Masking Format (who the value is hidden from)
- **Rule**: Masking is like Encryption but asks a different party: Encryption asks the gateway to encrypt and
  decrypt, Masking asks quvi-data itself to hide. So it does not depend on PROXY and works on every connection type.
  The agent sees the original under every option; what is hidden where, and why this is not access control, is
  owned by `display_masking.md`. Both fields are on the semantic axis (SL-I56).
- **Why**: the party asked decides what the setting depends on.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticColumn#updateMasking` · `SensitiveMasker` · `SlVersionSerializer`
- **Tests**: none
<!-- /generated -->

#### SL-I15 · Hide from everyone needs the deployment's at-rest key
- **When**: a change raises a semantic column's Masking to `Hide from everyone`
- **If all**:
  - the deployment has no at-rest key
- **Then**: refuse it: the option is not offered and the operator is told why, an edit save is refused, and JSON
  import skips that one field with a warning
- **Otherwise**: the change applies. Lowering Masking is always allowed
- **Why**: that option at-rest-encrypts the remaining records; `Hide from users` leaves records alone and needs no
  key. The lock rests on the deployment's key, not on the connection type as Encryption's does (DM-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#updateColumn` · `SlExportImportService` · `StoredValueCipher`
- **Tests**: `MaskingNeedsAtRestKeyTest`
<!-- /generated -->

### Additivity — along which axes the value may be summed

#### SL-I16 · Additivity says whether a sum holds, never how a semantic column is used
- **Applies to**: a semantic column's additivity, an axis separate from visibility
- **Rule**:
  - values: additive along every axis / not along time / along no axis / **undeclared**. A balance, inventory or
    headcount adds across accounts or departments but not over time (February's balance already contains
    January). Ratios (share, growth rate, margin) add along no axis: three projects' margins do not sum to the
    company's
  - undeclared is the default, and import does not fill it. Readers treat undeclared as "cannot judge", not
    "additive" (SE-I78). Codes, names and dates, where summing means nothing, normally stay undeclared
  - it is not a role: it does not say what a semantic column is for in a query, only whether a sum would hold.
    The value is the same wherever `sales_amount` stands (condition, grouping, selection), no question goes unanswered
    because of it, and the query path has no consumer of it. The boundary with the closed role pre-classification:
    ADR [0151](../adr/0151-additivity-is-a-property-of-the-value.md)
  - which axis is "time" is not recorded per semantic column
  - operators and the admin agent author it through the same edit path
- **Why**: undeclared leaning to "cannot judge" keeps behaviour safe when nobody authors anything. Axis-dependent
  additivity is practically always time, so authoring the axis would add cost for nearly always the same answer.
  The agent already holds a stronger edit on the same catalog: taking a semantic column off the query surface.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnAdditivity` · `ColumnAdditivityLookup` · `ColumnEditHandler` · `SlVersionSerializer`
- **Tests**: `ColumnAdditivityLookupTest` · `SlColumnAdditivityRoundTripTest` · `SlVersionSerializerTest`
<!-- /generated -->

### Notation — several ways of writing one value

#### SL-I17 · A Notation pattern has a separator and starts and ends with `#`
- **When**: a semantic column's Notation is saved
- **If any**:
  - a pattern has no separator
  - a pattern does not start with `#`
  - a pattern does not end with `#`
- **Then**: refuse the save
- **Otherwise**: store it
- **Also**: Notation lists how one value is written with or without separators: `#` is one character of the
  value, and `-`, `/`, `.` and space are separator positions (year-month `####-##`, account number
  `###-####-#######`). Layouts that differ are listed with commas (`###-####-#######, ###-######-#####`).
- **Why**: a pattern without a separator has nothing to change, and a separator at an end cannot be aligned with
  the value's characters.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnNotation#parse` · `SemanticColumn#updateNotation`
- **Tests**: `ColumnNotationTest`
<!-- /generated -->

#### SL-I18 · Only result comparison reads Notation
- **Applies to**: a semantic column's Notation
- **Rule**: undeclared is the default and import does not fill it; values from an undeclared semantic column that
  are written differently stay different values (SE-I76), and what comparison treats as equal is owned by
  `sql_eval.md`. The query path (prompt, schema catalog, SQL assembly) never reads it. It is authored as in SL-I16.
- **Why**: if a declaration tuned to pass evaluation also changed the agent's SQL, the evaluation setting would move
  what it measures. Telling the agent how a column is written is the description's job.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnNotationLookup` · `DeclaredNotation` · `SlVersionSerializer`
- **Tests**: none
<!-- /generated -->

### Display Type — result display type

A semantic column's `type` is physical (canonical: the target DB, SL-I56). Customer DBs sometimes store dates and
times as `VARCHAR` (`20260107`, `093000`). A result column's display type is what consumers choose number, date and time
formatting by, so a physical type passed through keeps such a column text forever. Display Type records "show this
column as this type in results".

#### SL-IDT1 · Display Type replaces the physical type in results and changes nothing else
- **When**: the Semantic Layer step of result-label resolution (the "type the SL settled") sets a result
  column's type
- **If all**:
  - the semantic column, chosen per SL-IDT2, has a Display Type
  - the result column has no display type fixed already (a code-mapped column is fixed to `varchar`)
- **Then**: display the Display Type
- **Otherwise**: display the fixed type, or else the physical `type`
- **Also**: `type` itself never changes by editing, and import-from-db and schema
  sync neither read nor write Display Type.
- **Why**: consumers format by the display type, while the physical type stays the target DB's.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#updateColumn` · `SemanticService#findLabelMapsByVersionId`
- **Tests**: none
<!-- /generated -->

#### SL-IDT2 · When the owning table is unknown, only an agreed value is used
- **Applies to**: choosing the Display Type of a result column
- **Evaluation**: first matching row, top to bottom

| # | Condition | display |
|---|---|---|
| 1 | the result column's owning table is known | that table's semantic column's value |
| 2 | the owning table is unknown (an unqualified column in a JOIN, `SELECT *` on a real table) and every active semantic column with that column name has the same Display Type | that Display Type |
| 3 | otherwise | the physical `type` (any value differs, unspecified included) |

- **Why**: the name lookup picks one semantic column by rank. Putting the winner's date setting on another table's
  column sends values out as dates that are not dates.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticService#findLabelMapsByVersionId`
- **Tests**: none
<!-- /generated -->

#### SL-IDT3 · Display Type is a closed vocabulary
- **When**: a Display Type is saved by edit or by JSON import
- **If all**:
  - the value is neither unspecified nor one of `integer|number|varchar|date|datetime|time|boolean`
- **Then**: refuse it
- **Otherwise**: store it
- **Why**: it is the same vocabulary as the LABEL node's response enum.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnDisplayType#parse` · `SemanticColumn#updateDisplayType`
- **Tests**: `SlColumnDisplayTypeTest`
<!-- /generated -->

#### SL-I19 · The query path never reads Display Type
- **Applies to**: prompt, schema catalog, SQL assembly
- **Rule**: they get the physical `type`. Display Type is unspecified by default, import-from-db does not fill it,
  and it is authored by editing, by JSON import and by the operator tools. It is on the semantic axis (SL-I56); a value
  set on a Branch reaches main only by merge.
- **Why**: an agent that took a `VARCHAR` column for a date would apply date functions to a text column.

---

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticColumn#updateDisplayType` · `SlImportService` · `SlVersionSerializer`
- **Tests**: `SlColumnDisplayTypeTest`
<!-- /generated -->

## 4. Expression — SQL snippet library

#### SL-I20 · An `expr` is any SQL fragment, opaque to quvi-data
- **Applies to**: an expression's `expr`
- **Rule**:
  - an expression is a curated library entry of SQL patterns the agent often uses, exposed in the prompt context as
    reference material; the agent inlines its `expr` or adapts the pattern
  - `expr` has no limit on expressiveness: a scalar (`SUM(amount)`), a table fragment
    (`(SELECT id FROM blocked_users)`), a WHERE piece (`status = '01' AND deleted_at IS NULL`), subqueries, complex
    JOINs, window functions, UNION ALL, pieces of a CTE, CASE WHEN, combinations (when it was scalar-only: ADR 0001).
    No identifier format is enforced; which names a body uses is the decide cell in SL-C2
  - it is raw text, opaque to the system: quvi-data does not interpret it beyond *optional* consistency checks such as
    AST validation (SL-I22)
  - that the parser reads an `expr` does not mean the target DB runs it. The parser reads the grammar we ported and
    knows nothing of vendor or version support, so an `expr` that passes may be refused by the deployed DBMS.
    NULL-safe comparison (`IS [NOT] DISTINCT FROM`) is the typical case, absent from older Oracle and MySQL; where
    portability matters, write the equivalent `col IS NULL OR col <> 'X'`
- **Why**: users curate patterns in advance so the LLM does not reinvent them every time.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionExprAnalyzer` · `SlExprWrapper` · `SlValidationService#validateExpressionExpr`
- **Tests**: `ExpressionExprAnalyzerAnalysisTest`
<!-- /generated -->

#### SL-I21 · Expressions and Joins are identified by name
- **Applies to**: an expression (fields `name`, `expr`) and a join (§5); the namespace also a Semantic Context Skill's
  name (ACC-I24)
- **Rule**:
  - the name is the identity: unique within a version (a `(version_id, name)` unique constraint blocks a second row
    at save), and edit, delete, diff and export find the item by name. Expressions, Joins and Semantic Context Skills
    share one namespace: a name one of them holds cannot be given to another
  - none of them can equal a table name (semantic or physical, case-insensitive); an expression or join name cannot
    contain a dot, brackets or a line break
  - two items with the same SQL but different names are different items. `expr`, comments included, is a value, so
    a comment-only edit shows in diff and merge as a modification of the same item
  - the description is no field but the `/* */` comments inside `expr`: meaning, code values, when to use, pitfalls,
    next to the SQL. `[[Table.column]]` and `[[name]]` in them are citations (§5.5). An expression may cite another
    by `[[other_name]]`; the agent still inlines bodies, so this is a reference in the description, not SQL
    expansion, and it breaks or follows when the target vanishes or is renamed (§5.5, §7)
  - only `/* */` comments count: an expression whose `expr` has `--` outside string literals and `/* */` is refused
    at save
  - `expr` is long text in the text store (`EXPRESSION`·`JOIN` / `expr`), since comments can take it past 4000
    characters; every read and save of the item carries it
- **Also**: the namespace holds wherever a name arrives — save and rename on either side, a Skill becoming Semantic
  Context (its loading nodes gain `SQL_AGENT`), a table created or renamed, JSON import, and merge, rebase and restore.
  Import skips the item with a warning, like a refused `expr`. Merge, rebase and restore check after the whole diff is
  applied and stop on a clash, naming it; import does not count a join the same file deletes. So a name freed in the
  same change (a join deleted, an expression of its name added) is no clash. Names that overlapped before Skills
  joined the namespace stay; the citation lookup order (SL-I32) decides what they point at
- **Why**: the name rules keep `[[name]]` from mixing with `[[Table.column]]`, and the shared namespace keeps one
  `[[name]]` from meaning two things — a Skill is a citation target too, and a reader who sees the name cannot tell
  which one a lookup order picked. A `--` comment would erase the conditions after it once `expr` is appended to
  other SQL, and is not read as description.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExprComments#hasLineComment` · `SemanticExpression` · `SemanticLayerService#assertNameFree` · `SemanticNameRules` · `SemanticNamespace` · `SlVersionDiffApplyService#rejectSharedNames`
- **Tests**: `SemanticNameRulesTest` · `SemanticNamespaceTest` · `SlImportServiceTest` · `SlValidationLineCommentRejectionTest` · `TableNameTakenByItemRejectionTest` · `TableNameTakenOnMergeTest`
<!-- /generated -->

#### SL-I22 · Save-time catalog cross-check of `expr`
- **Applies to**: each reference in an expression's or a join's `expr` when it is created or edited. The SQL
  analyzer analyzes the fragment (a join wrapped as `SELECT 1 FROM <dummy> <expr>`) and its
  `references.columns`/`references.tables` are checked against the catalog (ADR 0001 §6)
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | the reference is unqualified | no |
| 2 | its qualifier is not a table the fragment brings in and resolves to no catalog semantic table (taken as a correlated alias of the consuming query) | no |
| 3 | it refers to a semantic table not in the catalog (`*_TABLE_NOT_FOUND`) | yes |
| 4 | the semantic table has no semantic columns at all | decide: no, for joins only / no, for joins and expressions |
| 5 | the semantic table has no such column (`*_COLUMN_NOT_FOUND`) | yes |
| 6 | otherwise | no (an inactive column only warns, SL-I65) |

- **Why**: a wrong join or expression in the prompt teaches the agent stale SQL. Where there are no grounds to
  judge, nothing is refused: without semantic columns, a missing column and a column not loaded yet look the same.

<!-- generated: spec-links — do not edit -->
- **Code**: `JoinExprAnalyzer` · `SlValidationService#collectReferenceIssues` · `SlValidationService#validateJoinExpr` · `SqlReferences`
- **Tests**: `SlValidationMissingColumnRejectionTest`
<!-- /generated -->

#### SL-I23 · Only an operator makes an expression referenceable
- **Applies to**: the referenceable mark
- **Rule**: an operator turns it on; nothing sets it automatically. It lives on the Version axis (fork, diff, merge,
  revert, export/import carry it, §6), stored as a column of the expression row. Called instead of copied, a long
  condition or list enters exactly as registered, and the same expression in SELECT and GROUP BY becomes the same text in both (ADR
  [ow6zax](../adr/ow6zax-referenceable-expressions-are-called-by-name-and-expanded-before-execution.md)).
- **Why**: an "example to adapt to the question" also looks like a condition, and called verbatim the example would
  become the answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticExpression#VERSIONED_FIELDS` · `SemanticExpression#referenceableText` · `SlExportImportService`
- **Tests**: `ExpressionCallRulesTest`
<!-- /generated -->

#### SL-I24 · A body's shape decides whether it can be referenceable and where it is called
- **Applies to**: a referenceable expression's body and each call to it. Every column in the body carries its table
  name (except names a subquery inside the body sets up)
- **Evaluation**: first matching row, top to bottom

| # | Condition | expand |
|---|---|---|
| 1 | a list: literals joined by commas, all strings or all numbers, no duplicates | only as the sole item of `IN ( … )` |
| 2 | a condition: one predicate | only in a condition position of WHERE, HAVING, JOIN ON or CASE WHEN, inside AND, OR, NOT and parentheses included |
| 3 | a value: one SELECT item | only outside condition positions |
| 4 | otherwise | never: a JOIN clause, a CTE piece, a complete SELECT or an aliased item cannot be made referenceable |

- **Why**: putting the caller's alias in place of the body's qualifiers needs to know which table each column
  belongs to.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionCalls#bindingProblem` · `ExpressionCalls#classify` · `ExpressionCalls#placementProblem`
- **Tests**: `ExpressionCallRulesTest` · `SemanticRewriteTest`
<!-- /generated -->

#### SL-I25 · How a call expands
- **When**: SQL is prepared for execution: the agent's SQL, another expression's body, or a person's Gold SQL
- **Rule**:
  - a call is the unqualified `EXPRESSION` function with one quoted name; the name is case-folded. Names are unique
    only case-sensitively (SL-I21), so a folded name can match two or more expressions; that call does not expand
    (SL-I26). A schema-qualified call (`FIN.EXPRESSION(…)`) is the customer DB's own function of that name and is left alone;
    it is the only way to call that real function. Text inside string literals and comments is no call
  - expansion is the first step of name resolution: the expanded SQL is read again and goes through SL-I2
  - values and conditions go in wrapped in parentheses. The parentheses change no meaning, so everything that reads
    the expanded SQL looks through them: the result column's source (CM-I7) and the column of a comparison site
    (`code_mapping.md` «site») are the same as with the body written in directly
  - the body's table qualifiers become the name of that table visible at the call site (its alias, if it has one),
    searched from the nearest SELECT outward
  - inner calls expand too, up to 3 levels (the calling SQL's call is level 1)
- **Why**: without parentheses the body's OR binds with the caller's AND and silently changes the result.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionCalls#isCall` · `ExpressionExpansion` · `SemanticRewrite#apply`
- **Tests**: `SemanticRewriteTest`
<!-- /generated -->

#### SL-I26 · A call that cannot be expanded exactly refuses the whole statement
- **When**: a call is expanded (SL-I25)
- **If any**:
  - no expression has that name
  - two or more expressions have that name once case-folded
  - the expression is not referenceable
  - the position does not fit its shape (SL-I24)
  - a table of the body is not in the calling SQL's FROM or JOIN, or is there more than once in one scope
  - the calls form a cycle
  - the calls go deeper than 3 levels
- **Then**: refuse the statement without executing it; the reason returns as `ExecuteSql`'s `rejected.error`
  (`expression_*`) with a sentence saying what to fix
- **Otherwise**: expand
- **Why**: a guessed expansion reads other rows, with no error.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionExpansion` · `ExpressionRejection`
- **Tests**: `SemanticRewriteTest`
<!-- /generated -->

#### SL-I27 · The save gate for calls
- **When**: an expression is saved, judged on the state after this save
- **If any**:
  - it is turned on and its shape or table names fail SL-I24
  - something its body calls is not in this version, is two or more expressions once case-folded, or is not
    referenceable
  - the calls form a cycle or go deeper than 3 levels
  - another expression calls it, and the save turns it off **or** changes its shape
  - the save brings in a name (create or rename) that folds onto another expression's name, and another expression
    calls that folded name
- **Then**: refuse the save; in the last two cases the refusal names the calling expression
- **Otherwise**: the save goes through
- **Also**: a join body does not call: it is a clause appended after FROM, so the shape at a call position cannot be
  judged there.
- **Why**: turning off or reshaping a called expression would stop the calling SQL from running.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionCallGraph` · `SlValidationService#rejectExpressionCall` · `SlValidationService#validateExpressionCalls`
- **Tests**: `ExpressionCallRulesTest`
<!-- /generated -->

#### SL-I28 · Stored statements carry no calls
- **When**: a statement is stored
- **Rule**: what is stored is the expanded statement (ADR 0123), so execution text, traces and reports contain no
  calls. A person's Gold SQL has its calls expanded at save with the definitions current then (no name rewrite);
  if they cannot be expanded, the save is refused.
- **Why**: a stored statement then keeps the meaning it had when it was written or ran (ADR 0123).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCasePortabilityService#expandCalls` · `GoldCallExpander#expand` · `SemanticRewrite#expandOnly` · `SqlAnalysisService#expandExpressionCalls`
- **Tests**: `GoldSqlCallsAreExpandedAtSaveTest` · `GoldSqlCallsAreExpandedPerSourceTest`
<!-- /generated -->

#### SL-I29 · Renaming an expression or join rewrites what names it
- **When**: an expression's or join's name changes
- **Then**: rewrite the `[[old]]` citations to the new name in table and column descriptions, other expressions' and
  joins' comments, and Universe-owned custom context bodies; for an expression, also rewrite `EXPRESSION('old')` in
  other expression bodies (that argument only, on the AST)
- **Otherwise**: —
- **Also**: text outside citations, comments and the rest of each body stay as they are. When another expression's
  name folds onto the old name and stays, only calls written exactly as the old name are rewritten; the others now
  fold onto that one alone.
- **Why**: citations exist so that a rename can fix them (§5.5).

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionCallGraph#renameCalls` · `SlCascadeService#renameExpressionCalls` · `SlCascadeService#renameNameCitations`
- **Tests**: `ExpressionCallRulesTest`
<!-- /generated -->

#### SL-C2 · One reference extraction serves every reader of SQL references
- **Applies to**: finding which columns and expressions an SQL fragment references, and how
- **Rule**:
  - a module of its own does it: static analysis on the AST by quvi-data's SQL analyzer, independent of any expression
    syntax. Input: a raw SQL fragment; output: the referenced tables and columns. An expression's `expr`, a join's
    `expr` and the agent's final SQL all go through the same module
  - its readers: expression validation (do referenced columns exist as active semantic columns), cascade impact
    (the expressions referencing a column that goes DEPRECATED or EXCLUDED, at once, §7), recognizing result
    columns in Code Mapping's reverse step (CM-I7), and SQL audit, trace and agent SQL consistency checks
  - identifiers: a semantic column's `column` is the identifier that appears in SQL, and `expr` references columns
    directly; a semantic column's `name` is decide: a human-readable label never parsed as an identifier anywhere,
    its uniqueness within a semantic table only a convenience against duplicates / a semantic identifier that the
    agent and `expr` bodies write, rewritten by SL-I2 before execution and by SL-I38 on rename
  - an unqualified name is a select alias, and no reference, only where a clause can call its own block's projection
    alias (GROUP BY, ORDER BY, HAVING, QUALIFY). Anywhere else it is a column reference even when an alias of that
    block has the same name: `SUM(amt) AS amt` references `amt`
- **Why**: one analysis, reused, keeps every reader agreeing on what a fragment references. An alias named like its
  input would otherwise hide that input from every reader, and nothing would show: the lists only get shorter.

---

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticIdentityHelper#columnMatches` · `SqlAnalyzer` · `SqlReferences`
- **Tests**: `ExpressionExprAnalyzerAnalysisTest` · `SqlReferencesTest`
<!-- /generated -->

#### SL-C17 · Expression and join edits: scope and identity
- **Applies to**: the agent's expression and join add, edit and delete
- **Rule**:
  - add is free; edit reaches `name` and `expr` only, and on an expression also its referenceable mark (SL-I23). The
    target is named by `name`, the changed values are given as the new name, new expr and new mark (one left out stays
    as it is), and a description is not a field but a `/* */` comment inside `expr`
  - identity is `name`, case included (the way a `[[name]]` citation points). Whitespace-drift matching and
    `AMBIGUOUS_MATCH` do not apply to these targets. `expr` is a value; only change detection uses its normal form
    (whitespace outside literals removed, case kept)
- **Why**: identification never needs a long multiline SQL reproduced verbatim. The mark is in reach because the agent
  works in the operator's conversation: it sets the mark, as on add, when the operator asks, which is the operator
  turning it on, not an automatic setting; the save gate for calls (SL-I27) still applies.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionEditHandler` · `JoinEditHandler` · `SemanticIdentityHelper#resolveExpression` · `SqlExprNormalizer#normalize`
- **Tests**: `ExpressionEditHandlerTest` · `JoinEditHandlerTest`
<!-- /generated -->

## 5. Join — recommended relation between semantic tables

```
# expr is the join clause appended after FROM as it is
expr: "LEFT JOIN orders ON orders.user_id = users.id AND orders.cancel_date IS NULL"     # ON + preserving predicate
expr: "INNER JOIN items ON orders.id = items.order_id AND orders.tenant = items.tenant"   # composite ON
expr: "CROSS JOIN calendar_dim"                                                           # non-equi patterns
expr: "INNER JOIN parties USING (id, tenant)"
expr: "LEFT JOIN LATERAL (SELECT * FROM logs WHERE logs.user_id = users.id ORDER BY ts DESC LIMIT 1) AS latest ON true"
```

A join has `name` (required; SL-I21) and `expr` (required): kind, target table and ON/USING/LATERAL all in one line,
its description the `/* */` comments inside (see SL-I53).

#### SL-I30 · A join is a hint for the agent, carried inside its group
- **Applies to**: every join
- **Rule**: a join is not rule-based assembly of join clauses but a context hint for the NL2SQL agent: its `expr`
  reaches the agent as it is and the agent appends it to its own SQL, so it covers every SQL join form (CROSS,
  NATURAL, USING, LATERAL, APPLY, non-equi predicates, OUTER-preserving predicates). It is delivered in
  `GetTableSchema`'s `joins` (§8) and inside `{table_list}`, always **inside the group** that knows its dialect,
  never at the response's top level.
- **Why**: an `expr` is written in one dialect. Outside the group, two sources would mix fragments of different
  grammars in one list with nothing saying which is which.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSchemaBuilder`
- **Tests**: `GetTableSchemaResponseShapeTest`
<!-- /generated -->

#### SL-I31 · No `expr` crosses sources
- **When**: an expression or join is saved
- **If all**:
  - the semantic tables of the columns its `expr` references belong to two or more sources (grouped by SL-I22's
    cross-check)
- **Then**: refuse the save
- **Otherwise**: no refusal; in a single-source deployment this never fires
- **Why**: the agent pastes an `expr` into its own SQL, and a cross-source fragment has nowhere to attach in any
  engine. Left to run time it would break at query time, where the user who asked pays instead of the operator.

---

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExportImportService` · `SlValidationService#crossSourceProblem` · `SlValidationService#validateExpressionExpr` · `SlValidationService#validateJoinExpr`
- **Tests**: `CrossSourceExprRejectionTest` · `SoqlJoinExpressionSaveTest`
<!-- /generated -->

#### SL-I74 · An `expr` is read in the dialect of the source it reads, and refused for what that dialect lacks
- **When**: an expression or join is saved, **or** a Version is validated
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | its `expr` reads tables of two or more sources | yes (SL-I31) |
| 2 | it is a join, and the dialect of the source it reads has no JOIN (SOQL) | yes, saying that the parent object is read through a relationship path and that the relationship shows on the lookup field |
| 3 | it is an expression using what that dialect lacks: arithmetic or string concatenation, `CASE`, `CAST`, a window, or a function the dialect does not know (SOQL knows only its aggregates, date functions, `toLabel`, `convertCurrency`, `FORMAT`, `GROUPING`, `DISTANCE`, `GEOLOCATION`) | yes, naming what is missing and listing what the dialect takes |
| 4 | otherwise | no |

- **Also**:
  - the dialect is the one of the source its tables live in, read by trying each dialect of the Universe's sources and
    keeping the first whose reading names only tables of that dialect's sources; a Universe of one source has one
    dialect. With no such dialect the Version's default dialect reads it, and row 1 refuses what crosses sources;
    when the tables it names all live in one other dialect's sources, that dialect could not read it, so rows 2 and 3
    are judged in that dialect, and what it cannot parse is refused
  - every reader of an `expr`'s references (SL-C2) reads it in that same dialect, not only the save: the reference
    counts, the status and delete impact (§7), a rename's dependents and the rewrite of their bodies (SL-I38), the
    `EXPRESSION()` call graph (SL-I37), the agent's expression scope and join neighbors, and the derivation of the
    source an item lives in. A rename rewrites each body in the dialect its impact read it in
- **Why**: an `expr` is pasted into the agent's statement as written (SL-I30), so a fragment its engine cannot run
  breaks at query time, where the user who asked pays instead of the operator who saved it. Reading it in the default
  source's dialect would pass a SOQL fragment as PostgreSQL. A Salesforce lookup is already the join: the agent reads a
  parent field through the relationship path, so a join hint would only teach it a JOIN that SOQL refuses. A reader
  that took another dialect than the save would see another fragment than the one saved: a SOQL date literal such as
  `THIS_QUARTER` reads as a column and `LAST_N_DAYS:30` does not parse, so a rename would skip the body, a delete
  would leave it behind and the counts would miss it.

<!-- generated: spec-links — do not edit -->
- **Code**: `Dialect#knownFunctions` · `ExprDialect#read` · `ExprDialectLimits#problem` · `SlAnalyzerContext#dialectsForVersion` · `SlCascadeService#buildExpressionReferenceCache` · `SlCascadeService#executeRenameCascade` · `SlExprReferenceBatch` · `SlValidationService#validateExpressionCalls`
- **Tests**: `CrossSourceExprRejectionTest` · `SoqlExpressionIndexedInSoqlTest` · `SoqlJoinExpressionSaveTest` · `SoqlUnparsableExprRefusedTest`
<!-- /generated -->

## 5.5. Description citations — `[[Table]]` · `[[Table.column]]` · `[[name]]`

#### SL-I32 · Free text refers by citation
- **Applies to**: table and column descriptions, the comments in expression and join `expr`, and Universe-owned
  custom context (Skill, memory) bodies
- **Rule**:
  - tables and columns are cited (`[[TB_ADW_MIS201S]]`, `[[TB_ADW_MIS201S.CUS_FRCZ_DCD]]`), expressions and joins by
    name (`[[일반예금_과목]]`), and a Semantic Context Skill (ACC-I24) by its name (`[[매출 변동 판단 기준]]`), whether it
    is on or off. So the Semantic Layer cites Semantic Context and Semantic Context cites the Semantic Layer
  - a Semantic Context memory is not a citation target: `[[its name]]` resolves like any unknown name. Its body
    still cites the Semantic Layer
  - a citation holds a name, not an id
  - a column is cited with its table, whose part may be the semantic table name or the physical table name; table and
    column parts are case-insensitive, like SQL identifiers. A name citation points only when its case matches exactly
  - one citation points at one target, looked up in this order: an expression or join name, then a Semantic Context
    Skill name, then a table, then a table and column. A Skill named like an expression or join of the version (an
    overlap saved before Skills joined that namespace, SL-I21) is not cited by that name
- **Why**: in free text nobody can tell which names are references; citations let a rename fix them (§7) and let
  checks catch mentions left uncited. Descriptions are read and edited by people, who recognise names, not ids; the
  price is that renames rewrite citations and checks must catch citations to vanished targets. The same column name
  recurs across tables (customer number and the like). Semantic Context holds the procedures that cannot be SQL, so
  the citation is what ties a procedure to the definitions it uses: the reader sees both directions, and a rename on
  either side follows. A fixed order keeps a shared name from pointing at two targets. Only a Skill is a target
  because only a Skill's name gives the agent something to do: the name reaches the prompt (the Skill catalog, the
  loaded skill's heading) and the agent can load it with `Skill`. A memory's name never reaches the prompt
  (ACC-I15), one memory at most is on per node (ACC-I7c) and the agent can neither choose nor load one, so a
  citation of it would point the reader at nothing the agent can act on.

<!-- generated: spec-links — do not edit -->
- **Code**: `DescriptionCitationChecker` · `DescriptionCitations`
- **Tests**: `DescriptionCitationCheckerTest` · `DescriptionCitationsTest` · `SemanticContextCitationTest`
<!-- /generated -->

#### SL-I33 · Citation checks warn and never block
- **When**: a description is saved (for an expression or join, the comments of its `expr`) by an operator edit tool
  (EditTable, EditColumn, AddExpression, EditExpression, AddJoin, EditJoin) **or** by the Semantic Layer screen (a table
  or column description, an expression or join); **or** a Universe-owned Skill or memory body is saved by the Agent
  screen's custom context editor **or** the Semantic Layer screen's Semantic Context editor
- **If any**:
  - a name is written uncited, counted only for a whole word matching the name case exactly (a Korean particle
    attached at the end is removed first), and not for a column's own name in that column's description
  - a citation points at something not in this version
  - a citation points at a column off the query surface (EXCLUDED, DEPRECATED)
- **Then**: warn: the tools and the screen saves in the response's `descriptionWarnings`, the screen as a warning
  after its saved message. The save is never refused. A warning says the text is
  already saved and that a name used as a value or as prose is left as it is; EditTable and EditColumn return none
  when the description they were given is the one already saved, and a screen save returns none when the text it saved
  (for an expression or join, its comments) is the one saved before, and no uncited-name warning for a name the text
  saved before already had uncited
- **Otherwise**: nothing is shown
- **Also**: Korean names are checked like English ones; a word longer than the name (`월매출액` for `매출액`) is not the
  name. Shortened names (`MIS201S` for `TB_ADW_MIS201S`) are no names and are not caught. Ordinary viewing shows no verdicts; results
  appear when the text is saved. Only Universe-owned custom context is checked: personal
  items have no version, so no catalog to compare with. A body is checked when saved, on or off; turning an item on
  decide: checks nothing / warns as a save does. Renames rewrite Universe-owned bodies too (SL-I29).
  A Semantic Context Skill name is something in this version (SL-I32); a citation of a Semantic Context memory's
  name counts as one of something not in this version, and its warning says a memory cannot be cited. Deleting a
  Skill rewrites no citation; the citations left behind are then of something not in this version.
- **Why**: most descriptions predate citations, and blocking would make them uneditable. The check matches letters,
  not meaning, so a warning can be one nobody can act on — a common code grouped under the name of the column that
  holds it (`GROUP_CD = 'CHNL_CD'` in `CHNL_CD`'s description) is a value, and citing it breaks the value. A column's
  own name is exempt because there it is most often that value; elsewhere the warning stays and says it may be left.
  A warning repeated on a call that changed nothing reads to an agent as an edit that did not land, and it sends the
  same arguments again; the warning already went out with the save that set the text. An uncited name is a suggestion,
  not a breakage, and is often a value left on purpose: repeated as a warning each time someone edits another part of
  the text, it reads as a save that went wrong, so a screen save names only the uncited names it brought in. A citation
  of nothing is broken and is said on every save that changes the text. A screen save warns as a tool
  does because a check someone must remember to run goes unrun: what is broken is said to whoever changes the text,
  when they change it (ADR [exb9hs](../adr/exb9hs-check-references-is-removed-what-is-broken-is-said-where-it-changes.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `DescriptionCitationChecker` · `SavedTextCitationWarnings` · `SlValidationService#collectDescriptionCitationIssues` · `quvi-data/src/main/java/com/daquv/quvi/agent/tool/DescriptionCitationWarnings.java`
- **Tests**: `DescriptionCitationCheckerTest` · `ExpressionEditHandlerTest` · `JoinEditHandlerTest` · `ScreenSaveCitationWarningsTest` · `SemanticContextCitationTest` · `SlValidationDescriptionCitationTest` · `TableEditHandlerTest`
<!-- /generated -->

#### SL-I34 · Brackets are stripped only where the agent reads
- **Applies to**: text that carries citations, by reader
- **Evaluation**: first matching row, top to bottom

| # | Condition | strip |
|---|---|---|
| 1 | `ListTables` or `GetTableSchema` on the one MCP door, called by a person who also gets the operator tools' reads of the Semantic Layer (MSF-OD3) | no: the raw text, since the edit tools beside it replace the text it showed |
| 2 | the NL2SQL agent reads it: `{table_list}`, `{table_schema}`, `ListTables` and `GetTableSchema` for the query consumer (§8), the text retrieval scores, the settings-proposal prompt | yes: names only |
| 3 | otherwise | no: authoring surfaces (the screen, the operator tools' ListTables and GetTableSchema, export, diff and merge) show the raw text |

- **Why**: brackets are authoring marks and only add tokens for the agent. Stripped on an authoring surface, a
  description that is read and written back would lose its citations.

---

<!-- generated: spec-links — do not edit -->
- **Code**: `CitationStrippingLoader` · `EditingSemanticReadContext#loader` · `QueryReadContext`
- **Tests**: `CitationStrippingLoaderTest` · `McpOneDoorEditorReadsCitationsTest`
<!-- /generated -->

## 6. Version management

#### SL-I35 · Every Semantic Layer row is keyed by (logical id, versionId)
- **Applies to**: all Semantic Layer data
- **Rule**:
  - every row belongs to a versionId, and the running definition is the Universe's active main. Version operations
    (main/branch, commit chain, fork, merge, revert) are owned by `sl_version.md`
  - rows are keyed by (logical id, versionId), parent references use the same versionId, and no reference crosses
    versions. Copies keep the logical id, so a copy carries its original's id and copying re-links nothing: one
    statement per table, no id issued
  - an id alone does not identify a row (semantic column 42 exists in main and in a branch side by side), so edit
    and delete APIs take the versionId with the id, as a correctness requirement
- **Why**: when every copied row got a new surrogate id, every child's parent pointer had to be remapped by hand, and
  that remap was the common cause of Access Rules lost in copies, expressions duplicated and carried forever, and
  analysis child rows silently lost in dedup, a family that returned with every new child table. Without the
  versionId the server answers "no such row" (if lucky) or edits another version's row (if not).

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticColumn` · `SemanticLayerController` · `SemanticTable` · `SlVersionDataCopyService`
- **Tests**: `VersionCopyStatementCountTest`
<!-- /generated -->

#### SL-I36 · What a version copy carries
- **When**: fork or main advance copies a version
- **Rule**:
  - it copies semantic tables, semantic columns, Access Rules, Expressions, Joins, retrieval weight overrides and
    semantic column and expression bodies (text store). In the same place, through another path called by the same fork
    and advance, it copies the context on the version axis (prompt, tool, response format, operator-owned custom
    context; SV-I1) and Eval Cases (body text store and tool caps included)
  - Code Mapping definitions and manual values are copied there too: rows get new ids and manual values follow them,
    and past main commits hold copies so that revert does not empty Code Mapping. Collected values are not copied;
    they are observations the Versions share (CM-I1)
  - the build enforces completeness: every entity with a versionId declares its disposition in the copy registry,
    and one not copied must say why. Removing a kind from the list first requires answering how it comes to exist
    again on the copy's side
  - the order is fixed because deployments with FKs on need parents first (semantic table → semantic column); ids
    themselves need no order
- **Why**: a kind left out is found missing not when copying stops but long after, where its value is read, as Access
  Rules once vanished at every fork, merge, partial merge and revert. A missing context kind would run the branch on
  other instructions than main's, unseen. Code Mapping once had a copy toggle, off for fork and on for main advance,
  while diff and merge did not know it, so a carried copy revived by revert erased mappings registered later; copy,
  diff, merge and revert now share one axis.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlVersionCopyRegistry` · `SlVersionDataCopyService#copyContextToVersion` · `SlVersionDataCopyService#copyVersionData`
- **Tests**: `SlVersionCopyCoverageTest` · `VersionCopyStatementCountTest`
<!-- /generated -->

#### SL-A2 · Eval Cases get new row ids per version
- **Applies to**: Eval Case copies
- **Rule**: Eval Cases are the exception to SL-I35: each version's copy gets a new row id, and the same Eval Case
  across versions is paired by the `case_key` set at creation (`eval_infrastructure.md` §8).
- **Why**: old rows receive their version from a startup migration, not a changeset, so a composite key with a
  non-null versionId cannot be set up in one release; and the row id is already the join key of results, the body
  store and variants, so an id per version ties those references to their own version (ADR
  [c4tq8w](../adr/c4tq8w-test-cases-ride-the-semantic-layer-version-axis.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#copyRows` · `EvalCaseVersionService#copyToVersion`
- **Tests**: `EvalCaseForkCopyTest`
<!-- /generated -->

#### SL-C3 · Version Diff
- **Applies to**: a diff between two versions
- **Rule**: for semantic tables, semantic columns, expressions and joins it returns ADDED/MODIFIED/DELETED with the
  changes per field (semantic tables paired per SL-I6).
- **Why**: it is where a change, deletions included, becomes visible before merge (SL-IIMP2).

---

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticTablePhysicalTables` · `SlVersionDiffService#buildTableMaps`
- **Tests**: `MultiSourceTableDiffIdentityTest` · `SameSourceOtherSchemaDiffTest`
<!-- /generated -->

## 7. Cascade rules

#### SL-I37 · Cascades leave no stale reference silently
- **Applies to**: renames, status changes and deletions of semantic tables, semantic columns and expressions
- **Rule**:
  - there are three cascades, all on reference extraction (SL-C2) with cached results: rename (SL-I38 to SL-I40),
    status (SL-I41), delete (SL-I43)
  - calls are dependencies, followed backwards by all three: when an expression goes, the expressions calling it by
    `EXPRESSION('name')`, and their callers, are dependents. The call graph reads each body in the dialect of the
    source it reads (SL-I74), and is not built at all when no body contains `EXPRESSION`
  - each takes two steps: a `cascade=false` call changes nothing and returns the dependents
    (preview); after the operator confirms, a `cascade=true` call applies
  - no cascade changes an Eval Case (SL-I45)
- **Why**: no stale reference may survive in the runtime catalog: an expression on a DEPRECATED column in the prompt
  as a valid snippet, an SQL body naming a renamed semantic table or semantic column by its old name. A caller of
  a vanished expression would remain a fragment in the prompt that every execution refuses.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#updateColumn` · `SlCascadeService#buildPreview` · `SlCascadeService#callGraph`
- **Tests**: `BareColumnCascadeTest` · `CascadeShowsUnanalyzedBodiesTest` · `SlCascadeTableReferenceTest`
<!-- /generated -->

### Rename cascade — renaming a semantic table or semantic column

#### SL-I38 · What a rename rewrites
- **When**: a semantic table or semantic column update changes its wrapper identifier (before and after, a semantic
  table's name falls back to its physical table name and a semantic column's to its physical column name), and only when
  the two differ; **or** a Semantic Context Skill (ACC-I24) is renamed (ACC-C3)
- **Evaluation**: first matching row, top to bottom

| # | Condition | rewrite |
|---|---|---|
| 1 | an expression's or join's `expr`, semantic table renamed | every occurrence of the semantic table's identifier among its references: table positions (FROM, JOIN) and column qualifiers alone (`TABLE.col`, since a fragment points at an outer table without FROM) |
| 2 | an expression's or join's `expr`, semantic column renamed | column tokens with the old name that are qualified by the scope semantic table's alias, and unqualified ones unless they stand for another semantic table's column: the innermost enclosing SELECT that reads a semantic table having that name decides, the scope semantic table winning when it reads both; other semantic tables' same-named columns are untouched |
| 3 | a citation (table or column description, comment in `expr`, Universe-owned custom context body), semantic table renamed | citations whose table part is the old name (`[[OLD]]`, `[[OLD.col]]`), the name part only |
| 4 | a citation, semantic column renamed | citations whose table part is that semantic table (semantic name or physical table name) and whose column part is the old name |
| 5 | a citation, Semantic Context Skill renamed, and no expression or join of the version has the old name | `[[old]]` in the version's table and column descriptions, the comments of expression and join `expr` (comments only; the SQL is untouched), and Universe-owned custom context bodies, its own included |
| 6 | otherwise | no: Eval Case Gold SQL (SL-I45), text outside citations, string literals; a Semantic Context Skill rename whose old name is also an expression's or join's (those citations point at that one, SL-I32); the rename of a Semantic Context memory (not a citation target, SL-I32) or of an item that is not Semantic Context |

- **Also**: the rewriting walks the AST, so the same text in a string literal is safe; a semantic table rename
  (`kind=table`) updates both table identifiers and column qualifiers, a semantic column rename (`kind=column`) only
  qualifiers matching the scope table and the unqualified tokens of row 2, and `kind=expression` only unqualified
  column tokens (as in SL-C2). The new name is written quoted or bare as the old one was; a name that written bare
  would not read back as that one name (a space, a symbol, a reserved word where it stands) is quoted the dialect's
  way at every place in that body, and no quotes are added to any other name, since quoting makes its case count
  (SL-I2). A name with a dot, and a dialect without quoted identifiers, get no added quotes. The renamed item's own
  description counts, including the copy of it that the same request carries. Dependents are rewritten and saved
  first, the item's own name last. A changed physical column or table name cascades nothing, though bodies are
  affected; validation surfaces the stale references (SL-I65).
- **Why**: an `expr` naming the old wrapper name would contradict the semantic column definition (new name) once
  serialized into the prompt (§8). The screen and the operator tools send descriptions along with the rename; without rewriting
  that copy, the description just fixed would be overwritten with the old citation. A Semantic Context rename follows
  its citations for the same reason an expression rename does (SL-I29); a Semantic Context rename takes no preview,
  because it rewrites only citations, which exist to be rewritten.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#applyEdit` · `DescriptionCitations` · `SemanticContextRenameCascade#rewriteCitations` · `SlCascadeService#computeRenameImpact` · `SlCascadeService#executeRenameCascade` · `SlCascadeService#renameNameCitations` · `SqlIdentifierRewriter`
- **Tests**: `DescriptionCitationsTest` · `SemanticContextCitationTest` · `SlCascadeColumnRenameScopeTest` · `SlCascadeDescriptionCitationTest` · `SlCascadeTableReferenceTest` · `SqlIdentifierRewriterTest`
<!-- /generated -->

#### SL-I39 · A rename runs before the status cascade
- **When**: one update both renames and changes status
- **Rule**: the rename cascade is never skipped and runs first; the status cascade then removes what it removes. When
  the transition removes nothing (reactivation, re-saving the same status), only the rename cascade runs, keeping
  bodies consistent.
- **Why**: in the other order the rename's targets would already be gone.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#updateColumn` · `SlCascadeService#computeImpactForColumns`
- **Tests**: `SemanticLayerLifecycleTest` · `SlRenameAndExcludeCascadeTest`
<!-- /generated -->

#### SL-I40 · A rename shows its impact before it rewrites
- **When**: a rename has impact
- **If all**:
  - the call is unconfirmed (`cascade=false`; for the agent, its confirmation not yet approved)
- **Then**: preview: do not rename, and return the two dependent kinds and the descriptions to be rewritten
  (`descriptions`; tests are always empty for a rename). The admin UI shows them and calls
  again with `cascade=true` once the operator confirms; the agent raises a confirmation with the list, and the rename
  runs when a person approves it (MSF-C16)
- **Otherwise**: rewrite per SL-I38, then rename. With no impact, rename at once without a preview
- **Also**: the agent does not execute a rename the operator did not ask for, unless it is an obvious LLM-confusion
  case
- **Why**: rewriting other items' bodies is shown before it happens (SL-I37). A semantic table's or semantic column's
  name is the operator's explicit definition.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#updateColumn` · `SemanticLayerService#updateTable` · `SlCascadeService#buildPreview` · `TableEditHandler`
- **Tests**: `ColumnEditHandlerTest` · `SemanticLayerLifecycleTest` · `TableEditHandlerTest`
<!-- /generated -->

### Status cascade — deactivating a semantic column

#### SL-I41 · Leaving the query surface takes the dependents along
- **Applies to**: a semantic column's status transition
- **Evaluation**: first matching row, top to bottom

| # | Condition | cascade-delete | preview |
|---|---|---|---|
| 1 | `INCLUDED → EXCLUDED` (the operator's edit, single or bulk, or a JSON import demotion, SL-IIMP2); the semantic column becomes EXCLUDED | yes | yes, on the edit path, before the operator confirms |
| 2 | `EXCLUDED → DEPRECATED` (a hidden column vanished from the DB, import-from-db) | no: already removed | no |
| 3 | `→ DEPRECATED` (import-from-db only, SL-I11); the semantic column is marked and kept | yes | yes, in the import preview (counts of what goes) |
| 4 | otherwise | no: `EXCLUDED / DEPRECATED → INCLUDED` revives nothing | no |

- **Also**: dependent expressions lose their text store description and are deleted in a batch; dependent joins are
  deleted in a batch. Citations of the column, in descriptions and Universe-owned custom context bodies, are kept (SL-I42).
  Undoing an exclusion means unhiding the semantic column and registering its expressions again.
- **Access Rules**: on the edit path of row 1, an Access Rule of that semantic table whose condition or column list
  uses the column (by semantic or physical name) is listed in the same preview, apart from the dependents, and the edit
  needs the operator's confirmation even when nothing else is affected. The rule is neither deleted nor rewritten. Until
  someone fixes it, it names a column outside the semantic schema: a MANDATORY rule (a column rule always is, AS-I13)
  refuses every query on that semantic table as a rule defect, and a BEST_EFFORT rule is skipped (AS-I7).
- **Why**: both transitions take the column off the query surface, so SQL pointing at it is invalid from then on.
  Expressions and joins have no state axis and cannot be hidden (§8 serialization cannot filter them); kept, they leak
  the hidden column's name into the prompt. EXCLUDED once kept its dependents as a "reversible hide", but that does
  not hold for dependents: with no reversible middle state there is only keeping or deleting, and keeping is not
  hiding. The deletion is irreversible, so it never happens silently. An Access Rule is a permission, so the system
  never drops or rewrites one on its own; unannounced, the exclusion would block the semantic table's queries with a
  cause the operator cannot see.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#setColumnStatuses` · `SemanticLayerService#updateColumn` · `SlCascadeService#accessRulesUsing` · `SlCascadeService#executeInactiveCascade` · `SlImportService`
- **Tests**: `BareColumnCascadeTest` · `ExcludingAColumnAnAccessRuleUsesTest` · `SemanticLayerLifecycleTest` · `SlBulkColumnStatusTest` · `SlImportServiceTest` · `SlRenameAndExcludeCascadeTest` · `SlSurfaceExitCascadeTest`
<!-- /generated -->

#### SL-I42 · Descriptions citing a hidden or deleted target are kept
- **Applies to**: descriptions and Universe-owned custom context bodies that cite (§5.5) a semantic table, semantic
  column or expression being excluded or deleted
- **Rule**: they appear in the same preview (`descriptions`, marked as kept) and are never edited. On
  deletion, the deleted item's own description and its own columns' descriptions, which go with it, are not counted.
  When the same update also renames the column (SL-I39), the descriptions the rename rewrites are listed apart
  (`rewrittenDescriptions`, marked as rewritten) and `descriptions` holds only those kept. Remaining citations
  surface in validation as `DESCRIPTION_CITATION_INACTIVE` (hidden target) or `DESCRIPTION_CITATION_BROKEN`
  (deleted target).
- **Why**: people wrote these sentences, and no fragment can be cut out of them: removing the citation breaks the
  sentence, and turning it into plain text leaves a name nobody tracks. So an exclusion cannot stop a hidden column's
  name from reaching the prompt through a description; validation only shows the operator where to fix.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#deleteExpression` · `SlCascadeService#computeImpactForTable` · `SlCascadeService#findCitingDescriptions` · `SlValidationService`
- **Tests**: `ExpressionCallRulesTest` · `SlCascadeDescriptionCitationTest` · `SlRenameAndExcludeCascadeTest` · `SlValidationDescriptionCitationTest`
<!-- /generated -->

### Delete cascade — deleting a semantic table, semantic column or expression

#### SL-I43 · What a deletion takes along
- **Applies to**: deleting a semantic table, a semantic column or an expression
- **Evaluation**: first matching row, top to bottom

| # | Condition | cascade-delete | keep |
|---|---|---|---|
| 1 | a semantic table or semantic column is deleted | joins and expressions whose `expr` references it (by reference cache) | citing descriptions and Universe-owned custom context bodies (SL-I42), Eval Cases |
| 2 | an expression is deleted | expressions that call it, transitively | citing descriptions and Universe-owned custom context bodies (SL-I42), Eval Cases |
| 3 | otherwise | — | — |

- **Also**: the preview, shown before the deletion is confirmed, lists what will be deleted with the item and the
  citing descriptions it keeps, on the screen and through the agent alike. The agent's confirmation also carries the Eval Cases
  whose Gold SQL reaches what goes (SL-C18); the screen's preview does not list Eval Cases, which the screen shows as
  merge impact (SL-C5) and in Eval's narrowing to what the Branch changed (SL-C4).
  Once confirmed, the dependents go first and the item itself last. Joins never call, and Gold SQL is stored
  expanded, so another expression's `EXPRESSION('name')` is the only Semantic Layer reference to an expression inside
  SQL bodies.
- **See**: SL-C18
- **Why**: dependents left behind would be stale (SL-I37). A citation left behind points at nothing, and nothing else
  tells the operator where it is, so the preview is where it is said. Deleting dependents is not the agent's decision
  alone, as with excluding a column (SL-I48), so the agent previews first. Eval Cases are computed only for display and are
  never cleaned (SL-I45); the agent needs them before the deletion to know what to run after it, as after an edit, while
  a person on the screen narrows Eval to the Branch's changes.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#deleteColumn` · `SemanticLayerService#deleteExpression` · `SemanticLayerService#deleteTable` · `SemanticLayerService#previewExpressionDeletion` · `SlCascadeService#computeImpactsForColumns`
- **Tests**: `BareColumnCascadeTest` · `ExpressionCallRulesTest` · `ExpressionDeleteHandlerTest` · `SemanticLayerLifecycleTest` · `SlCascadeTableReferenceTest`
<!-- /generated -->

#### SL-I44 · The application does all cleanup, child first
- **Applies to**: every cascade and deletion
- **Rule**: the application deletes child semantic columns itself and relies on the DB for nothing. Access Rules,
  joins and expressions have no direct FK to the semantic table or semantic column, so the DB cannot see them anyway;
  SL-I43 handles them. The order is child before parent (grandchild → child → parent, body store included).
- **Why**: the semantic column → semantic table FK has no `ON DELETE` (NO ACTION) and sits behind a deployment toggle,
  absent where it is off. Relying on the DB would block parent deletion with a constraint violation where the FK is on
  and leave orphans where it is off: one operation ending differently per deployment. The reverse order fails where FKs
  are on.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExprTextRepositoryPostProcessor` · `SemanticLayerService#deleteColumn` · `SemanticLayerService#deleteTable`
- **Tests**: `SemanticLayerLifecycleTest`
<!-- /generated -->

#### SL-C4 · Reference caches
- **Applies to**: cascades and reference counts
- **Rule**: each entity is analyzed once and the result reused, never N times: the join/expression cache holds each
  `expr`'s references (tables, and (table, column) pairs), the join wrapper's dummy table filtered out; the Eval Case
  cache is not used by cascades on edit and is built only for merge impact, reference count display, the Eval Cases
  an agent edit or delete touches (SL-C18) and Eval's narrowing of Eval Cases to those reaching what this
  Branch changed or a given semantic column (the same check as an agent edit's), all four display only.
- **Why**: cascades and counts would otherwise repeat the same SQL analysis for every dependent.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExprReferences` · `SlCascadeService#buildEvalCaseReferenceCache` · `SlCascadeService#buildJoinReferenceCache`
- **Tests**: `SlCascadeBatchAnalysisTest`
<!-- /generated -->

### Merge-time Eval Case impact

#### SL-I45 · Merge never deletes or edits Eval Cases because the Semantic Layer changed
- **Applies to**: Eval Cases, on branch edits and at merge
- **Rule**: Eval's Eval Cases have a copy per version (SV-I1), but they are the ruler that compares versions:
  whether a branch beats main shows only by running both on the same Eval Cases, and results are kept per (Universe,
  version) (TI-I21). So Semantic Layer changes never move Eval Cases, neither on branch edits nor at merge; only a
  person's Eval Case edit changes a copy. A rename leaves Gold SQL's text alone too; its names resolve at run time (SE-I45),
  so a Gold naming a renamed or removed semantic table or semantic column fails after merge instead of being rewritten;
  the merge impact lists it beforehand (SL-C5).
- **Why**: a ruler that moves with what it measures cannot measure it. Rewriting an Eval Case at merge would make the
  ruler follow the change it measures. An Eval Case failing after merge
  is a **measurement**, "this merge stopped this question from being answered", and deleting it hides the regression.
  Whether to fix or delete it is a person's decision, which Validate (catalog check) and the reference display
  point the person to.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlCascadeService` · `SlImportService` · `SlMergeEvalCaseCascadeService`
- **Tests**: `MergeLeavesEvalCasesTest` · `SlMergeEvalCaseCascadeServiceTest`
<!-- /generated -->

#### SL-I46 · Merge applies only the branch's own Eval Case edits
- **When**: a branch merges
- **Rule**: the new main's Eval Cases are the current main's plus the branch's Eval Case diff, applied 3-way like other
  version-bound content. A branch that did not touch Eval Cases does not undo main's Eval Case changes made after the
  fork, and an Eval Case leaves main only when the merged branch deleted it. Both sides changing the same field of the
  same Eval Case differently goes through the conflict gate (`sl_version.md` §4). So a Semantic Layer change and the
  gold fix it needs travel in one branch and one PR, and the approver sees both.
- **Why**: when Eval Cases were a Universe-wide shared pool, gold fixes landed after merge, outside approval, on every
  version at once (ADR [c4tq8w](../adr/c4tq8w-test-cases-ride-the-semantic-layer-version-axis.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#applyDiff` · `SlMergeCheckService#computeMergeDiff` · `SlMergeService#merge`
- **Tests**: `EvalCasesRideTheVersionAxisTest`
<!-- /generated -->

#### SL-C5 · Merge-time impact is shown before the merge
- **When**: a merge is being prepared
- **Rule**:
  - Eval Cases whose Gold SQL references a semantic table or semantic column the merge deletes from main (`DELETED` +
    `table`/`column`) are shown with the reason. The baseline is the current main, and the Eval Cases analyzed are main's,
    where the identifiers about to go still live. A semantic table delete matches both the wrapper name and the physical
    table name. An EXPRESSION delete is irrelevant, since Eval Cases never call expressions directly (SL-I28)
  - a semantic table or semantic column the merge **renames** (`MODIFIED`, its name changed) is shown the same way for
    Eval Cases whose Gold SQL uses the old name, since Gold keeps the name as written and resolves it at run time
    (SE-I45). A Gold written in the physical name still resolves and is not shown
  - affected Eval Cases the branch itself fixed or deleted are marked "fixed in this branch": the gold fix is in the
    same PR
  - `GET /api/semantic-layer/versions/{id}/conflicts` returns `evalCaseCascadePreview` over all entries; choosing entries
    recomputes it through `POST /api/semantic-layer/versions/{id}/sql-test-cascade-preview`
  - the merge preview lists them as things to check after merge, not deletions. An empty list adds no confirmation
    to the merge
- **See**: SL-C14 (the validation issues the merge brings)
- **Why**: the impact is a measurement to watch, not something merge acts on (SL-I45).

<!-- generated: spec-links — do not edit -->
- **Code**: `SlMergeEvalCaseCascadeService#computeImpact` · `SlMergeService#checkConflicts` · `SlMergeService#previewEvalCaseCascade`
- **Tests**: `SlMergeEvalCaseCascadeServiceTest`
<!-- /generated -->

#### SL-C18 · An agent edit or delete response carries the Eval Cases it touches
- **Applies to**: the agent's saved column, table, join and expression edits; its semantic column, semantic table, join
  and expression deletes
- **Rule**:
  - the response carries the numbers of the Eval Cases whose Gold SQL steps on the edited target (the display number an
    Eval Run takes, TI-C6), and what each matched on. Column and table edits match that semantic column or semantic
    table; a join matches **all** the semantic tables it joins; an expression matches cases stepping on any semantic
    column its body steps on. Matching is the same as the Semantic Layer screen's Eval Case reference count
  - a delete carries the same field, computed before anything goes, on its confirmation card (MSF-C16) and on its
    response alike. An expression delete also matches what the expressions that call it, which go with it, step on.
    Reaching at least one Eval Case makes the delete a confirmation card even when nothing else goes or stays; an empty
    list or an absent field does not
  - if the target does not resolve to semantic tables or semantic columns, or computing fails: leave the field out
    (unlike an empty list, it means "could not tell") and return the edit response as it is
- **Why**: the agent cannot know an edit's effect on other cases before running them, so it ran only the fixed case and
  missed regressions, or ran everything after every edit. Gold SQL is structure, so touched cases can be found without
  running. A case that newly picks a column because its description changed is invisible in Gold SQL, so this range is a
  check during editing and does not replace the full run when editing ends; the Eval Run tool's description says how
  to use it. A deletion never changes the Eval Cases it reaches (SL-I45), so their results change, or their Gold SQL
  fails, without anyone having chosen it: a person sees them on the card before it happens, not only in the answer
  after.

<!-- generated: spec-links — do not edit -->
- **Code**: `AffectedEvalCases` · `ColumnDeleteHandler` · `ConfirmRequiredData#forDelete` · `EvalCaseImpactService` · `ExpressionDeleteHandler` · `JoinDeleteHandler` · `SlCascadeService#testsReachingExpression` · `SlCascadeService#testsReachingJoin` · `TableDeleteHandler`
- **Tests**: `AccessRulesAndMaskingSavesCarryTouchedEvalCasesTest` · `ColumnDeleteHandlerTest` · `ExpressionDeleteHandlerTest` · `JoinDeleteHandlerTest` · `SlEvalCaseReachTest` · `TableDeleteHandlerTest`
<!-- /generated -->

### Semantic column lifecycle

```
INCLUDED ⇄ EXCLUDED   (manual: single semantic column edit or bulk; cascade confirmation required)
       ↓        ↓
        DEPRECATED    (import-from-db only: columns gone in the DDL diff are marked)
            ↓
         DELETE       (from DEPRECATED only: guarded in the backend)
```

#### SL-I47 · Only import-from-db enters DEPRECATED, and only DEPRECATED semantic columns are deleted
- **When**: a semantic column update or delete arrives
- **If any**:
  - the update asks for status DEPRECATED explicitly
  - the delete targets a semantic column that is not DEPRECATED
- **Then**: refuse it (`INVALID_INPUT`)
- **Otherwise**: apply it, with the cascades of SL-I41 and SL-I43 (each previews first when `cascade=false`)
- **Why**: the only legal way into DEPRECATED is the import path marking columns the DDL diff lost (SL-I11); an operator
  physically deletes only a semantic column whose physical column really went and that reached DEPRECATED.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#deleteColumn` · `SemanticLayerService#updateColumn` · `SlExportImportService`
- **Tests**: `ColumnDeleteHandlerTest` · `SemanticLayerLifecycleTest`
<!-- /generated -->

#### SL-I48 · Bulk INCLUDED ⇄ EXCLUDED over one semantic table
- **When**: a bulk visibility change arrives for semantic columns of one semantic table
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | preview |
|---|---|---|---|
| 1 | the target status is neither INCLUDED nor EXCLUDED | yes, all of it | no |
| 2 | a semantic column is neither INCLUDED nor EXCLUDED now, **or** is not in that semantic table | yes, all of it: nothing changes | no |
| 3 | the target is EXCLUDED, the columns going down have dependents, **or** an Access Rule uses one of them (SL-I41), **or** a body whose references could not be extracted names one of them (SL-I37), and the call is unconfirmed | no | yes: one impact over the set, Access Rules and those bodies listed apart from dependents; with `cascade=true` the dependents go together and the Access Rules and those bodies stay (SL-I41) |
| 4 | otherwise | no | no: the change applies at once (`→ INCLUDED` always in one call) |

- **Also**: semantic columns already at the target are counted apart from those changed.
- **Why**: narrowing the scope right after import is a job of 1,000 columns that single edits cannot reach. Only this
  axis is bulk because the change registers nothing on the side: N semantic columns are one semantic column's work, so
  one cascade runs once over the set. Partial processing reported as success leaves unprocessed choices behind a screen
  that shows success. "Already so" and "changed" are different facts to an operator checking their choice.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerController#bulkSetColumnStatus` · `SemanticLayerService#setColumnStatuses` · `SlCascadeService#accessRulesUsing`
- **Tests**: `ExcludingAColumnAnAccessRuleUsesTest` · `SetColumnVisibilityHandlerTest` · `SlBulkColumnStatusTest`
<!-- /generated -->

#### SL-I49 · The agent changes visibility through its own tool, on the same bulk path
- **Applies to**: the admin agent changing visibility
- **Rule**: a tool separate from description editing takes one table's column list (or its complement: "keep only these
  columns") and calls SL-I48's path, with the same all-or-nothing boundary. When dependents would go, its call
  returns them and runs nothing; a person applies the change by approving the confirmation that raises, in the place of the
  operator's confirmation on the screen, and nothing the agent passes applies it (MSF-C16). The tool is a capability for initial setup, so it is
  a tool of its own, not an argument of the frequent edit tool.
- **See**: SL-C16
- **Why**: visibility is a value over a set of columns and a description a value per column; one tool for both would blur
  the contract. Excluding deletes dependents, and that deletion is not the agent's decision alone.

<!-- generated: spec-links — do not edit -->
- **Code**: `SetColumnVisibilityHandler` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `SetColumnVisibilityHandlerTest`
<!-- /generated -->

#### SL-C16 · Semantic column content edits cover only an INCLUDED semantic column's description, additivity, Notation and Display Type
- **When**: the agent edits a semantic column's content
- **If all**:
  - the semantic column is INCLUDED
  - the edit changes its description, additivity declaration, Notation **or** Display Type
- **Then**: update it on the agent's Branch
- **Otherwise**: this edit makes no change to it. EXCLUDED and DEPRECATED semantic columns never reach the agent prompt, so
  improving them means nothing; `label` is the result column name and the Column Label edit changes it (CL-I13).
- **Also**: a column's Masking (level, Masking Format, samples, policy name) and its Encryption / Decryption Key Name are
  not content edits. The same tool takes them on a semantic column of any visibility, in a call of their own, and only
  through a confirmation card (MSF-C16): the call never writes them.
- **Also**: when the operator names several columns, or asks for every column, the description, additivity, Notation
  and Display Type go in one list written to the Branch together (an upper bound per call, the rest in the next call).
  Each entry is checked on its own by the same rules as one call; the ones that pass are written and each that does not
  is named with its reason, so one wrong entry does not cancel hundreds. A rename, Masking and key names are not taken by
  the list: they are a confirmation card per column. The response names the fields written per column but not their
  text, shows a changed description's citation warnings per entry, and gives the Eval Cases to measure again once for
  all changed columns.
- **See**: SL-I49
- **Why**: which columns and tables are exposed (DDL curation) is the operator's decision; description curation is where
  automatic improvement pays. If this asymmetry breaks, the agent changes the exposure range itself and overrides the
  operator's intent. Masking and key names decide who sees a value, so a person confirms them; they apply at any
  visibility because an EXCLUDED column can still run and keeps them.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnEditHandler#handle` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `ColumnEditHandlerTest`
<!-- /generated -->

#### SL-I50 · Version write guard
- **Applies to**: every cascade-write entry point
- **Rule**: a version write guard blocks direct edits of a deployed (active) version, so changes happen only in a working
  version (`sl_version.md` main/branch). It is independent of cascades but guards each of their entries.
- **Why**: it keeps deploy → rollback safe.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService` · `SlExportImportService#importAsNewBranch` · `SlImportService#importFromDb` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `SlBulkColumnStatusTest` · `VersionWriteGuardStatusTableTest`
<!-- /generated -->

#### SL-I51 · The active main's manifest is a process cache
- **Applies to**: the serialized manifest of the active main version (versionId → manifest JSON), cached in the process
- **Rule**:
  - on the normal path the cache is safe: SL-I50 keeps edits in branches, and merge creates a **new** versionId, so old
    entries are never looked up and expire. No change inside a version ever needs invalidation
  - values on the manifest from outside the version (the dialect, schema and catalog of the DB connection a semantic
    table lives on) keep the versionId when edited, so editing or deactivating a DB connection clears the cache on the
    instance that received it. An entry also carries the fingerprint of the connection info of the DB Sources its
    semantic tables live on (the one an execution path carries, DB-I8) and is rebuilt when a query brings another, so
    the other instances of a multi-instance deployment follow the edit without a restart
  - the Column Label dictionary built from that version's semantic tables and semantic columns is cached the same way:
    for a committed main only, never for a branch and never inside a write transaction. The events above clear it with
    the manifest
  - a change to the version's own data outside the console, the operator tools and the API (a direct `UPDATE` on the meta DB)
    keeps the versionId and is invisible to quvi-data until the process restarts. Such a change must be applied on a branch
    and merged, or followed by a restart
  - the cache key is deliberately not reinforced with `updated_at` or the like. The connection info fingerprint is the
    only addition: it follows a supported edit that reaches one instance only
- **Why**: the stale state raises no error: the old Semantic Layer works normally, so it shows only as "the DB changed,
  the answer did not", one more reason direct DB edits are unsupported. A query per assembly would buy convenience only
  for a path that is not supported. The connection info edit is supported but clears only the instance that received
  it, and the fingerprint is the same one the execution path already compares, so the manifest never disagrees with it.

---

<!-- generated: spec-links — do not edit -->
- **Code**: `ActiveMainManifestCache` · `DbSourceService#evictConnectionPools` · `SemanticService#findLabelMapsByVersionId` · `SemanticService#findSemanticLayerJsonByVersionId`
- **Tests**: `DbSourceServicePoolEvictionTest` · `MainManifestCrossInstanceInvalidationTest` · `SemanticServiceLabelMapsCacheTest` · `SemanticServiceMainManifestCacheTest`
<!-- /generated -->

## 8. Use in the NL2SQL agent

### Graph → agent prompt context

```markdown
{table_list}
- AcctTransaction: account transactions                            ← semantic table: name + description, no alias
{table_schema} · GetTableSchema
AcctTransaction (physical: public.T002M235)                        ← alias, because the names differ
  - accountNumber (physical: acct_no, type: VARCHAR): account no.  ← INCLUDED semantic column with its alias
  - order_date (type: DATE): order date                            ← same name as the physical column: no alias
- expr: SUM(CASE WHEN orders.status = '01' THEN orders.amount ELSE 0 END)
  total sales of active orders                                     ← expression
```

The layout is the code's; what each line carries is SL-I3's and SL-I52's.

#### SL-I52 · What the prompt context exposes
- **Applies to**: turning the graph into the agent's prompt context, the transformed DDL the agent writes raw SQL from;
  on failure it reads the error and retries
- **Evaluation**: first matching row, top to bottom

| # | Condition | expose |
|---|---|---|
| 1 | a semantic column that is EXCLUDED or DEPRECATED | no, under neither name; a statement naming it meets SL-I69 |
| 2 | a semantic table with no INCLUDED semantic column | no, not even in `{table_list}` (SL-I73). The semantic table row and the expressions and joins on it stay in the manifest, so the edit consumer (SL-C6) still sees them |
| 3 | a join in `{table_list}` that links only tables not listed | no: joins are narrowed again to the visible semantic tables |
| 4 | otherwise | yes: semantic tables (semantic name, description; in `{table_schema}` the physical alias when it differs), INCLUDED semantic columns (semantic name with the physical alias when it differs, type, description), expressions, the join graph (SL-I3) |

- **Also**: an expression or join on an EXCLUDED or DEPRECATED column was deleted at the transition (SL-I41), since
  neither has a status field to hide it by; validation's `*_COLUMN_INACTIVE` WARN catches what escaped (SL-I65).
- **Why**: a table whose columns are all EXCLUDED has nothing to SELECT, and its name alone invites the agent to guess
  the hidden columns. The manifest keeps the table for the edit consumer, so this is a rule of every query consumer
  (SL-I73), not of the manifest; the fence at execution is SL-I69's.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSchemaBuilder#retainQueryable` · `SlVersionSerializer`
- **Tests**: none
<!-- /generated -->

#### SL-I73 · A semantic table with no INCLUDED semantic column does not exist for querying
- **Applies to**: every query consumer of a Version's semantic tables — the prompt context (SL-I52), semantic table
  retrieval and the tuning that weighs it (`semantic_layer_retrieval.md`)
- **Rule**:
  - such a semantic table is absent from all of them alike, by one decision they share; no consumer keeps a list of its
    own
  - an Eval Case whose Gold SQL reads such a table is no gold case: retrieval eval does not take
    it
  - the semantic table row, its semantic columns, and the expressions and joins on it stay, and the edit consumer still
    sees them; showing a column again brings the table back to every query consumer
- **Why**: hiding every column is how a table is put out of use without deleting it. Decided by each consumer for
  itself, the consumers would disagree on whether the table exists.

<!-- generated: spec-links — do not edit -->
- **Code**: `GoldCaseLoader#classify` · `QueryableTables` · `SemanticSchemaBuilder#hasQueryableColumns` · `TableRetrieverLoader`
- **Tests**: `JoinAdjacencyIndexLoaderTest` · `TableWithNoIncludedColumnIsAbsentFromQueryingTest`
<!-- /generated -->

#### SL-I53 · Properties of the Join Graph's serialization
- **Applies to**: the join graph inside `{table_list}`. The format is the code's; these are the properties it keeps
- **Rule**:
  - a join clause is one value: the join kind is inside `expr` (no separate kind column), and a composite stays the
    `AND`-joined fragment
  - the description: decide: sits apart from `expr` in a field of its own (this rule, §9's export example, §11's join
    editing) / is the `/* */` comments inside `expr` (SL-I21, §5)
  - a join clause appears once in the prompt; there is no join-annotation section pointing at `[n]`
- **Why**: a description mixed into the value may be quoted as a literal when SQL is generated. An index alone does not
  say what it points at, so an annotation would carry the whole `expr` again and every join clause would appear twice.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExportImportService#importedExpr`
- **Tests**: none
<!-- /generated -->

### GetTableSchema (selective view tool)

#### SL-C6 · GetTableSchema returns groups that read together
- **Applies to**: `GetTableSchema`, the on-demand detail of semantic tables whose summary (name, description, table
  mapping) the prompt carries
- **Rule**:
  - two consumers share it, the query agent before writing SQL and the agent that edits the Semantic Layer before
    editing ("what hangs on this table now"), since they ask the same question. The shape is the same and the
    amount differs: narrowing by the question applies to the query consumer only
  - there is no read per facet: one read carries a table's semantic columns, expressions and joins together
  - the agent that edits also receives each table's Access Rules and each column's Masking (level, Masking Format,
    policy name) and Encryption / Decryption Key Name, where set: the current values its confirmation cards change
    (MSF-C16). A consumer that only queries, the MCP data surface, receives none of them except that a
    table under Access Rules is marked with each rule's type and user-facing description (AS-I9)
  - the response is grouped; a group is the tables that can go into one statement:
    ```
    groups: [ { dialect, tables: [ { name, columns: [ {name, type, description} ] } ], expressions: [ … ], joins: [ … ] } ]
    ```
    A single group is unwrapped to `{ dialect, tables, expressions, joins }`. `dialect` is the grammar to query the group
    in, stated once per group, since it is a function of the group (binding → DB Source → dialect). A table and a
    column also carry the physical alias of SL-I3 when it differs; the group still names no source (SL-I55)
  - a requested table may be named by its semantic or its physical name, and the did-you-mean candidates include
    physical names. A table refused to the asker is unknown under both names
  - semantic columns: INCLUDED only
  - no document table appears in the list: documents are found with the document functions, not through a table
    (DOC-C5)
  - expressions and joins appear inside their group per SL-I54. A referenceable expression also carries `shape`
    (`value`, `condition`, `list`) and `call` (the text to write; for a list `column IN (EXPRESSION('name'))`); others
    carry neither. A referenceable expression whose body uses a table also carries `tables`: every table the calling
    SQL must have in its FROM/JOIN, including those of the expressions it calls, by the semantic table name even
    when the body is written with the physical name. A body with no table (a literal list) carries no `tables`
- **Why**: expressions and joins narrowed away from the edit consumer would be items it does not know exist, so it would
  create a duplicate or edit without seeing the current value; and meeting an expression that references a column while
  fixing that column's description is the normal path, so the read just before an edit must show all three. A
  confirmation card built without the current rules replaces them blind. On the data surface the result goes to an
  outside client, and a rule's expression or a key name there tells the fenced caller how the fence is built.
  Unwrapping keeps a layer out of a single-source
  deployment's prompt. The note catalog cannot share a statement with main DB tables, so one group would make the
  response lie. Without `tables` a call whose body uses a table the agent did not join is refused at expansion, and the
  agent learns the join only from the refusal. A physical name the agent met elsewhere (SL-I3) must find the same table,
  and a refused table must not be confirmed through its other name.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetTableSchemaHandler` · `SemanticSchemaBuilder#build` · `SemanticSchemaBuilder#filterExpressions`
- **Tests**: `AccessRulesAndMaskingReadOnlyByTheConsoleTest` · `GetTableSchemaResponseShapeTest` · `SemanticLayerSharedReadToolTest` · `SemanticSchemaBuilderExpressionCallTest`
<!-- /generated -->

#### SL-I54 · Which expressions and joins a group carries
- **Applies to**: expressions and joins in a `GetTableSchema` group, the same for every consumer
- **Rule**:
  - those that reference a semantic table of the group, judged by identifier token matching on `expr` outside its
    `/* */` comments (word boundaries, case-insensitive). An expression matches broadly (semantic table name,
    physical tableName, semantic column names, physical columns) and SQL analysis then narrows it once more; a join
    matches only the semantic table name and physical tableName
  - the set widens along calls: what an included expression calls by `EXPRESSION('name')`, and what calls it, joins the
    same group, in both directions, to the end
- **Why**: a join has no precise later step, so a shared column name (`cust_no` and the like) would pull in others' join
  clauses with nowhere to remove them. A list with no table, or an aggregate that only calls, is still needed to query
  that table. A name in a `/* */` comment is the description quoting a table, not a use of it. An intended limitation
  of text matching: a semantic table name inside a string literal is not told apart from a real reference, so such a
  join edge is carried.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionRetrievalApplier#applyScopeFilter` · `ExpressionScopeResolver` · `SemanticSchemaBuilder#filterExpressions` · `SemanticSchemaBuilder#referencesAnyToken`
- **Tests**: `ExpressionRetrievalApplierCallWideningTest` · `SemanticSchemaBuilderExpressionCallTest` · `SemanticSchemaBuilderExpressionPrefilterTest` · `SemanticSchemaBuilderJoinFilterTest`
<!-- /generated -->

#### SL-I55 · A group is its binding, and it is anonymous
- **Applies to**: grouping in `GetTableSchema` and in the prompt
- **Rule**: groups are formed by binding, not by dialect. A group carries no name and no connection coordinates, so it
  does not say which physical source it is; the one fact it exposes is "these read together". A statement crossing
  groups is refused at execution as well (`federation.md` §4 `extract`). Expressions and joins live inside a group
  because an `expr` is written in one dialect, and since a cross-source `expr` is refused at save (SL-I31), each belongs
  to exactly one group. The agent gets the curation per semantic table, not the raw DDL.
- **Why**: grouping by dialect would read as "this group fits one statement", which is false for two sources of one
  dialect. Without the read-together fact the agent cannot plan federation's extract-load sequence (`federation.md` §4
  `discover`, ADR [0103](../adr/0103-discover-exposes-read-together-groups.md)); exposure helps planning, refusal stops
  execution.

---

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSchemaBuilder#bindingKey` · `SemanticSchemaBuilder#build` · `SemanticSchemaBuilder#buildGroup`
- **Tests**: `GetTableSchemaResponseShapeTest`
<!-- /generated -->

## 9. Import / Export

### JSON Export/Import

A version's graph is exported and imported as JSON. Export (`GET /api/semantic-layer/export?versionId=`):

```json
{
  "exportedAt": "2026-03-27T12:00:00",
  "sources": [ { "ref": "s1", "dbType": "POSTGRESQL", "host": "10.0.0.5", "port": 5432,
                 "databaseName": "sales", "schemaName": "public" } ],
  "tables": [ { "name": "Orders", "sourceRef": "s1", "description": "...", "tableName": "orders",
      "columns": [ { "name": "order_date", "visibility": "INCLUDED", "type": "DATE", "label": "...",
          "description": "...", "column": "order_date", "encKey": null, "decKey": null, "additivity": null,
          "notation": null, "displayType": null, "maskLevel": "NONE", "maskFormat": null,
          "maskSamples": null, "maskPolicy": null } ],
      "physicalColumns": [ { "columnName": "order_date", "dataType": "date", "mappedType": "DATE" } ] } ],
  "expressions": [ { "name": "...", "expr": "...", "referenceable": true } ],
  "joins": [ { "expr": "LEFT JOIN Products ON Orders.product_id = Products.id", "description": "..." } ]
}
```

Import also reads an older export's keys — `models[]` for `tables[]`, `models[].elements[]` for `tables[].columns[]`
and `models[].columns[]` for `tables[].physicalColumns[]` — when the payload has no `tables`. Export writes only the
new keys. A customer keeps export files for years, and they must still load.

#### SL-C7 · How JSON import matches items
- **When**: `POST /api/semantic-layer/import-branch` imports a payload, merge style, after its sources are paired
  (`import-sources`, SL-IIMP5)
- **Evaluation**: first matching row, top to bottom

| # | Condition | update | add |
|---|---|---|---|
| 1 | a semantic table | yes, matched by name or tableName within its paired source | no |
| 2 | a semantic column | yes, matched by `column`, not by name | no |
| 3 | an expression | yes, matched by `name` | yes |
| 4 | a join | yes, matched by decide: `expr` / `name` (SL-I21) | yes |
| 5 | otherwise | no: items the format no longer has (old SMQ rules and the like) are ignored silently | no |

- **Also**: `referenceable` is exported both on (`true`) and off (`false`); on import a missing key (a file older than
  the mark) keeps the current value (off for a new item) and `false` turns it off. Old export files are read: old notation (visibility values, the join 4-tuple,
  synthesized into one `expr`) is translated into the current vocabulary, while export always writes the current
  format. An old file that carries a table's permission as one `rls` object (a where condition and a view parameter
  list) becomes a `where` rule and a `relation` rule, both MANDATORY, with the text carried as written; an `rls` the
  import cannot read leaves the table's rules as they are and warns. Items absent from the payload and the axis boundary: SL-I56 and SL-IIMP1 to SL-IIMP6 and SL-IIMP2a. An old
  file's `analysisContexts` block is not read and deletes nothing; the import's summary warns how many items were left
  out. Semantic Context travels in the SL scope (`semanticContexts`, SL-I57), where an import creates a Semantic
  Context item the version lacks (ACC-C11).
- **Why**: a file older than the referenceable mark must not turn off what an operator turned on, and off is written
  out so an import into a Branch forked from main shows the exported version's mark. Compatibility is for
  reading only, so one format goes forward. The analysis topics an old file holds have no target any more; refusing the
  file would block its semantic tables and expressions too, and dropping them silently would hide that they did not
  arrive. The old `rls` object had no enforcement level and skipped what it could not apply; MANDATORY keeps a
  moved permission from weakening, at the cost of queries refused where the old line let them through.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExportImportService#importedName` · `SlExportImportService#mergeExpressions` · `SlExportImportService#mergeJoins` · `SlExportImportService#mergeTablesAndColumns` · `SlExportImportService#skipRetiredAnalysisContexts`
- **Tests**: `ExpressionCallRulesTest` · `SlExportImportLegacyTest` · `SlImportCoverageTest`
<!-- /generated -->

### Two canonical axes — physical (target DB) vs semantic (JSON)

#### SL-I56 · The target DB owns the physical axis, the payload the semantic axis
- **Applies to**: every Semantic Layer item, and the two tools that update them
- **Rule**: JSON import and import-from-db are not competing paths but two tools for different axes:

| Axis | Items | Canonical | Written by |
|---|---|---|---|
| physical | semantic table `tableName`, `schemaName`, `dbName`; semantic column `type`, `column`; the existence of semantic tables and semantic columns; a semantic table's source comment | the target DB | import-from-db (§9 DB Introspection Import); DDL import for the semantic tables it creates, until they are verified (SL-I70, SL-I71) |
| semantic | semantic table and semantic column `name`, `label`, `description`, `encKey`, `decKey`, `maskLevel`, `maskFormat`, `maskSamples`, `maskPolicy`; semantic column `displayType`; `INCLUDED ↔ EXCLUDED`; expressions, joins | the JSON payload | JSON import (`import-branch`) |

  The semantic-axis fields of a semantic column travel with JSON export/import, version diff, merge and Branch copy, and
  import-from-db never touches them. JSON import reads a missing key as "no change" for them; an explicit `null` clears
  the key names, and an explicit `null` or empty value unsets Display Type.
- **Also**: DDL import is the one other writer of the physical axis, and only while the semantic table it created stays
  Unverified: the DDL is a claim about the target DB, not evidence of it, so import-from-db overwrites it (SL-I71) and an
  Unverified semantic table never reaches main (SL-I72).
- **Why**: an export is a copy of another environment's DB taken at some point, no evidence of the target's physical
  schema; import-from-db introspects the target itself and is. Physical authority for the payload would create ghost
  tables and columns and push validation from import time to query time (SQL analysis). The DDL holds no evidence of
  encryption (the type is just VARCHAR), so key names come from the operator; and importing an old export must not
  clear names that exist.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticColumn#update` · `SlExportImportService#mergeTablesAndColumns` · `SlImportService#addNewColumnsOnly`
- **Tests**: `SlImportServiceTest` · `SlImportSourceOfTruthTest`
<!-- /generated -->

#### SL-IIMP1 · JSON import never writes the physical axis
- **Applies to**: physical-axis facts in a JSON payload
- **Evaluation**: first matching row, top to bottom

| # | Condition | add | warn |
|---|---|---|---|
| 1 | the payload's `type` differs from the target DB's column type, compared per semantic table against that semantic table's own source (also when the Universe binds several) | no: the DB value applies | yes |
| 2 | a table or column is only in the payload | no | yes: "run import-from-db first" |
| 3 | a column is only in the target DB | no: JSON import does not stand in for physical sync | no |
| 4 | otherwise | no | no |

- **Why**: the physical axis is the target DB's (SL-I56).

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExportImportService#mergeTablesAndColumns` · `SlExportImportService#warnOnPhysicalAxisClaim`
- **Tests**: `SlImportSourceOfTruthTest`
<!-- /generated -->

#### SL-IIMP2 · On the semantic axis, absence from the payload means deactivate
- **Applies to**: a semantic-axis item of the target version that the payload does not carry, within a block the
  payload has (SL-IIMP2a) and within its coverage (SL-IIMP6)
- **Evaluation**: first matching row, top to bottom

| # | Condition | exclude | delete | warn |
|---|---|---|---|---|
| 1 | a semantic column | yes; the row stays, and the expressions and joins on its column go per SL-I41 | no | no |
| 2 | an expression that an expression the payload carries calls, directly or through others | no | no | yes: deleting it would take that caller with it (SL-I37) |
| 3 | an expression or join | no | yes | no |
| 4 | a `description` that is empty or absent | no | yes, its text store row | no |
| 5 | a Code Mapping (SL-C8) or Eval Case (SL-C9) | no | yes | no |
| 6 | a semantic table | no | no | yes: a semantic table's existence is the physical axis |
| 7 | otherwise | no | no | no (prompt, tool and responseFormat are not covered, SL-A5) |

- **Why**: the intent to delete then shows in the version diff (SL-C3) and is applied at merge. A payload that carries a
  caller but not what it calls says two things that cannot both hold; keeping the callee keeps what the payload
  states outright, where deleting would silently remove an item the import reports as added or updated.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExportImportService#cascadeLoweredColumns` · `SlExportImportService#mergeCodeMappings` · `SlExportImportService#mergeTablesAndColumns`
- **Tests**: `SlImportCoverageTest` · `SlImportSourceOfTruthTest` · `SlSurfaceExitCascadeTest`
<!-- /generated -->

#### SL-IIMP3 · JSON import never sets DEPRECATED
- **When**: a payload semantic column carries `visibility: "DEPRECATED"`
- **If all**:
  - the import is a JSON import
- **Then**: decide: refuse the import / ignore that value and warn
- **Otherwise**: —
- **Why**: DEPRECATED means physical absence (§3) and EXCLUDED means unused by meaning; only import-from-db marks
  DEPRECATED (SL-I11, SL-I47), on the import path too. Mixing them would lose for good the difference between "not in
  the DB" and "we left it out".

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExportImportService#mergeTablesAndColumns` · `SlExportImportService#parseVisibility`
- **Tests**: `SlImportSourceOfTruthTest`
<!-- /generated -->

#### SL-IIMP2a · A missing block key says nothing
- **When**: a payload lacks a block key (`tables`, `expressions`, `joins`; also `codeMappings`, `evalCases`)
- **Then**: keep that whole group: SL-IIMP2 runs only for blocks the payload has
- **Otherwise**: SL-IIMP2 applies; an empty array is a statement (deactivate all)
- **Why**: the absence of a key is no statement about that group, the same judgement as ignoring out-of-scope keys
  (SL-I58).

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExportImportService#mergeEvalCases` · `SlExportImportService#mergeImport` · `SlExportImportService#mergeTablesAndColumns`
- **Tests**: `SlImportSourceOfTruthTest`
<!-- /generated -->

#### SL-IIMP4 · Within its coverage a payload declares the whole state
- **Applies to**: what a payload means within the coverage it declares (SL-IIMP5, SL-IIMP6)
- **Rule**: within that coverage a JSON that holds only part of the state is indistinguishable from "deactivate the
  rest", so a partial export there causes SL-IIMP2's mass EXCLUDED demotion. The admin UI warns of this before every import. Demotion keeps rows, so a semantic column comes back by setting it INCLUDED again; the dependents
  removed with it do not.
- **Why**: only a full-state reading lets absence express deletion (SL-IIMP2).

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExportImportService#mergeTablesAndColumns`
- **Tests**: `SlImportSourceOfTruthTest`
<!-- /generated -->

#### SL-IIMP5 · A payload declares the sources it covers
- **When**: a payload is exported, and imported into a Universe
- **Rule**: export carries the source list and each semantic table's source, as **connection coordinates** (dialect,
  address, port, database, SID, schema), never the composed connection label (DB-I9). Import pairs a payload source with a
  binding of the target Universe automatically only when the coordinates match exactly; otherwise the operator pairs
  it. There is no approximate matching. Once paired, semantic table matching happens only within that source.
- **Why**: the URL is a dedup decision over the whole catalog and changes when an unrelated connection is added (DB-I9).
  Same-named tables of different sources must be renamed at registration (SL-I4), after which the payload's old name
  exactly fits a semantic table of *another* source; without narrowing to the source, that fit counts as a successful
  update and every column of that semantic table missing from the payload is demoted. Export/import mostly moves across
  deployments, where coordinates usually differ, and attaching to "a similar source" is that same accident.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExportImportService#mergeTablesAndColumns` · `SlPayloadSourceResolver#describe` · `SlPayloadSourceResolver#resolve`
- **Tests**: `SlImportCoverageTest` · `SlPayloadSourceResolverTest`
<!-- /generated -->

#### SL-IIMP6 · Dispositions only within the covered range
- **Applies to**: SL-IIMP2's dispositions
- **Evaluation**: first matching row, top to bottom

| # | Condition | keep | warn |
|---|---|---|---|
| 1 | the payload's sources are all of the target Universe's sources (a full declaration) | no: SL-IIMP2 applies throughout | no |
| 2 | the payload declares no coordinates and the target has one source (a full declaration: it cannot be partial) | no | no |
| 3 | the payload declares no coordinates and the target has several sources | yes: it is not a full declaration and covers no source | no |
| 4 | a partial declaration, and the item's source, derived from the semantic tables it references, is covered | no: SL-IIMP2 applies | no |
| 5 | a partial declaration, and the item has no derivable source: an expression referencing no semantic table, a Code Mapping (a Column Hint carries no source), an Eval Case | yes | yes |
| 6 | otherwise | yes: outside the coverage | no |

- **Also**: expressions and joins store no source; it is derived from the semantic tables they reference, and SL-I31
  guarantees the derived value is always one.
- **Why**: in a partial declaration the absence of an item outside its sources is no intent to deactivate but no
  statement, SL-IIMP2a's judgement moved down from block to source. Where the axis cannot be split, keeping beats
  deleting because reversibility differs: a remaining item can be deleted by the operator on screen, while a deleted
  one has no way back.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExportImportService#coverageOf` · `SlExportImportService#mergeExpressions` · `SlExportImportService#mergeTablesAndColumns`
- **Tests**: `SlExprSourceResolverTest` · `SlImportCoverageTest`
<!-- /generated -->

#### SL-C8 · `codeMappings` is the version's Code Mapping
- **Applies to**: the `codeMappings` block of an SL export/import
- **Rule**: export carries the version's Code Mapping. Import reads the block as the full declaration of the target
  branch's Code Mapping: add or update (overwrite) by Column Hint, and delete mappings the payload lacks (SL-IIMP2; none
  in a partial declaration, SL-IIMP6). No block, no change (SL-IIMP2a), so an old export file leaves Code Mapping alone.
  The shape is Code Mapping's own Export/Import JSON: manual values only, auto values announced as
  `autoValueCount`, no assignees (`code_mapping.md` §5).
- **Why**: Code Mapping's definitions and manual values live on the version axis (CM-I1). The payload once left it out
  because Code Mapping was off the axis and one import into a branch changed the running dictionary **before** any
  merge. Now import writes only the new branch's rows, the change shows in the diff and reaches main only by an approved
  PR, so "experiment on a branch, merge if it works" holds here too. That is also why deleting is on by default, unlike
  Code Mapping's own import: what is deleted shows in the diff, and a person sees it before main does.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingPortabilityService#export` · `CodeMappingPortabilityService#importJson` · `SlExportImportService#mergeCodeMappings`
- **Tests**: `CodeMappingPortabilityTest`
<!-- /generated -->

#### SL-C9 · `evalCases` is the version's Eval Cases
- **Applies to**: the `evalCases` block of an SL export/import
- **Rule**:
  - export carries the version's Eval Cases. Import reads the block as the full declaration of the target branch's Eval
    Cases and **overwrites**: pairing by `caseKey` first, else by the question text. A paired Eval Case keeps its row,
    number and run history while every field the diff sees (question, gold SQL, comparison settings, tool caps…) takes
    the file's value; an unpaired file item is added as a new Eval Case; an Eval Case the payload lacks is deleted
    (SL-IIMP2; none in a partial declaration, SL-IIMP6). No block, no change (SL-IIMP2a)
  - gold's execution source travels by the same source handle as semantic tables (`goldSourceRef`); a handle with no
    pair in the target Universe clears the execution source, so it runs on the source the Semantic Layer resolves rather
    than being graded on another
  - a newly added Eval Case gets a new key and does not take the file's `caseKey`
  - export writes the JSON-valued fields (`altGoldSqls`, `followUpTurns`, `turn0Trajectory`) as JSON values (an array
    of `{sql, reason}` objects, an array of turn objects, an object), not as JSON text inside a string; a stored value
    not in that shape (the old array-of-strings alternative Gold) goes out as its text. Import takes them as JSON text
    in the field's shape, or as the JSON value itself in the shape export writes, which is stored as its JSON text; a
    value equal as JSON to the stored one is no change. Any other value is not taken: that one field keeps the Branch's
    value (none for a new Eval Case) and the import warns with the item's position in the file
  - the admin UI asks for confirmation of the overwrite before importing a file that holds `evalCases`
- **Why**: Eval Cases live on the version axis, their changes show in the diff and reach main only by an approved PR, as
  for Code Mapping. Gold must travel with the definitions so that a Semantic Layer moved to another environment is
  measured by the same standard. A new key keeps keys from another Universe out of what keys group (comparison between
  runs, case history). A value stored in a shape no reader takes vanishes without a word, from editing and from
  grading alike, so it is held back at the door where the file can still be fixed. An array of strings is how JSON text
  broken into characters arrives, and it cannot be told from the old array-of-strings shape of alternative Gold, so as
  a value only the shape export writes is taken. JSON text inside a string is what people and scripts editing the file
  between networks break — they handle it as the array it holds (an alternative Gold walked as a string arrived as an
  array of its characters) — so export does not hand them a string to break.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCasePortabilityService#importCases` · `EvalCasePortabilityService#toPayload` · `SlExportImportService#mergeEvalCases`
- **Tests**: `EvalCaseImportJsonFieldShapeTest` · `EvalCasePortabilityTest`
<!-- /generated -->

#### SL-A3 · Tools notice only part of what an operator can delete
- **Applies to**: deletions that reach merge
- **Rule**: an operator deletes semantic tables, semantic columns and expressions *directly* by branch edits (§7 delete
  cascade), and the deletions reach merge as diff `DELETED`. SL-IIMP1 to SL-IIMP6 and SL-IIMP2a define only the range a
  tool notices on the operator's behalf.
- **Why**: direct deletion is the means; what a tool notices is help on top of it.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticLayerService#deleteColumn` · `SemanticLayerService#deleteExpression` · `SemanticLayerService#deleteTable` · `SlVersionDiffApplyService`
- **Tests**: none
<!-- /generated -->

#### SL-A4 · Branches are not told apart by origin
- **Applies to**: branches made by import and branches edited by hand
- **Rule**: both follow the same rules, which split by which tool was called, not by which branch it is; a branch carries
  no origin flag.
- **Why**: the rules belong to the tool, so a flag on the branch would decide nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `LayerVersion` · `SlExportImportService#importAsNewBranch`
- **Tests**: none
<!-- /generated -->

#### SL-A5 · Prompt, tool and responseFormat are not SL-IIMP2's targets
- **Applies to**: `prompts`, `tools`, `responseFormats` absent from a payload
- **Rule**: their absence is not read as intent to deactivate.
- **Why**: an SL payload declares the full state of Semantic Layer resources, not of context, and SL-I57 separates the two
  as different forms altogether.

<!-- generated: spec-links — do not edit -->
- **Code**: `GlobalScopePortabilityService#mergePrompts` · `GlobalScopePortabilityService#mergeResponseFormats` · `GlobalScopePortabilityService#mergeTools`
- **Tests**: none
<!-- /generated -->

### Export/Import scope — SL vs Global

#### SL-I57 · Export and import separate the SL scope from the Global scope
- **Applies to**: export/import payloads

| Scope | Keys | Stored per |
|---|---|---|
| SL | `tables`, `expressions`, `joins`, `codeMappings`, `evalCases`, `documentQueries`, `semanticContexts` | version, isolated per Universe |
| Global | `prompts`, `tools`, `responseFormats`, `customContexts`, `pipelineNodes`, `settings` | version (SV-I1) |

- **Rule**: a `scope` parameter (`SL` / `GLOBAL` / `ALL`, as `?scope=`; endpoint default `ALL`, the backward-compatible
  full export/import) separates the two forms. An SL-scoped export carries no Global key, and a Global-scoped export no
  SL block key. The admin UI offers only two forms, SL (default) and Global, so through the UI a mixed file can be neither
  made nor imported. `settings` (the version's settings, SV-I18) moves as one block: a payload without it leaves the
  receiving version's settings as they are, as SL-A5 holds for `prompts`, `tools` and `responseFormats`; a payload with
  it replaces them whole, and an item the block does not carry returns to the product default.
  - a universe-owned custom context item goes out in exactly one block: Semantic Context (ACC-I24) in
    `semanticContexts`, every other item in `customContexts`. A Global import still reads Semantic Context from
    `customContexts`, as a file exported before the split carries it there.
  - an SL-scoped import skips a `semanticContexts` row whose own placement does not make it Semantic Context,
    with a warning naming it, before looking for a match.
  - the node wiring block keeps the key `pipelineNodes` after the Pipeline → Agent rename: export files customers
    already hold carry it, and a file whose wiring key is not read imports with no wiring and no warning.
- **Why**: the two say different things: what a Universe's data is, and which instructions the agent runs on. Mixed in one
  payload, an import meant to move the Semantic Layer would also replace the receiver's instructions, and with the merge
  that change would hit every question in the Universe. When the Global main was one deployment-wide row, the mix spread
  to every service on the same DB; that model went with the move onto the version axis (isolation by rows,
  `sl_version.md` §5), the blast radius is now the Universe, and the reason to separate stands. Semantic Context
  falls on the Semantic Layer side of that line: Semantic Layer descriptions cite its Skills by name and it is
  written on the Semantic Layer screen, so an SL file without it arrives with its citations broken. Carried in
  both blocks, a full import would write the same item twice; a row that is not Semantic Context is refused on
  the SL side so an SL file cannot overwrite another agent's instructions under that name.

<!-- generated: spec-links — do not edit -->
- **Code**: `CustomContextPortabilityService#export` · `CustomContextPortabilityService#merge` · `ExportScope` · `SlExportImportService#exportVersion`
- **Tests**: `SemanticContextTravelsInTheSlScopeTest` · `SlExportScopeTest`
<!-- /generated -->

#### SL-I58 · Import ignores keys outside its scope, a whole group at a time
- **When**: an import runs with a scope
- **If all**:
  - the payload carries a key outside the scope (`prompts` in an SL-scoped import, `tables` in a Global-scoped one)
- **Then**: keep that group: the scope itself stops the group's merge from being called, instead of a guard that does
  nothing when the key is absent
- **Otherwise**: the group merges
- **Why**: a key-absence guard would let a mixed payload change what the scope excludes.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExportScope` · `SlExportImportService#mergeImport`
- **Tests**: `SlExportScopeTest`
<!-- /generated -->

### DB Introspection Import

Tables and columns are introspected from the real DB schema to create semantic tables:
`POST /api/semantic-layer/import/preview` (preview: NEW/UPDATE/UNCHANGED), `POST /api/semantic-layer/import` (execute).

#### SL-I59 · One introspection request targets one source
- **Applies to**: import-from-db requests
- **Rule**: when a Universe binds several sources, one import covers them all and splits the selection into one request
  per source. Same-named tables in different sources, or in different schemas of one source, are no physical collision
  but collide in semantic names, resolved by refusing the registration and asking for a name (SL-I4).
- **Why**: each request's source coordinate must be derived from the version (SL-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticTablePhysicalTables#find` · `SlImportService#resolveSourceCoordinate`
- **Tests**: `SlImportOtherSchemaTest` · `SlImportServiceTest`
<!-- /generated -->

#### SL-I60 · Stored names keep the original spelling; only comparison folds case
- **Applies to**: the names import-from-db stores and compares
- **Rule**: stored values (a semantic column's `column`, a semantic table's `tableName`) keep the original spelling;
  lowercase normalization lives only in comparison (matching existing columns, duplicate detection, drift set
  comparison, request filters).
- **Why**: lowering storage would make generated SQL point at missing columns in DBs that keep case through quoting;
  not folding comparison would make every re-import create duplicate semantic columns in DBs with uppercase catalogs.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticTablePhysicalTables` · `SlImportService#buildExistingColumnSet` · `SlImportService#findStaleColumns`
- **Tests**: `SlImportServiceTest`
<!-- /generated -->

#### SL-I61 · What import-from-db writes into new and existing semantic tables
- **Applies to**: semantic tables and semantic columns import-from-db creates or updates
- **Rule**:
  - names are the originals, so every semantic table and semantic column is unwrapped right after import (SL-I1); new
    columns enter INCLUDED (SL-I10)
  - an existing semantic table (matched by tableName) gets only its new columns; existing semantic columns keep their
    description, visibility and wrapping name
  - DB comments are the source of truth for the descriptions of new entries: a table comment becomes the semantic
    table's description, a column comment the semantic column's. An existing description is kept. The two directions are
    symmetric; propagating only one is code drift
- **Why**: the description is the Semantic Layer's core value (§1). Where the DB team already wrote the business meaning
  into comments, nobody retypes it, and the quvi operator shares the work of descriptions with the DB team.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticColumn` · `SemanticTable` · `SlImportService#addNewColumnsOnly` · `SlImportService#importFromDb`
- **Tests**: `SlImportServiceTest`
<!-- /generated -->

#### SL-I62 · Where table comments and columns come from
- **Applies to**: the DB facts an import uses
- **Rule**:
  - table comments: the caller sends those it got when loading the table list as `tableComments` (tableName →
    comment), and the server then does not ask the DB (every picked table counts as seen; a missing entry is a table
    without a comment). Without them the server queries the DB
  - columns: only what the server received from the DB, never from the request body. Import reuses the columns preview
    queried for the same table within 5 minutes (exactly as previewed; an empty result is not reused)
  - the 5 minutes is a provisional value with no measurement behind it, assuming the time between checking a preview and
    starting the import. It is to be set again from real query times gathered by the `SLOW INTROSPECTION` signal
    (`observability.md` §4); until then no other rule cites it as a basis
- **Why**: rescanning the whole schema for list, preview and import would triple the wait on a customer account with a
  slow schema. Columns must come from the DB because import deprecates vanished columns and cascade-deletes their
  dependents.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlImportRequest` · `SlImportService#PREVIEWED_COLUMNS_TTL` · `SlImportService#buildTableCommentMap` · `SlImportService#loadColumnsForImport` · `SlImportService#loadColumnsForPreview`
- **Tests**: `SlImportServiceTest`
<!-- /generated -->

#### SL-I63 · The source comment records which DB comment a description was written from
- **Applies to**: semantic table and semantic column descriptions and the DB comments they start from
- **Rule**:
  - a description starts from the DB comment but serves another purpose (the comment is the DB team's memo, the
    description the meaning the agent reads), so the two diverging is normal and they are never synced. Instead import
    records the comment text it saw, per semantic table (one table comment plus one per column): the source comment
  - comment drift is a recorded source comment that differs from the DB's current comment. Like DDL drift it is detected
    only at import: preview shows per item the previous comment, the current comment and the current description, and a
    table whose only change is its comment is classified UPDATE. The comparison is between trimmed originals
  - execution moves only the source comment to the current value and never touches the description; preview offers no
    second write such as "adopt the comment as description" (UX-I1)
  - a semantic table without a record raises no drift and is filled silently (semantic tables imported before source
    comments existed: the first re-import is the baseline). In a semantic table with a record, a missing column entry
    reads "there was no comment then": the unit of having a record is the semantic table. Preview counts such semantic
    tables and lets import run even with no other change. There is no bulk migration for existing deployments
  - it lives on the version axis: it follows version copies and shows in diffs as the semantic table's `sourceComments`
    field
  - it is on the physical axis (SL-I56): canonical in the target DB and written only by import-from-db. JSON export does
    not carry it and JSON import does not write it
  - the agent is not given it; the one canonical meaning the agent reads is the description
- **Why**: whether two texts now say different things cannot be judged by string, and the editor is the one place that
  edits a description. A semantic table description is cut at 4000 bytes, so comparing against the cut value would read
  every long comment as drift. Blocking an import with no other change would leave unchanged tables without a baseline
  forever. It shares the description's lifetime; import runs only on a branch, so the merge review becomes a second
  place to see "the comment changed, the description did not", and past main versions are the comment history. A copy
  taken from another environment is no evidence of what this DB's comment was.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlImportService#commentChanges` · `SlImportService#recordSourceComments` · `SlVersionDataCopyService` · `TableSourceCommentHelper`
- **Tests**: `SlImportSourceCommentTest` · `SlSourceCommentVersionCarryTest`
<!-- /generated -->

#### SL-I64 · Semantic-table-level drift is only flagged
- **Applies to**: Semantic Layer semantic tables whose physical table the DB no longer shows
- **Rule**:
  - import execution walks only the tableNames the operator picked, so a vanished table never becomes a candidate.
    Detection belongs to the table-list step of Import Tables from DB, which already has the DB's table list
    (introspection) and the version's semantic tables: intersecting them (a) marks the tables already linked, and (b)
    flags semantic tables the DB does not show as drift
  - comparison is only between semantic tables of the same source, and within it a semantic table is a drift candidate
    only when its `schemaName`/`dbName` equals the loaded schema or catalog; an empty one is the source's default
    schema or the connection's catalog. An empty table list or a failed semantic table query computes no drift
  - disposition is not automated: the operator deletes the semantic table on a branch, and the deletion flows as
    `DELETED` in the merge diff (§7). Only the semantic column axis is demoted automatically, which a demotion makes
    reversible
  - marking semantic tables DEPRECATED automatically would need an inactive state for semantic tables (a new column). It
    is on hold, and given the false-positive causes it would not suffice on its own
  - Drift Watch flags vanished tables too, on its schedule and with the same narrowing (SL-I67); the import's flag stays, because it
    reads the DB at the moment the operator imports
- **Why**: with about 100 candidates, finding the already-linked ones by eye was the real bottleneck, and the flag
  comes at the same cost. A semantic table has no inactive status, and above all "not visible" is not "deleted": revoked
  permissions, another schema or catalog and a rename all look the same. Another source's semantic tables missing from
  this list is normal, and reading it as drift would make that whole source look gone; sources can share schema and
  catalog names, so the narrowing alone cannot tell them apart. Not reading a failed query as "everything deleted"
  matches import-from-db's best-effort introspection.

---

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `PhysicalTableListingTest` · `SchemaSyncSourceScopeTest`
<!-- /generated -->

### DDL Import — before the DB is reachable

`POST /api/semantic-layer/import/ddl/preview` (preview: NEW/EXISTS per table, refusals) and
`POST /api/semantic-layer/import/ddl` (execute) take a DB Source, an optional schema and the DDL text.

#### SL-I70 · What DDL import takes and refuses
- **Applies to**: each statement and each table of one DDL import, on a writable Branch
- **Evaluation**: first matching row, top to bottom

| # | Condition | add | refuse |
|---|---|---|---|
| 1 | any statement defines a view, defines a table by a query (`CREATE TABLE … AS SELECT`), or defines a table with no column list; the DDL defines one table twice, or one column twice in a table | no | yes: the whole import, naming each statement by its position |
| 2 | a semantic table already points at that physical table (SL-I6), whether it came from the DB or from DDL | no: keep it as it is | no |
| 3 | the semantic name the new semantic table would take is taken (SL-I4, the same check as import-from-db) | no | yes: the whole import |
| 4 | otherwise | yes: mark the semantic table Unverified; its columns enter INCLUDED with the DDL's spelling, types mapped as import-from-db maps the DB's, and comments as descriptions | no |

- **Also**:
  - only `CREATE TABLE` and `COMMENT ON TABLE/COLUMN` are read; any other statement (index, sequence, grant, alter) is
    skipped and counted in the preview. Inside a table, constraints, indexes and storage clauses are not read
  - the place: a qualified name in the DDL gives the schema (two parts) or the database and schema (three parts);
    otherwise the schema the request names; otherwise the source's default
  - no source comment record (SL-I63) is written: nothing was read from the DB
- **Why**: on a first install the table specification often arrives before the connection works, and the Semantic Layer
  and what the agent is given can be built and tested meanwhile. A body (a view, a query) would make the Semantic Layer a
  view engine whose rows and calculations the agent cannot see (ADR [n08x34](../adr/n08x34-semantic-tables-from-ddl-stay-unverified-until-import-from-db-sees-them.md)),
  so only names and types are taken. A partial import would leave no one able to say where the specification and the
  Semantic Layer differ, so a refusal stops the whole import. An existing semantic table is kept because rewriting the
  physical axis is import-from-db's.

<!-- generated: spec-links — do not edit -->
- **Code**: `CreateTableDdl#parse` · `SlDdlImportService#importDdl` · `SlDdlImportService#preview`
- **Tests**: `CreateTableDdlTest` · `UnverifiedSemanticTableTest`
<!-- /generated -->

#### SL-I71 · import-from-db verifies an Unverified semantic table
- **When**: import-from-db reads the physical table an Unverified semantic table points at
- **If all**:
  - the read returned columns (an empty read is refused for every existing semantic table)
  - the DB's spelling of the table is known: the table list gives one table of that name (compared case-folded), or one
    spelled exactly as requested. `tableComments` in the request counts as that list (SL-I62)
- **Then**: verify: the semantic table's `tableName` and each semantic column's `column` that matches a DB column
  (compared case-folded, SL-I60) take the DB's spelling, and their types the DB's; a semantic name equal to the old
  spelling follows the new one. Then the import goes on as for any existing semantic table: columns only the DB has are
  added (SL-I61) and columns only the DDL had are deprecated (SL-I11)
- **Otherwise**: no verification; the semantic table stays Unverified, and preview and import are refused with the reason
- **Also**: nothing else verifies. Drift Watch reads main, which holds no Unverified semantic table, and no edit clears
  the mark; deleting the semantic table is the other way out.
- **Why**: the DDL's physical axis is a claim and the DB is the evidence (SL-I56). Keeping the DDL's spelling would leave
  names that do not exist in a DB that keeps case through quoting, which is why this overrides SL-I61's "existing
  semantic columns keep" for the physical fields only. Columns can be read under another spelling than the DB's, and a
  wrong spelling once verified is never corrected, because only an Unverified semantic table is verified.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticTable#clearUnverified` · `SlImportService#importFromDb`
- **Tests**: `SlImportVerifiesUnverifiedTableTest`
<!-- /generated -->

#### SL-I72 · Main holds no Unverified semantic table
- **When**: a merge is about to commit a new main: a whole merge, a partial merge, or the first-import installation flow
- **If all**:
  - the new main, after the branch's changes are applied, holds an Unverified semantic table
- **Then**: refuse the merge, naming those semantic tables
- **Otherwise**: no refusal
- **Also**:
  - the check reads the new main after applying, so what dependency expansion carried in is covered and no merge path
    goes around it. The PR review lists the same semantic tables among its blockers, so a person is told before attempting
    the merge
  - Unverified rides the version axis (copy, diff, apply; SV-I15), so a Branch keeps it across fork and rebase. JSON
    export does not carry it
- **Why**: main is what chat reads; an Unverified name would reach a user as a DB error. More: a pasted DDL cannot tell a
  real table from one that never existed, and only the DB can. Refusing main makes every Unverified semantic table either
  become an ordinary one or stay on a Branch, so an invented table cannot harden into a feature.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlMergeService#merge` · `SlReviewService#status` · `UnverifiedTables#rejectIfAny`
- **Tests**: `UnverifiedSemanticTableTest`
<!-- /generated -->

### Drift Watch — a scheduled read that flags

#### SL-I67 · What Drift Watch flags, and when
- **Applies to**: each run of Drift Watch, for each Universe that turned it on and each DB Source it binds and did not leave out
- **Evaluation**: first matching row, top to bottom, per semantic table, semantic column or source comment of the
  Universe's main

| # | Condition | flag |
|---|---|---|
| 1 | the DB Source's read failed, or listed no tables | no; existing flags of that DB Source stay as they are |
| 2 | the semantic table's schema or catalog is set and is not one the read covered | no |
| 3 | the semantic table's physical table is absent from the read, for the second read in a row **or** more | yes, `TABLE_GONE` on the semantic table; its semantic columns are not judged |
| 4 | the semantic column is INCLUDED **or** EXCLUDED and its physical column is absent from its table's read, for the second read in a row **or** more | yes, `COLUMN_GONE` on the semantic column |
| 5 | the semantic table has a source comment record (SL-I63) and the DB's current comment of the table or of a column differs from the recorded one | yes, `COMMENT_CHANGED` on the semantic table or semantic column |
| 6 | otherwise | no; a flag that was open resolves |

- **Also**:
  - a run starts on the deployment's schedule (one period for the deployment), **or** at once when an operator turns a
    switch on: the Universe's, or that of a DB Source it had left out. Runs on all instances share the scheduler lock, so
    one run reads at a time; a run that cannot take the lock does not start, and a Universe not read since a switch was
    turned on is read by the next scheduled run whatever its period
  - a fix closes its flags without waiting a period, by a **re-judge**: the same comparison against main, for some
    semantic tables only, that closes what it no longer sees (row 6) and nothing else. It raises no flag, adds no read in
    a row and is not a run (the last read stays). It shares the scheduler lock. Two things start one:
    - import-from-db, with the tables and columns it has just read, for the semantic tables of main that point at them.
      Import writes on a Branch, so this closes only what the DB itself took back
    - a merge into main (a Pull Request's, whole or partial, or a direct one) **or** a revert, both of which make a new
      main, for the semantic tables that carry an unresolved flag and whose table, columns, their visibility or source
      comment record the new main changed: it reads those tables from the DB again and compares them with the new main.
      A flagged semantic table the new main no longer has closes without a read
  - the comparison is against main: the definitions the agent reads. A Branch is not compared
  - a DEPRECATED semantic column is not judged: it already says "not in the DB"
  - comparing comments follows SL-I63 (trimmed originals; a semantic table without a record raises nothing). A read that
    returns no comment at all for a table whose record holds some is taken as a failed comment read, not as every
    comment removed
  - a table whose columns could not be read is not judged below the table (rows 4 and 5); a DB Source left out is not read.
    Their flags stay as they are. Flags of a DB Source the Universe no longer binds are dropped
  - the period is measured per Universe from its last run, so the number of instances does not change how often a DB is read
- **Why**: "not visible" is not "deleted": revoked permissions, another schema or catalog and a rename all look the same
  (SL-I64). A failed read is not "everything deleted", and one miss is held until the next read, which costs one period
  of delay and saves a night of flags from a permission revoked for a moment. A read that returns a comment has seen
  the column, so a comment change needs no second read. Comparing against main flags what the agent is being given now.
  The person who turns it on comes straight back to see what it found, so the first read does not wait a period; after
  that no one needs a read on demand, and one read on demand could not raise a vanished table or column anyway. A fix
  reaches main only by merge, so a re-judge at import alone would leave the fixed flag open until the next period; the
  merge re-reads only what it changed and still carries a flag, so the DB load follows a person's merge, not the
  Universe's size. A re-judge only closes because one read cannot raise a vanished table or column, and a re-judge that
  raised would make the import or the merge, not the schedule, decide how often a DB is read.

<!-- generated: spec-links — do not edit -->
- **Code**: `DriftDetector#observe` · `DriftRejudge` · `DriftWatchRunner#due` · `DriftWatchRunner#onTurnedOn` · `DriftWatchService#rejudge` · `DriftWatchService#saveSettings` · `DriftWatchService#scan`
- **Tests**: `DriftDetectorTest` · `DriftRejudgeTest` · `DriftWatchFirstReadTest` · `DriftWatchRunnerDueTest` · `DriftWatchServiceTest`
<!-- /generated -->

#### SL-I68 · Drift Watch changes nothing in the Semantic Layer
- **Applies to**: Drift Watch's runs and its flags
- **Rule**:
  - a run and a flag write no semantic table, semantic column, expression, join or version. Demotion is import-from-db's
    (SL-I11); a fix is made on a Branch by an operator or by the agent and reaches main by merge
  - a flag closes only when a read or a re-judge no longer sees it on main (SL-I67 row 6); nothing hides an open flag. A
    `COMMENT_CHANGED` closes by one of two decisions, both import-from-db of that semantic table on a Branch, because
    the source comment record is on the version axis and import alone writes it (SL-I63): **adopt** — the description
    is also set to the new comment — or **keep** — import alone, which moves the record to the DB's current comment and
    leaves the description; the flag raises again only if the DB comment changes again
  - it is off by default per Universe. Turning it on and leaving a DB Source out are the operator's: the Universe
    Admin and the System Admin. They are not on the Version axis and take effect at once
  - flags and the last read are kept per Universe; they are not exported or imported with the Semantic Layer
- **Why**: an automatic trigger that changes state is SL-I11's risk; one that only flags is not. Reading a customer DB
  on a schedule puts load on that DB, so turning it on is a decision a person answers for, per Universe because
  Universes differ in how close their definitions must stay to the DB. The flags describe the DB now, not a version,
  so they follow neither Branch nor merge. A hidden flag resolved nothing: the agent went on reading a column the DB
  no longer has, or a comment change stayed undecided. Keep needs no operation of its own, since import already moves
  only the record (SL-I63), and it lands on main through the same merge review as adopt.

<!-- generated: spec-links — do not edit -->
- **Code**: `DriftWatchService` · `DriftWatchStore` · `SlDriftWatchController`
- **Tests**: `DriftRejudgeTest` · `DriftWatchServiceTest` · `DriftWatchSettingAreaTest` · `RetiredDriftIgnorePurgeTest` · `SlImportSourceCommentTest`
<!-- /generated -->

## 10. Validation

Validation checks a version for the issues SL-I65 lists. It runs where the Semantic Layer changes, never on request:
a save refuses what SL-I65 refuses at save and warns about citations (SL-I33), a delete previews what it takes and
keeps (SL-I43), and an import or a merge reports the issues it brings (SL-C14). The expression check is an AST syntax
check plus a best-effort lookup of its column references among semantic columns; the join check is no fixed-field
check (a join is only `expr` and its description, with no from/to or left/right fields) but parses `expr` and
cross-checks its references like an expression's.

#### SL-I65 · Validation issues and their severity
- **Applies to**: every issue validation reports, and the save gates of join and expression create/edit that
  share its cross-check
- **Evaluation**: first matching row, top to bottom

| # | Condition | flag | refuse |
|---|---|---|---|
| 1 | a reference to an unknown semantic table (`*_TABLE_NOT_FOUND`) or a known semantic table's missing column (`*_COLUMN_NOT_FOUND`) | ERROR | yes, at save (SL-I22) |
| 2 | a semantic table's semantic name equals another semantic table's physical table name (`TABLE_NAME_SHADOWS_PHYSICAL_TABLE`) | ERROR | yes, at save (SL-I5) |
| 3 | a call with nothing to point at (`EXPRESSION_CALL_BROKEN`), a call whose folded name two or more expressions hold (`EXPRESSION_CALL_AMBIGUOUS`), a call to an expression not referenceable (`EXPRESSION_CALL_NOT_REFERENCEABLE`), a cycle or more than 3 levels (`EXPRESSION_CALL_CYCLE`), a referenceable body that cannot be called (`EXPRESSION_REFERENCEABLE_INVALID`) | ERROR | yes, at save (SL-I27) |
| 4 | a column referenced by a join, an expression or an Eval Case's Gold SQL exists, but its semantic column is EXCLUDED or DEPRECATED (`JOIN_COLUMN_INACTIVE`, `EXPRESSION_COLUMN_INACTIVE`, `TEST_COLUMN_INACTIVE`) | WARN | no |
| 5 | over every table, column, expression and join description (SL-I33): a name written uncited (`DESCRIPTION_UNCITED_NAME`, one line per description), a citation of something absent (`DESCRIPTION_CITATION_BROKEN`), a citation of a column off the query surface (`DESCRIPTION_CITATION_INACTIVE`) | WARN | no |
| 6 | a join, an expression or an Eval Case's Gold SQL cannot be read: a join's or an expression's fragment carries a citation outside a comment or an unclosed comment, it does not parse (`JOIN_PARSE_ERROR`, `EXPRESSION_PARSE_ERROR`, `TEST_PARSE_ERROR`), or the analysis itself fails (`ANALYSIS_FAILED`). Its references are not checked. A join or an expression that reads fine but reads tables of two or more sources (SL-I31) or uses what its dialect lacks (SL-I74) is reported under the same `JOIN_PARSE_ERROR` / `EXPRESSION_PARSE_ERROR`, its references checked | ERROR | yes, at save, for a join or an expression; no, for Gold SQL |
| 7 | a column under a qualifier that is neither a table the fragment brings in nor a catalog semantic table (the consuming query's correlated alias, SL-I22 row 2) is in no semantic table of the catalog (`*_COLUMN_NOT_FOUND`) | WARN | no |
| 8 | otherwise | none | no |

- **Also**: NOT_FOUND (absent from the catalog) and INACTIVE are distinct. `*_COLUMN_NOT_FOUND` is ERROR under a known
  semantic table (row 1) and WARN under a correlated alias (row 7); its message names the qualifier. A description
  issue's place is told by the issue's `entityKind` (TABLE, COLUMN, EXPRESSION, JOIN), not by a type prefix.
- **Why**: the ERRORs the save gates block remain only where a path bypassed them (a JSON import, a branch merge, and
  branches each clean that collide only when combined), and a call left behind is refused at every execution. Inactive
  stays WARN because what reaches it is the residue the cascade (SL-I41) could not take: catalogs that came in without
  the edit path, and Eval Case Gold SQL, which never follows the Semantic Layer (SL-I45). That residue is already
  stored, and an ERROR would block the very save that fixes it, closing the only way to clean up. What had to go went at
  the transition; what remains is for a person to delete or repoint. What cannot be read is ERROR because none of its
  references can be checked, yet a join or an expression still reaches the agent as written. A correlated alias only
  warns: the consuming query decides what the alias is, so a column missing everywhere is a likely typo, not a proof.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlValidationService#collectReferenceIssues` · `SlValidationService#validateVersion` · `ValidationIssue`
- **Tests**: `ExpressionCallRulesTest` · `SlValidationDescriptionCitationTest` · `SlValidationInactiveReferenceTest` · `SlValidationMissingColumnRejectionTest`
<!-- /generated -->

#### SL-I66 · Validation informs and never blocks runtime
- **Applies to**: validation
- **Rule**: violations do not stop runtime behaviour (the DB engine validates raw SQL itself). It is a separate axis from
  refusal at save: validation reads what is stored and reverts nothing. The inactive WARN is an observation of a path that
  bypassed a transition, not the transition's normal outcome, and the operator decides whether to clean up by hand; it
  deletes nothing automatically.
- **Why**: validation's job is to tell the operator about catalog consistency.

---

<!-- generated: spec-links — do not edit -->
- **Code**: `SlValidationService#validateVersion`
- **Tests**: none
<!-- /generated -->

#### SL-C14 · Import results and merge previews report the validation issues they bring
- **When**: Import Tables from DB, Import from DDL or a JSON import writes into a Branch, or a merge is being prepared;
  on the Semantic Layer screen and through the operator tools alike
- **Rule**:
  - the report lists the SL-I65 issues, over the catalog and the Eval Cases' Gold SQL, that are present after the
    change and were not present before it. An issue already there is not repeated; two issues are the same when their
    kind, place and message are the same
  - an import compares its Branch after the import with the same Branch before it; a JSON import into a new Branch
    compares the new Branch with main
  - a merge preview compares the Branch with its merge base: what the Branch's own changes bring, whichever entries
    are chosen. An issue that arises only where the Branch's changes meet main's changes since the fork is not in it
  - a name written uncited (`DESCRIPTION_UNCITED_NAME`) is left out: it marks nothing broken, and descriptions taken
    from DB comments carry many
  - ERRORs come first; at most 100 issues are listed, and the counts cover all of them
  - the import result carries the report: the screen shows it once the import is done, and an import card's outcome
    says it. The merge dialog and the merge cards (SV-I28) show the merge preview's report beside the
    conflicts and the Eval Case impact (SL-C5)
  - reporting blocks nothing: the import is already written, and a merge is allowed or refused exactly as it would be
    without the report. A report validation cannot build is left out, not raised: the import answers with what it
    wrote and the merge cards are raised without it
- **See**: SL-I65 · SL-C5 · SV-I28
- **Why**: the save gates refuse an ERROR one edit at a time, but an import or a merge writes many rows past them
  (SL-I65), so what they leave must be said where they are done, not wait for someone to go looking. Only what the
  change brought is reported, because issues already on the version would bury the new ones at every import. The
  merge preview reads the Branch rather than the merged result, which exists only once merge runs; building it to
  validate would cost a merge per preview.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchCardHandler` · `SemanticLayerController#importDdl` · `SemanticLayerController#importFromDb` · `SlExportImportService#importAsNewBranch` · `SlMergeService#previewValidation` · `SlValidationService#introducedSince`
- **Tests**: `ImportAndMergeReportBlocksNothingTest` · `ImportAndMergeReportWhatTheyBringTest`
<!-- /generated -->

## 11. Admin UI

The admin UI (the admin part of web-quvi) manages the Semantic Layer graph; REST
`/api/semantic-layer/*`, every request proxied to the quvi-data API through the quvi-data API delegate client.

### The read surface is separate from the write surface

#### SL-C10 · Reading one's own Universe's Semantic Layer has a surface of its own
- **Applies to**: the read surface (`/scope/**`, web_quvi `/api/scope/**`, `auth_and_roles.md` §4), which people with no role use too
- **Rule**:
  - it does not share an entry bundle with writing
  - it reads what an operator reads, never narrowed for a person with fewer roles, in the same response shape
  - its scope comes from identity, not the request: it has no place for a `universeId`. The version defaults to main;
    branches are editing vocabulary, and switching and merge are not on this surface
- **Why**: mixing mappings with different floors in one place would record which line has which floor only outside it
  (in the security configuration). There is no axis to narrow by, and imitating one would define it only in code, not
  in the spec.

<!-- generated: spec-links — do not edit -->
- **Code**: `ScopeSemanticLayerController` · `ScopeVersionController`
- **Tests**: `ScopeSurfaceIsReadOnlyTest` · `UniverseScopeGuardCoverageTest`
<!-- /generated -->

#### SL-A6 · The same data has two floors
- **Applies to**: reading (everyone floor) and writing (the role list of AR-C5) the Semantic Layer
- **Rule**: from the code alone it reads as inconsistent, but the two surfaces are that asymmetry's implementation.
- **Why**: the grounds are ADR 0119 D2·D3; one surface per floor keeps each floor in one place (SL-C10).

<!-- generated: spec-links — do not edit -->
- **Code**: `ScopeSemanticLayerController` · `SecurityConfig` · `SemanticLayerController`
- **Tests**: `ScopeSurfaceIsReadOnlyTest`
<!-- /generated -->

### Operator screens

#### SL-C11 · What operator authoring shows and offers
- **Applies to**: the admin UI's Semantic Layer authoring
- **Rule**:
  - the axis is the Universe. Import Tables from DB lists every source the Universe binds, and picked tables gather across
    sources and schemas into one selection
  - a schema is chosen from those in which the connection's account sees tables or views; a connection that cannot list
    them (PROXY) answers "no list", and names typed in are accepted, distinct from an empty list ("nothing visible")
  - linked means a semantic table exists at that (source, schema, database, table); a same-named table in another
    schema is not linked. When a semantic table or another picked table already uses the name the new semantic table
    would take (its physical table name), the operator is told the name is taken before the table is picked: import
    refuses that table, and one side is named first
  - a source is named by its connection coordinates, never an internal id (`db_connection.md` DB-I9), in the same
    notation for semantic tables and physical tables
  - physical comparison (schema sync check, drift, row-permission grammar) uses each semantic table's own source, never
    the connection the operator happens to have open
  - a semantic table is edited by `name` (wrapping name or original tableName) and `tableName` (the real DB name); one
    whose two differ is marked as wrapped. After import `name == tableName` (SL-I1)
  - a semantic column is edited by `name` and `column`, marked the same way; `visibility` decide: the operator may
    choose INCLUDED / EXCLUDED / DEPRECATED, default INCLUDED / the operator may choose INCLUDED and EXCLUDED, with
    DEPRECATED shown read-only when current (SL-I47). The operator classifies noise columns (PK/FK, internal counters)
    as EXCLUDED
  - a semantic table's and a semantic column's source comment can be seen while editing the description, never edited,
    and nothing is shown where there is no record (SL-I63)
  - an expression's `expr` is edited as raw SQL; completion offers SQL keywords and functions, semantic table names and
    **active** semantic column names, leaving inactive ones out. Expression names: decide: stay out of the candidates
    (the stated reason, "an expression has no name field, its body is its identity", contradicts SL-I21) / become
    candidates
  - a join is edited by its fields per SL-I53's decide cell, with the same completion as an expression
  - what validation finds (SL-I65) is shown where the change is made: a save's warnings (SL-I33), a delete's preview
    (SL-I43), an import's result and the merge dialog. No separate check is offered. The operator can see which
    semantic tables are joined to which (the Semantic Table Map)
  - Import Tables from DB also offers Import from DDL (DDL for a chosen DB Source and schema, previewed before it is imported) and says before the
    preview that what it makes stays Unverified and blocks merging into main
  - an Unverified semantic table is marked Unverified wherever it is shown, with an explanation of how it is verified
- **Why**: a screen fixed on one source makes the others unreachable, and nothing on any screen says so. Comparing
  against the open connection reports another source's semantic tables as "table missing" or "all columns gone", which
  looks like a normal result and goes unobserved. One completion vocabulary keeps two places from drifting apart. A
  check someone must remember to run goes unrun, so what is broken is said with the change that broke it (ADR
  [exb9hs](../adr/exb9hs-check-references-is-removed-what-is-broken-is-said-where-it-changes.md)).

---

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `ImportTablesHandlerTest` · `PhysicalTableListingTest` · `SlImportOtherSchemaTest` · `SlImportServiceTest`
<!-- /generated -->

#### SL-C12 · Semantic Context is read and written as part of the Semantic Layer
- **Applies to**: Semantic Context in the Semantic Layer's authoring (Document and Drift are not part of the Semantic
  Layer's Version axis, DOC-C8 · SL-C13), and quvi-data's
  `/semantic-layer/semantic-context` calls behind it (web_quvi `/api/semantic-layer/semantic-context…`)
- **Rule**:
  - the read (`GET …?versionId=`) returns only the version's Semantic Context items (ACC-I24), on and off, each with its placement, its
    body, `citations` (each `[[...]]` in the body once, in body order: the name, what it points at by SL-I32 —
    `TABLE`, `COLUMN`, `EXPRESSION`, `JOIN`, `CONTEXT` (a Skill), or none — and `LIVE`, `HIDDEN` for a column off
    the query surface, or `MISSING`) and `citedBy` (the version's descriptions, expression and join comments and
    other Universe-owned custom context bodies that cite it; none for a memory, and none when an expression or join
    shares its name)
  - an operator can find items by search, see which have citation problems, and read for one item when it loads, its
    body with its citations marked, what it cites and, for a Skill, what cites it. Editing completes `[[` from the
    version's names and Skills and offers to make an Expression for a citation that points at nothing
  - a Semantic Layer node's "what points to this" includes the Semantic Context items that cite it
  - the writes, each with `versionId`, are create (`POST`), edit (`POST /{id}`), turn on or off (`POST /{id}/active`)
    and delete (`POST /{id}/delete`); `GET /nodes` lists the placements an item may take besides SQL_AGENT. They are
    Semantic Layer writes: the Semantic Layer's write role (AR-C5), the Universe scope and the version write guard
    (SL-I50) hold, so they land only on a Branch. What they create and what they refuse: ACC-C6
- **Why**: the citation is what binds a procedure to the definitions it uses (SL-I32), so the binding has to be
  visible from both ends: from an item, what it relies on and whether that still stands; from a definition, which
  procedures change when it does. Computing both directions in one read keeps Semantic Context and the node pages from
  judging a citation differently. Writes confined to Semantic Context keep the Semantic Layer's writers from
  reaching custom context that is not bound to the Semantic Layer.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticContextController#create` · `SemanticContextController#delete` · `SemanticContextController#nodes` · `SemanticContextController#setActive` · `SemanticContextController#update` · `SemanticContextQueryService#list` · `SemanticLayerController#getSemanticContext` · `UniverseScopeGuard#requireVersion` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `SemanticContextCitationTest` · `VersionCustomContextSettingAreasTest`
<!-- /generated -->

#### SL-C13 · The operator sees Drift Watch's switch, its reads and its flags
- **Applies to**: Drift Watch's operator view, which like the Document view is not on the Version axis
- **Rule**:
  - it shows, for the Universe: Drift Watch's switch and one switch per bound DB Source, the deployment's period
    read-only; the last read per DB Source (read, failed with its reason, left out, never read, being read) with the
    number of tables read; and the flags (SL-I67) with their status (open, resolved) and kind. When the last read happened
    is shown in that list alone
  - a DB Source whose read is due because a switch was turned on (SL-I67) shows as being read until that run ends, and the
    view rereads by itself while it is open, so the row turns into the read's result without a reload. Until that first
    read ends, the open Drift count is not a number
  - each flag carries its kind, where in the DB (DB Source, schema, table, column), the main definition it points at, when it
    was first seen and how many reads in a row saw it; a comment change shows the recorded comment, the current comment
    and the current description
  - the operator's writes (SL-I68) are the switches; anyone else who opens it reads the same content without them
    (UX-I11). There is no button that reads now: turning a switch on reads at once (SL-I67). Closing a flag is a fix on a Branch, not a write on the view; the view says how a
    flag closes, and for a comment change the two decisions, adopt and keep (SL-I68)
  - the agent reads the switches with `ListTables` area `driftWatch` and the reads and flags for whoever may open the
    view. The switches are a confirmation card (`EditTable` area `driftWatch`) the operator confirms, on the same core
    path as the view (UX-A12, UX-I20)
  - handing picked flags to the agent gives it a draft naming them, sent by the person; it is not a write
- **Why**: turning Drift Watch on and reading what it found are one job, and a read that failed has to look different
  from a read that found nothing. With no button that reads now, the row of the DB Source just turned on is where the
  person waits for the result, so it shows the wait and the end itself; a 0 before the first read would read as "nothing
  found". The switches are a decision a person answers for, so the agent only raises the card and the person confirms it; the card lists
  the DB Sources it acts on, so the person judges against what they read, as on the view.
  The agent already holds the Branch tools a fix needs, so the hand-off is a draft, not another write outlet (UX-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: `DriftWatchService#view` · `SlDriftWatchController#view`
- **Tests**: `DriftWatchServiceTest` · `DriftWatchSettingAreaTest` · `DriftWatchViewTest`
<!-- /generated -->

#### SL-C15 · The Semantic Layer screen reads what the agent's read tool reads
- **Applies to**: every read of the Semantic Layer screen's explorer on an App, and the agent's read of what
  `ListTables`, `GetTableSchema` and `ListContexts` leave out
- **Rule**:
  - the screen reads through `ListTables` area `semanticLayer` and `ListContexts` area `semanticContext`, the tools
    an agent has; no tool answers the screen alone. A view answers what the screen's own request answers for the same
    person on the Version the conversation is on, including its refusals: the two are one computation
  - the views are: Semantic Tables, Semantic Columns of every visibility (INCLUDED, EXCLUDED, DEPRECATED, each with its
    id; one table's, or the Version's in pieces), Expressions and Joins with their ids, what references what, the
    comments the source database holds for one Semantic Table, the Masking Formats with whether the deployment can
    raise Masking to Hide, and each Semantic Context item in full
  - the Masking Format preview and the Encryption preview take what the editor holds and has not saved; they run no SQL
    and save nothing. They are read views, not an op of the edit tools, because an edit tool is asked of the person at
    each call (QAP-I3) and a preview runs on each change in the editor
  - a view is open to the roles that open the screen, an Auditor included; the Masking Format preview is not open to an
    Auditor, as the screen's request is not
  - no argument names a Universe or a Version. Visibility of a Semantic Column is asked only together with its table
- **Why**: an agent that edits the Semantic Layer needs the ids, the columns it cannot see in `GetTableSchema` and the
  references an edit would break, which a screen lists anyway; two doors for one read are two answers to keep alike.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticContextViews` · `SemanticLayerSettingArea` · `SemanticLayerViews`
- **Tests**: `SemanticLayerViewsTest`
<!-- /generated -->

## 12. Out of scope

- Definitions with a body: a semantic table defined by SQL or a semantic column defined by an expression. The
  Semantic Layer exposes snippets the agent reads (expressions) and never expands a hidden definition in their place
  (ADR [n08x34](../adr/n08x34-semantic-tables-from-ddl-stay-unverified-until-import-from-db-sees-them.md)).
- Version operations (main/branch, commit chain, fork, merge, revert, the conflict gate): `sl_version.md`.
- Which custom context is Semantic Context, and where it is written: `agent_custom_context.md` (ACC-I24, ACC-C6).
- What Masking hides where, and why it is not access control: `display_masking.md`.
- The gateway's encryption and its wire contract: `proxy.md`.
- Federation load names, and refusing statements that cross groups at execution: `federation.md`.
- What Notation and additivity make equal or undecidable in result comparison: `sql_eval.md`; the Eval harness:
  `eval_infrastructure.md`.
- Document Queries, the Document Index and the document functions: `document.md`.
- Applying access rules to physical names at run time: `access_shaping.md`.
- When Global (context) changes reach every version (branch override at import, global at main merge): the timing axis,
  separate from SL-I57's separation.

## Appendix

### Open questions

- **SL-I4 — who owns physical uniqueness?** One sentence says the schema enforces two unique constraints, the physical
  one on (version, source binding, table name). SL-I6 says one semantic table per (source, database, schema, table),
  owned by the application because the equivalence is no column-tuple `UNIQUE`. The first would forbid same-named tables
  in two schemas of one source, which SL-I6 allows. Today the DB constraint on (version, source binding, table name) has
  been dropped, and the application checks the four values.
- **SL-I22 row 4 — does "a semantic table with no semantic columns is not judged for columns" cover expressions?** The
  old text states it in the join section only, while calling the two checks the same invariant. Today the code skips the
  column check for both.
- **SL-C2 — are semantic column names identifiers?** One section says a semantic column's `name` is a label never
  parsed as an identifier, and that `expr` references physical columns directly. SL-I2 (the agent writes semantic names
  and they are rewritten), SL-I38 (renames rewrite `expr` bodies) and §1.5's "a copied `expr` body is already in
  semantic names" treat semantic names as identifiers. Today the pre-execution rewrite and the rename cascade both act
  on semantic names.
- **SL-I53 — where does a join's description live?** §4/§5 make it the `/* */` comments inside `expr`; the Join Graph
  property, §9's export example (`joins: [{ expr, description }]`) and §11's join editing (`expr` and `description`)
  give it a field of its own. Today a join has `name` and `expr` only; an imported `description` is folded into `expr` as
  a comment, and join editing has `name` and `expr`.
- **SL-C7 row 4 — is a join matched on import by `expr` or by `name`?** §9 says `expr`; SL-I21 makes the name the
  identity that edit, delete, diff and export use. Today import matches by `name`, and a payload join without a name takes
  the name of the existing join with the same SQL (comments aside).
- **SL-IIMP3 — what does refusing DEPRECATED in a payload refuse?** The whole import, or only that value? Today the
  value is ignored with a warning and the rest of the import proceeds.
- **SL-C11 — may the operator choose DEPRECATED?** The authoring description lists three choices; SL-I47 refuses
  an explicit DEPRECATED. Today DEPRECATED is not offered and is shown, locked, only when it is the current value.
- **SL-I33 — does turning a Universe-owned Skill or memory on warn?** Turning on is not a save. A body is checked when
  saved, on or off, so only bodies saved before screen saves warned are uncovered. Today turning on warns nothing.
- **SL-C11 — expression names in completion.** They are left out on the grounds that an expression has no name field,
  but SL-I21 gives expressions a name as their identity. Today they are not candidates.
- **Declared query roles against checks after generation.** ADR 0105 keeps query roles (metric/dimension, filter
  field, segment, roll-up path) off the schema and leaves those failure modes to checks after the SQL is written.
  Whether a declaration would be more accurate than such a check has not been measured on gold; if it is, the
  declaration goes in.
