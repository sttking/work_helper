# p76ee9. Semantic Context replaces the Analytic Layer — analysis topics become Skills bound to the Semantic Layer by citation — Decision Record

⚠️ **Partially superseded by ADR [gjw359](gjw359-semantic-context-travels-in-the-sl-export.md)** (2026-12-01) — the export block: Semantic Context travels in the SL scope's `semanticContexts`, not the Global scope's `customContexts`. Import still creates missing Semantic Context as decided here.

⚠️ **Partially superseded by ADR [km4vs2](km4vs2-there-is-no-analysis-mode.md)** (2026-10-27) — decision 6 (analysis topics are Semantic Context skills; analysis mode keeps its drill): there is no analysis mode, and the criteria a drill needs are Semantic Layer definitions. The §4 targets of the AL-ID mapping (NR-I19, NR-C23 to NR-C26) are retired and their IDs empty; `docs/context_examples/analysis.md` is deleted. Everything else stands: the Analytic Layer's retirement, Semantic Context and its membership, citations both ways, the write place and writers, import and the v2.17.0 migration.

> Date: 2026-10-27
> Decision: Retire the Analytic Layer (Analysis Context with Anchor, Measure and Axis; its tools, REST, tables and
>   screen tab). Universe-owned custom context that loads into NL2SQL's SQL_AGENT is named **Semantic Context**: its
>   bodies cite the Semantic Layer and the Semantic Layer cites its Skills (never its memories) with `[[...]]`, a
>   rename on either side rewrites the citations, and it is
>   written on the Semantic Layer screen's Semantic Context tab by whoever writes the Semantic Layer, on a Branch. A
>   version import creates Semantic Context the version lacks. Every Analysis Context becomes one Semantic Context
>   skill in its version (changeset v2.17.0).
> Rejected: keep the Analytic Layer — a second on-demand loading mechanism beside Skill, whose fixed
>   Anchor/Measure/Axis shape held procedure that is not a definition; analysis declarations as a new syntax in
>   GetTableSchema — puts procedure into the catalog every question reads; an Expression holding a GROUPING SETS
>   SELECT — freezes one step while the drill chooses each step from the last, and an Expression is a fragment, not a
>   procedure; "Context Layer" as the name — in the market it is the layer that contains and extends the semantic
>   layer, and our own `Context` sidebar group already contains the Semantic Layer; "Memory · Skill" as the name —
>   cannot tell these apart from QuviBot's and the Orchestrator's Memory and Skills, which have no Semantic Layer
>   binding and no cascades; read Semantic Context on the Semantic Layer screen but keep editing it on the Pipeline
>   screen — the one place that shows the citations both ways would be a place that cannot fix them; keep its writes
>   behind the Pipeline (Admin) permission — the people who rename the definitions a procedure cites could not fix
>   the procedure, and its change would skip the review the definition gets; let the Semantic Layer cite a memory
>   too — its name never reaches the prompt and the agent cannot load it, so the citation gives the agent nothing
>   to act on.
> 영향 도메인: analytic_layer (**retired** — spec file deleted; ID prefix `AL` is not reused), agent_custom_context,
>   semantic_layer, nl2sql_runtime, sl_version, quvibot, mcp_server_forward, auth_and_roles, data_layer,
>   test_infrastructure, ui_glossary
> Relation: supersedes ADR [0169](0169-analytic-layer-exists-for-its-semantic-layer-binding.md); partially supersedes
>   ADR [0174](0174-analysis-mode-drills-down-on-what-it-saw.md) (decisions 5 and 7: where the analysis instruction
>   lives and which axes a drill may open). 0174's drill-down (decisions 1–4 and 6) stands. Builds on ADR
>   [0152](0152-skill-is-one-mechanism-loaded-by-the-skill-tool.md) (one Skill mechanism).

## 1. Context

ADR 0169 kept the Analytic Layer apart from custom skills for one reason: it held Semantic Layer elements and
expressions by identifier, so its references followed a rename and left with their target, while a skill body held
names as strings nothing checked. The agent consumed both the same way: a list of names and descriptions, then a
chosen body pulled in to steer SQL.

Two things changed underneath that argument. Free text in the Semantic Layer, and Universe-owned custom context
bodies, gained `[[...]]` citations: names a rename rewrites and Check references verifies. And ADR 0174 moved the
analysis procedure (sort the question, drill one SQL per step, stop) out of the Analytic Layer into an instruction
the deployment registers, so what was left in an Analysis Context was a topic: what to group by, what to measure,
which axes to cut by.

That left two mechanisms loading text on demand into the same SQL agent (`ListAnalysisContexts`/`GetAnalysisContext`
and `Skill`), two editors, two version-copy, diff, merge and export paths, and a fixed four-part shape that could not
hold what operators actually wrote about a topic.

## 2. Decision

1. **The Analytic Layer is retired.** Its tables (`quvi_analysis_context` and children, `quvi_analytic_ref`), REST
   (`/semantic-layer/analysis/contexts…`), the five tools (`ListAnalysisContexts`, `GetAnalysisContext`,
   `AddAnalysisContext`, `EditAnalysisContext`, `DeleteAnalysisContext`), its version copy, diff, merge and export
   parts, its validation issues and the Semantic Layer screen's tab go.
2. **Semantic Context is a membership, not a new kind.** A custom context is Semantic Context when it is
   Universe-owned and its loading nodes, read as the run reads them, include NL2SQL's SQL_AGENT; on or off does not
   count. One judgment decides it for every reader (ACC-I24).
3. **Citations both ways, to Skills only.** A table or column description, an Expression or Join comment, or a
   Universe-owned body may cite a Semantic Context **Skill** by its name; a name resolves to an Expression or Join
   first, then to a Semantic Context Skill, then to a table or column (SL-I32). Check references treats the name as
   live; deleting the Skill leaves its citations, reported broken (SL-I33). Renaming the Skill rewrites `[[old]]` in
   the version's descriptions, Expression and Join comments and Universe-owned bodies, unless an Expression or Join
   already has the old name (SL-I38 row 5, ACC-C3). Agent-facing reads strip the brackets (SL-I34), so the agent
   reads the plain Skill name and can load it. A Semantic Context **memory** is not a citation target: its name
   never reaches the prompt (names appear only in the Skill catalog and a loaded skill's heading, ACC-I15), only
   one memory is on per node (ACC-I7c), and the agent can neither choose nor load a memory, so `[[memory name]]`
   gives the agent nothing to act on. Such a citation resolves like any unknown name, Check references reports it
   broken, and renaming the memory rewrites nothing. A memory's body still cites the Semantic Layer.
4. **One write place, the Semantic Layer's writers.** The Semantic Layer screen's tabs are
   `Semantic Layer | Semantic Context | Retrieval`. The Semantic Context tab lists, adds, edits, renames, turns on
   and off and deletes Semantic Context, and shows what each item cites and what cites a Skill (SL-C12, ACC-C6). Its
   writes are Semantic Layer writes under `/semantic-layer/semantic-context`: whoever may write the Semantic Layer
   on a Branch (Semantic Layer Editor) writes Semantic Context, only on a Branch, and it reaches main by Pull
   Request with the definitions it cites. Those calls touch only Semantic Context: create makes the item
   universe-owned and loading into SQL_AGENT, and a placement change dropping SQL_AGENT is refused. The Pipeline
   screen shows those items read-only with a link and does not offer SQL_AGENT when adding or placing a Universe
   item. Items created there start off, like any made on an operator screen (ACC-C9).
5. **Import creates missing Semantic Context.** A version import overwrites a matching custom context as before
   and now also creates a Semantic Context item the importing version lacks, with the file's kind, body,
   application condition, placement and on/off; other missing custom context is still skipped with a warning, and
   an item a cap or registration check refuses is skipped with a warning while the import goes on (ACC-C11).
   Exports carry each item's `kind`; older files infer it from the application condition.
6. **Analysis topics are Semantic Context skills; analysis mode keeps its drill.** The rules of how a turn sorts
   lookup from analysis, drills and stops move to `nl2sql_runtime.md`, with the topic loaded by `Skill` instead of
   the removed tools. The analysis instruction itself is best registered as a Semantic Context skill whose
   application condition is "why did this change / where does it concentrate", so lookups never read it
   (`docs/context_examples/analysis.md`). It is still not seeded.
7. **Migration.** Changeset v2.17.0 turns every Analysis Context of every version into one Universe skill in that
   version, then drops the Analytic Layer's foreign keys and tables (section 4).

## 3. Why

**Dynamic loading should have one mechanism.** A topic the agent pulls in when the question fits is exactly what a
skill is (ADR 0152): a name and an application condition in the catalog, a body loaded by `Skill`. Keeping a second
discovery path for one kind of text doubled the tools, the editor and every version operation, and the agent had two
ways to look for "how do I analyze this".

**Definitions belong to the Semantic Layer, procedures to Skills.** Everything in an Analysis Context that could be
SQL already had a home: a measure is an Expression, a grouping key is an Element with a description. What could not
be SQL (which axis first, why it is looked at, when to stop) is prose, and prose fits a skill body better than four
fixed slots.

**What had to survive was the binding, and citations now carry it.** ADR 0169's argument was right: an unbound name
in a body rots silently. Citations answer it in both directions — the Semantic Layer can point at a procedure, the
procedure at the definitions it uses — with rename cascades and Check references in place of identifier foreign keys.
The binding is weaker in one respect, accepted: deleting a target leaves a broken citation to fix instead of removing
the reference, which is the same trade the Semantic Layer already made for descriptions (SL-I42).

**Why import creates it.** A Semantic Context item is part of the Semantic Layer's definition as an Expression is,
and import creates Expressions; moving the definitions without the procedures that cite them would land their
citations broken. The import lands on a Branch and reaches operation only by a Pull Request's merge, so creating it
is as safe as creating an Expression. Other custom context stays matched-only: it is deployment behavior outside the
Semantic Layer.

**Why "Semantic Context".** "Context Layer" in the market names the broad layer that contains and extends a semantic
layer, and our glossary's `Context` sidebar group already holds the Semantic Layer, so the name would claim the
parent of what it is. "Memory · Skill" names the kinds, which QuviBot and the Orchestrator also have, without the
Semantic Layer binding or the cascades; it could not say which items those rules cover. "Semantic Context" says
"context bound to the Semantic Layer", and placement decides membership, so the name never drifts from a flag.

**Why the write place and the writers moved.** The tab is where an operator sees an item's citations resolve, what
cites it, and a missing citation turn into an Expression. Reading there and editing on the Pipeline screen would split
one task over two screens, and leaving both writable would give one item two write places in one channel (ACC-C6,
UX-I1). The writers follow the place: an item and the definitions it cites change together, so the person who may
rename an Expression must be able to fix the procedure citing it, and both changes go through the same Branch and
Pull Request review.

**Why not a new GetTableSchema syntax, or an Expression with GROUPING SETS.** Both put analysis into what every
question reads: GetTableSchema is the catalog of definitions, loaded on lookups too, and an Expression is a fragment
the agent pastes into its own SQL. A drill step is chosen from what the step before showed (ADR 0174); one stored
SELECT cannot be that, and a syntax for procedures in the catalog would be a second skill mechanism again.

## 4. Consequences

- **`analytic_layer.md`** — deleted; prefix `AL` and its IDs stay empty. Rules that outlive it move under new IDs,
  because a card carries its own spec's prefix:
  - AL-C15 → NR-C23 (sorting lookup from analysis; the topic is a loaded topic skill)
  - AL-C16 → NR-C24 (one drill step is one ExecuteSql)
  - AL-C17 → NR-C25 (when the drill stops; "higher priority" is the axis the topic skill lists first)
  - AL-C18 → NR-C26 (no axis outside the loaded topic)
  - AL-I15 → NR-I19 (when the analysis flow runs; the instruction is a loaded skill or memory, not two advertised
    tools)
  - AL-C13 and AL-C14 retire with the tools. AL-A1's concern (the binding) is now SL-I32, SL-I33, SL-I38 and ACC-I24.
    AL-A2, AL-I1 to AL-I14 and AL-C1 to AL-C12 retire with the data they governed.
- **`agent_custom_context.md`** — `Semantic Context` in the vocabulary; ACC-I24 (membership) is new; ACC-C6 moves
  Semantic Context's write place to the Semantic Layer screen and gives it the Semantic Layer's writers; ACC-I20 and
  ACC-C7 (who writes universe-owned items), ACC-C3 (rename takes citations along), ACC-C4 (operator screens),
  ACC-C9 (the tab is an operator screen; an import keeps the file's on/off), ACC-C11 (import creates missing
  Semantic Context), ACC-I10 (migrated items and caps).
- **`semantic_layer.md`** — SL-I32 (Semantic Context as a citation target, resolution order), SL-I33 (live target;
  deletion leaves broken citations), SL-I38 row 5 (Semantic Context rename), SL-C12 (the tab and its
  `/semantic-layer/semantic-context` read and writes) are new or changed; SL-I36, SL-I37, SL-I40 to SL-I44 and SL-C4 drop analysis
  references; SL-C7 skips an old file's `analysisContexts` with a warning and points to ACC-C11 for Semantic
  Context; SL-I56, SL-IIMP2, SL-IIMP2a, SL-IIMP6 and
  SL-I57 drop the block.
- **`nl2sql_runtime.md`** — NR-I19 and NR-C23 to NR-C26; NR-C8 no longer names an Analysis Context tool; the
  vocabulary entry "semantic context" (the catalog in the prompt) is renamed "catalog context" so the product term has
  one meaning.
- **`sl_version.md`** — SV-I1, SV-A2, SV-A8 and the change item kinds drop Analysis Context and analytic references.
- **`quvibot.md`** — BOT-C7 (Analytic Layer edits) retired, its ID empty; BOT-C4, BOT-C13, BOT-C15 and BOT-C30 lose
  the Analysis Context cases (BOT-C15 now previews an expression delete that takes callers along).
- **`mcp_server_forward.md`** — QuviBot's MCP surface has 28 tools (write 13, read 11); the data surface's query
  tools lose the two Analysis Context reads.
- **`auth_and_roles.md`** — AR-C7's list; AR-C5 counts Semantic Context among the Semantic Layer's definition
  writes.
- **`data_layer.md`** — DL-N5's examples name tables that exist.
- **`test_infrastructure.md`** — TI-I88 cites NR-C24 and NR-C25; the warning that Agent Test's anchor shares a name
  with the Analytic Layer's Anchor goes.
- **`ui_glossary.md`** — `Semantic Context` added; `Analytic Layer`, `Analysis Context`, `Anchor`, `Measure` and
  `Axis` retired into its not-terms.
- **`docs/context_examples/analysis.md`** — rewritten: the instruction as a Semantic Context skill, topics as
  Semantic Context skills.

**Migration (v2.17.0).** A customChange turns every Analysis Context in every version into one Universe-owned skill
in that version: on, `created_by` = `migration:analytic-layer`, loading into NL2SQL's SQL_AGENT with its wiring
written. Its name is the Analysis Context's, suffixed ` (Analytic Layer)` (then ` (Analytic Layer 2)`, …) when a
Universe item or a Product skill already has it. Its application condition is the whole description when it fits 500
characters, else the first sentence cut to 500, and `{name} — 이 주제를 분석할 때` when there is none. Its body is the
whole description when the condition was cut, then `## 묶는 기준`, `## 재는 값` and `## 쪼개 보는 축 (우선순위 순)`
with `[[Model.element]]` and `[[expression]]` citations under the version's current names, each axis's strategy
text and `(시간 축)` for a time axis. A reference that no longer resolves is written as plain text with `(삭제됨)`.
Later changesets drop the foreign keys (`with-fk`), then the tables, `quvi_analytic_ref` and their sequences.

Known consequences:
- **Caps are not applied by the migration.** A Universe can come out with more than 20 skills, or a body over 8,000
  characters. Nothing is cut; registration and edit reject per ACC-I10 until the operator brings them within the caps.
- **The migrated skills start on**, unlike Universe items an operator creates on a screen (ACC-C9), because they
  replace topics that were already live for the agent.
- **An old SL export's `analysisContexts`** is skipped with a summary warning; it is not turned into Semantic
  Context on import. Semantic Context travels in the Global scope's `customContexts` (ACC-C11).
- **Retired seed tools** are deactivated and unwired by the existing startup mechanism (CTX-C4). The Audit Log keeps
  the retired tool names, so old rows keep their category.

## 5. Intended asymmetries / exceptions

- **Semantic Context is placement, not a flag.** No column marks an item as Semantic Context; a Universe item that
  loads into SQL_AGENT is one, whichever screen or tool made it (QuviBot's `AddContext` included), and an item that
  stops loading there stops being one.
- **The retired name stays in migrated titles** (` (Analytic Layer)`): it marks where a colliding item came from and
  the operator renames it.
- **Two server paths, one screen.** The tab writes Semantic Context only through the Semantic Layer's calls; the
  Pipeline's custom context calls and QuviBot's context tools (`AddContext`, `EditContext`, `DeleteContext`, ACC-C4)
  remain the operators' paths to custom context in general and reach the same core, so caps and checks do not
  differ.
- **Old ADRs keep their links to `analytic_layer.md`**; they record the decision at the time.

## Appendix

### Changelog
- **2026-10-27** — Written.
