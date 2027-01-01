# Context — Business Intent

> ID prefix: CTX
> Related: [`sl_version.md`](sl_version.md) (version axis) · [`agent.md`](agent.md) (node references) ·
>   [`agent_custom_context.md`](agent_custom_context.md) (owner space)

## 1. Purpose / Why

Every agent call carries authored material: what to do, the tools it may use, the answer's shape.
This is **curation**, not code, and mostly why the same code answers well in one deployment and badly
in another. The product ships it, since an empty deployment answers nothing, but **owns only what is
bound to code**, since it does not know a deployment's business. This spec draws that line. Ship too
much and every question carries instructions for capabilities the deployment lacks; too little and
every deployment rewrites the same things. Deployments are air-gapped, so **we cannot see which
happened**: the line is held by principle, not observation.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| product-owned row | Holds a standard value: for tools and response formats, a name in the seed manifest; for prompts, a description beginning with `seed` (both case-insensitive; `seed` is reserved). Startup aligns it every time; no surface edits it. |
| deployment row | Every other row. A Semantic Layer level edits it, on a Branch only: on the Agent screen (which opens to Universe Admins) or through the operator tools (ACC-C7); startup never touches it. No surface can create one whose description begins with the reserved word. |

### Actions

| Action | Meaning |
|---|---|
| align | Make product-owned rows equal the standard values: insert what is missing, revert what differs. A disabled product-owned row counts as missing: it is a row taken down, not a state to keep. |
| retire | Remove a row at startup. |
| unwire | Detach a tool from every node's wiring. |
| wire | Attach a row to a node. |
| migrate | Rename a row to its current name and move the node wiring that pointed at the old name. |
| commit | Make a new snapshot on the version axis. |
| check | Confirm that stored context meshes with the code that runs it (self-containment); not a comparison with the standard values. |
| mark | Show a tool as unhandled wherever the tool list is viewed. |
| copy | A Semantic Layer level writes an example from the product repository into the deployment's own rows, on a Branch. |
| edit | Create, modify or delete a context row. |
| read | Load a row into an agent call. |
| block | Refuse to start. |
| stop | End an execution and say why. |
| reject | Refuse an op, changing nothing. |
| expose | Put a tool on the tool surface a caller is offered. |
| link | Attach a tool name to the node wiring of the operator tools. |
| register | Make a tool's handler available when the tool surface is built. |

### Other terms

- **context**: prompts, tool definitions and response formats sent with an agent call. They live on the
  version axis and change with the Semantic Layer definitions they cite, so a Semantic Layer level edits
  them, on a Branch only (ACC-C7).
- **standard values**: the context the product ships; the seed manifest is the source of truth.
- **example**: reference material existing only as text in the product repository, seeded nowhere.
- **Tool Tuning**: a Branch's trial wording for tool descriptions and tool-response text, held beside the
  product-owned rows and never on main (CTX-I10, CTX-I11).
- **owner space**: where users and the Universe keep instructions in their own name (`agent_custom_context.md`).
- **business domain**: how the customer behind a deployment works. It, not what the code can do,
  decides which capabilities are used.

## 3. Invariants

#### CTX-I1 · Startup aligns product-owned rows and never changes deployment rows
- **When**: every startup; also a revert advancing main, for that main
- **If all**:
  - the row is product-owned
- **Then**: align it — insert it if absent or disabled, revert its content if it differs
- **Otherwise**: leave its content and enabled/disabled alone
- **Also**: so a deployment's specifics live only in deployment rows and the owner space, and no surface
  edits a product-owned row (CTX-I9).
- **Why**: product-owned rows are a contract released with handler and parser code; stale, they are
  breakage, not curation, and aligning deployments by hand never ends. A deployment's own curation has its own
  places (CTX-A1, CTX-I5); an upgrade reverting them would erase it, so startup never wins there.
  An edit to a product-owned row would be silently erased by the next startup (ADR rrrewd).
  A revert brings back the standard values of the release its commit was made under; left for the next startup,
  main lacks this release's tools and setup sends a ready Universe back to set up.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#onMainReverted` · `SeedLoader#syncMainPrompts` · `SeedLoader#syncResponseFormats` · `SeedLoader#syncTools` · `SeedOwnership`
- **Tests**: `RevertedMainCarriesTheStandardContextTest` · `SeedLoaderTest`
<!-- /generated -->

#### CTX-I2 · Standard values are not supplied as schema changes
- **Applies to**: how standard values reach a deployment
- **Rule**: they are not schema, so they are not supplied in schema-change units.
- **Why**: a schema change is history applied once; standard values are data whose absence is checked
  every startup. Mixed, CTX-I1 cannot be expressed: what runs once cannot ask "is it missing now?".

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#startSyncAfterReady` · `quvi-data/src/main/resources/seed/prompts.yaml` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: none
<!-- /generated -->

#### CTX-I3 · Standard values that load on every question carry only what every business domain uses
- **Applies to**: instructions for using a capability
- **Rule**: instructions for a capability some business domains use and others do not stay out of the
  standard values that load on every question (prompts). The axis is whether the business domain works
  that way, not whether the code has it on: an always-enabled capability is as good as absent for a
  business domain that does not use it. Exceptions: CTX-A7, and a Product skill (ACC-I5e), which carries
  such a procedure because its body loads only when that task comes up.
- **Why**: where unused, the instruction tells the agent on every question to use what is not there.
  Wasted tokens are the small cost; following a procedure that does not exist is the large one. A skill's
  body is pulled by the agent when the task matches its application condition, so a deployment that does
  not work that way pays one list line and is never told to follow the procedure.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/seed/prompts.yaml` · `quvi-data/src/main/resources/seed/prompts/sql_agent.system.prompt` · `quvi-data/src/main/resources/seed/skills.yaml`
- **Tests**: none
<!-- /generated -->

#### CTX-I4 · Material that differs by business domain exists only as examples or as a Product skill
- **Applies to**: material some business domains need and others do not
- **Rule**: it stays as text in the product repository and is seeded into no deployment (CTX-C5), unless it is
  a procedure for one kind of task, which is a Product skill (ACC-I5e).
- **Why**: the product does not and cannot know which deployment uses what; seeding it into an always-loaded
  prompt breaks CTX-I3. A skill is the form that does not break it, and an example helps without seeding
  where the instruction belongs in a prompt: the trickier a capability's idioms, the better copying beats
  writing from scratch.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedManifest#promptEntries` · `docs/context_examples/README.md`
- **Tests**: none
<!-- /generated -->

#### CTX-I5 · The product seeds nothing into the owner space
- **Applies to**: the owner space
- **Rule**: the product puts no content there. Product skills live in the seed manifest instead (ACC-I5e).
- **Why**: product content there is a product prompt, not the owner's: the owner reads instructions
  they did not write as their own, and accountability for the answers vanishes. The space is defined
  as starting empty.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#forkToScope` · `ProductSkills` · `SeedLoader#seedInto`
- **Tests**: `ProductSkillsTest` · `SeedLoaderTest`
<!-- /generated -->

#### CTX-I6 · Divergence of deployment rows from standard values is normal and not measured
- **Applies to**: the gap between standard values and deployment rows
- **Rule**: it is not a measurement target.
- **Why**: CTX-I1 intends it. Air-gapped stores are out of reach, so it cannot be measured anyway;
  an unreachable goal leaves only machinery pretending to reach it.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#countMissingForUniverse` · `SetupService`
- **Tests**: none
<!-- /generated -->

#### CTX-I7 · Startup checks only self-containment
- **When**: startup
- **Rule**: check that stored tool names mesh with the code that runs them; do not check how far
  deployment rows' content has moved from the standard values.
- **Why**: a name is a contract bound to code; a mismatch fails the call, a fact complete inside the
  deployment, which it can know itself. Content is curation, and moving away is its purpose.

<!-- generated: spec-links — do not edit -->
- **Code**: `NativeToolContractValidator#verify` · `SeedLoader#syncAllOnBoot`
- **Tests**: `NativeToolContractValidatorTest`
<!-- /generated -->

#### CTX-I8 · Each isolation unit gets its own standard values
- **Applies to**: isolation units
- **Rule**: an adjustment in one unit never leaks into another. A new unit starts from the product's
  standard values and is adjusted for itself (CTX-C7).
- **Why**: if one unit's curation changes another's answers, it is not isolation. Inherited
  adjustments lose whose circumstances they were, and the new unit starts not knowing what it got.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfigResolver` · `SeedLoader#seedInto` · `UniverseCrudService#assemble`
- **Tests**: `UniverseFirstAssemblyTest`
<!-- /generated -->

#### CTX-I9 · One surface per channel edits context
- **Applies to**: every surface that edits context
- **Rule**:
  - browser: the Context bundle's Agent screen; operator tools: the admin agent
  - no surface edits a product-owned row (CTX-I1); the detail read of such a row says so and points
    deployment-specific instructions to custom context
  - custom context is not counted: it is the owner's work with its own window, placed by
    `agent_custom_context.md`
  - which node uses a tool is not counted either: it is node wiring, not context. It is edited by a
    confirmation card and on the Agent screen (UX-A7), on a Branch since it is version wiring; tools carry no per-agent
    tag (ADR hnd7rh). Prompt and response format tags are edited with that wiring, by card or on the Agent
    screen, for the prompts and response formats they group, which is their only consumer (UX-A7). Both are version
    wiring (SV-I1, ADR 9wrv2k).
- **Why**: this editing is conversational: choosing a change needs what is loaded now and on which
  node, and the change is run to confirm. Only a surface closing that round trip in one
  place carries the work; the Agent screen brings a node's wiring, body and custom context together
  to close it (ADR ox6byw).

<!-- generated: spec-links — do not edit -->
- **Code**: `EditContextHandler#productOwned` · `PromptManagementService#rejectIfProductOwned` · `SlVersionDiffService` · `ToolManagementService#rejectIfProductOwned`
- **Tests**: `AddContextHandlerTest` · `DeleteContextHandlerTest` · `EditContextHandlerTest` · `SeedLoaderTest`
<!-- /generated -->

#### CTX-I10 · Tool Tuning is a Branch-only trial layer beside the product-owned rows
- **Applies to**: a tool's description and the text of a tool response, on a Branch
- **Rule**:
  - a Branch may hold Tool Tuning: a replacement description per tool, and response rules that rewrite
    the message of an error response (chosen by tool, error code and, optionally, a part of the original
    message) or append text to a response
  - what the agent reads for a query, an Eval Run or a retrieval simulation on that version is the
    tuned text; an Eval Run's snapshot carries it, so two runs differ by what they were tuned with
  - it never edits a product-owned row, so startup leaves it alone (CTX-I1); parameters schemas and the
    data of a success response are out of its reach
  - it is a version value: fork and the run snapshot copy it, deleting the version deletes it
  - a save replaces the Branch's Tool Tuning whole, so its editor opens only on the value just read from that
    Branch; when that read fails the editor does not open and the screen says the read failed, and the screen
    does not mark a tool as tuned from a value it could not read
- **Why**: product-owned rows are released together with handler code (CTX-I1), so a deployment cannot
  try other wording for the model it runs. A value on the version axis can be tried, compared between
  runs and judged; wording that proves out goes into the seed and the handlers by PR. An editor opened on an
  empty value it failed to read would save that empty value over everything the Branch holds.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfigResolver#resolveToolDefinition` · `ToolDispatcher#executeTool` · `ToolTuningService`
- **Tests**: `AgentWiringSettingAreasTest` · `ComponentFactoryTest` · `RunSettingsSnapshotTest` · `ToolTuningEditorReadsWhatTheBranchStoresTest` · `ToolTuningOnVersionAxisTest` · `ToolTuningServiceTest`
<!-- /generated -->

#### CTX-I11 · Tool Tuning never reaches main
- **When**: reading a main commit, merging, opening a PR, applying a diff
- **Rule**:
  - a main commit's Tool Tuning is not read, whatever is stored there
  - diff shows it, merge does not apply it: the diff merge applies leaves it out, and a PR cannot select
    it; a selection that already holds one is skipped, not rejected
  - applying a diff to a main commit writes nothing
- **Why**: the layer is worth having because it can be tried without approval. If it could ride a merge,
  it would change production answers around the review that seed and handler changes go through.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlMergeCheckService#computeMergeDiff` · `SlMergeCheckService#showToolTuning` · `SlPullRequestService#openPullRequest` · `ToolTuningService`
- **Tests**: `ToolTuningOnVersionAxisTest` · `ToolTuningServiceTest` · `ToolTuningStaysOffMainTest`
<!-- /generated -->

#### CTX-I12 · A tool is exposed only when definition, node wiring and handler all agree
- **Applies to**: every tool exposed to the LLM
- **Rule**:
  - all three must hold, or the tool has a silent gap:
    1. **definition**: a row in the tool definition store. The seed manifest's entry is idempotently inserted at boot,
       so fresh and existing deployments get it alike.
    2. **node wiring**: the operator tools' node links the tool name. Fresh deployments get it from default
       agent initialization; **existing deployments get it when a Semantic Layer level links it on the Agent screen, on a Branch** (UX-I22
       in operation). Such a link (MCP tools included) exists only on the Branch it was made on; after merge to
       main it reaches Branches cut earlier only by rebase.
    3. **handler**: a handler takes that name, and it is registered only when the name is on the allowed-tool list.
  - native tools: the closed set of native names is one **name contract** — names only, not the source of definitions
    (description, parameters). The seed manifest is that source, and startup aligns each Version row to it
    (product-owned rows, CTX-I1); it also sets which node a tool attaches to by default. Enforcement has two moments:
    - at build, registration ≡ handler (3): both refer to the name contract, so a typo fails the build and the
      literals once hand-copied in two places become one.
    - at boot (fail-fast), definition (1): the set and the seed manifest must name the same tools, checked before
      startup aligns any row, or boot fails — a rename where seed and contract disagree shows before any use. Alignment
      then gives every native name an ACTIVE tool row; a native name still without one after alignment is logged as an
      error, not a boot failure, because alignment runs after the service accepts requests.
  - native names are closed at build (no dynamic names) and have no aliases: an old name goes in the seed manifest's
    former-name list, and startup moves deployed rows and node wiring (CTX-A11). No one can edit or delete native
    tools. The boot check compares only that names exist; definitions are kept right by supply.
  - a read tool the seed manifest pairs with a tool (`standsWith`) stands on the operator tools' node whenever that tool
    stands there, linked or not, with definition and handler, judged by role as a linked tool is (MSF-I15). Only read
    tools are paired. The open op standing with edit ops (SV-I27) is the one non-read tool that stands unlinked.
  - Liquibase is not used: tool definitions and node wiring are data (versioned admin resources), not schema
    (`sl_version.md` §5 asymmetry 2, the tool fork-merge model).
- **See**: PL-I11 (how a node loads its tools, and the tools a node requires whether linked or not); the
  `/tool-authoring` skill (the places adding a tool touches)
- **Why**: availability and executability are split over three places, so missing one is a silent gap. That existing
  deployments' links are the deployment's decision is UX-I22 in operation: each deployment decides when it gets a tool (ADR 0058, ADR rrrewd).
  A paired read is part of the capability its tool already brought: an Issue write takes an Issue id, assignee or
  Branch versionId that only its read returns. When a read was split or renamed, existing deployments kept the write
  and lost the read until someone linked it, and the model, holding no way to read, reached for the wrong tool.

<!-- generated: spec-links — do not edit -->
- **Code**: `ComponentFactory#buildQuviBotToolHandlers` · `NativeToolContractValidator` · `SeedLoader#syncAllOnBoot` · `ToolName`
- **Tests**: `ComponentFactoryTest` · `NativeToolContractValidatorTest` · `NodeToolHandlersMatchRegistrationTest` · `SeedToolCompanionsTest`
<!-- /generated -->

## 4. Contracts

#### CTX-C1 · Supplying standard values at startup
- **When**: startup, after request intake opens, for each isolation unit's current main snapshot
- **Rule**:
  - align it; with nothing to change, nothing happens
  - with something to change, do not edit the live snapshot: commit a new one and align there. A
    normal restart never advances the version axis; only a startup with changed standard values
    advances it one step (CTX-A8)
  - the values before reverting stay in the previous snapshot; the reverted names are recorded in
    the new snapshot's commit record. Names that do not fit its width are left out and their count
    is recorded instead; comparing the two snapshots names them
- **See**: CTX-C2 · CTX-C3 · CTX-C4
- **Why**: a live snapshot is never rewritten, and what was reverted stays recoverable.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#startSyncAfterReady` · `SeedLoader#syncMainOf` · `SlBranchService#advanceMain` · `quvi-data/src/main/java/com/daquv/quvi/config/bootstrap/SeedLoader.java`
- **Tests**: `SeedCommitMessageTest` · `SeedLoaderTest`
<!-- /generated -->

#### CTX-C2 · Live Branches are aligned to the same standard values
- **Applies to**: every live Branch at startup
- **Rule**: align it; never compare with its fork point. No commit is made (CTX-A9).
- **Why**: no one can edit product-owned rows on a Branch either, so a value differing from the
  fork point is one a past startup aligned, or an old edit main would revert anyway. Read as the
  Branch's edit, it would keep the Branch from ever getting the next standard values.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#liveBranches` · `SeedLoader#syncBranch` · `SeedLoader#syncBranchesOf`
- **Tests**: `SeedLoaderTest`
<!-- /generated -->

#### CTX-C3 · Every main is aligned before any Branch
- **When**: startup
- **Rule**: align the main of every isolation unit first, then the Branches.
- **Why**: during alignment, requests read the previous standard values with new code, and user
  queries run on main. Aligning each unit's Branches right after its main would delay a later unit's
  main by the Branches of every unit before it.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#syncAllOnBoot` · `SeedLoader#syncBranchesOnBoot` · `SeedLoader#syncMainOnBoot`
- **Tests**: `SeedLoaderTest`
<!-- /generated -->

#### CTX-C4 · Rows with no code to run them are retired
- **When**: startup
- **If any**:
  - a tool row has no code to run it (a retired standard tool, **or** a deployment tool that does not run)
  - a `seed`-named prompt is no longer in the standard values
- **Then**: retire it in the same startup; unwire it if it is a tool
- **Otherwise**: leave it
- **Also**:
  - MCP tools have no row here and are not affected.
  - a standard prompt that was one `seed` and is now split into `seed - system` and `seed - user` (the
    manifest's `splitFrom`) moves the nodes wired to its old `seed` in the same startup: the user prompt
    becomes `seed - user`, and an empty system prompt becomes `seed - system`. A system prompt the operator
    chose stays.
- **Why**: a tool exists only if code runs it. A row with none does nothing when called and silently
  drops out of every assembly while wired. Outside tools attach through MCP. A node left on a retired
  prompt would run with no prompt and drop out the same way.

<!-- generated: spec-links — do not edit -->
- **Code**: `NativeToolCoverage#isUnhandled` · `SeedLoader#relinkSplitPrompts` · `SeedLoader#relinkTools` · `SeedLoader#retireStaleSeedPrompts` · `SeedLoader#syncTools`
- **Tests**: `SeedLoaderTest`
<!-- /generated -->

#### CTX-C5 · Getting an example
- **Applies to**: examples
- **Rule**: no deployment receives them. A deployment that needs one copies it; after that it is the
  deployment's value, with no link left to the standard values.
- **Why**: CTX-I4.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader` · `docs/context_examples/README.md` · `quvi-data/src/main/resources/seed/prompts.yaml`
- **Tests**: none
<!-- /generated -->

#### CTX-C6 · Unhandled tools are shown
- **Applies to**: a tool with a definition but no code to run it
- **If all**:
  - the tool list is being viewed
- **Then**: mark it there; not only in the startup log
- **Otherwise**: —
- **Why**: tools are managed where the list is viewed, not in the log.

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextEditController#tools` · `ListContextHandler#toToolItem` · `NodeToolRefLegibility#unhandledTag` · `ToolManagementService#toResponse`
- **Tests**: `NodeToolRefLegibilityTest`
<!-- /generated -->

#### CTX-C7 · A new isolation unit receives standard values when created
- **When**: an isolation unit is created
- **Rule**: align it at creation; it is never born with empty context.
- **Why**: an empty deployment answers nothing (§1); CTX-I8.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#seedInto` · `UniverseCrudService#assemble`
- **Tests**: `SeedLoaderTest` · `UniverseFirstAssemblyTest`
<!-- /generated -->

#### CTX-C8 · Standard prompt descriptions are a promise
- **Applies to**: a prompt's description under one context name
- **Evaluation**: first matching row, top to bottom

| # | Condition | wire |
|---|---|---|
| 1 | `seed - system` (system prompt), `seed - user` (user prompt) **or** `seed` (single prompt, no role split) | automatically when a node row is born (PL-I6c) |
| 2 | another `seed - …` (a variant) | not automatically; where several variants defeat the convention, the code names one |
| 3 | otherwise | — it does not begin with `seed`, so it is a deployment row |

- **Why**: default wiring finds standard prompts by name alone, so the names are a contract.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultNodeConfigSeeder#wireDefaultPrompts` · `DefaultPromptWiring#choose` · `NodeType#defaultUserPromptDescription`
- **Tests**: `DefaultPromptWiringTest` · `NodeConfigDefaultPromptWiringTest`
<!-- /generated -->

#### CTX-C9 · Language of the standard values
- **Applies to**: standard values
- **Rule**:
  - standard tool descriptions and parameters are **English only**
  - standard prompts: **the deployment picks an edition** with `quvi.seed.prompt-language` (`ko` by
    default, or `en`). The Korean edition sits at the manifest's `file`; others carry the same name
    under `prompts/<language>/`
  - Product skills (ACC-I5e) follow the same setting: the Korean edition is the manifest entry's `name`,
    `when` and `file`; another edition is the entry's `<language>` `name` and `when` and the body of the
    same name under `skills/<language>/`. The name is `Skill`'s argument, so it changes with the edition
  - a startup with a changed language has changed standard values: it aligns product-owned prompt rows
    to that edition (CTX-I1), leaving deployment rows and the owner space alone
  - the legacy-name migration (CTX-A3) compares fingerprints with the Korean edition's history only
- **See**: CTX-C10
- **Why**: customers never edit product-owned tool text, so nothing to choose per deployment, and
  English costs fewer tokens. Legacy-name rows were only ever Korean (ADR m2kq7v).

<!-- generated: spec-links — do not edit -->
- **Code**: `ProductSkills` · `SeedLoader#fingerprint` · `SeedPromptHistory#isStock` · `SeedPromptLanguage` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `ProductSkillEditionsTest` · `SeedPromptLanguageTest` · `SeedToolTextIsEnglishTest`
<!-- /generated -->

#### CTX-C10 · A missing prompt edition blocks startup
- **When**: startup
- **If any**:
  - any prompt of the chosen edition is missing
  - any Product skill of the chosen edition lacks its name, application condition or body
- **Then**: block startup
- **Otherwise**: align as usual
- **Why**: filling it from another language silently leaves two languages in one deployment's standard values.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProductSkills#requireEdition` · `SeedLoader#requirePromptLanguage` · `SeedPromptLanguage#requireAll`
- **Tests**: `ProductSkillEditionsTest` · `SeedPromptLanguageTest`
<!-- /generated -->

#### CTX-C11 · Prompts the code calls without wiring
- **Applies to**: a prompt the code calls by name, not through node wiring
- **If all**:
  - a deployment row exists under that name whose description is the role the code names
    (`system`, `user` **or** a variant's role such as `audit`)
- **Then**: read it
- **Otherwise**: read `seed - <role>`
- **See**: CTX-C8 (a variant is never wired; the code names it)
- **Why**: with no wiring to choose, the deployment row is how the deployment differs (CTX-A1), and
  a variant the code names has no wiring either.

<!-- generated: spec-links — do not edit -->
- **Code**: `PromptService#resolveCodeWiredContent`
- **Tests**: none
<!-- /generated -->

#### CTX-C12 · The execution carries which snapshot it reads
- **Applies to**: every place that reads context; it takes the coordinate as an argument
- **Evaluation**: first matching row, top to bottom

| # | Condition | read | stop |
|---|---|---|---|
| 1 | the coordinate was passed | that snapshot | — |
| 2 | not passed, on a path a person called | may resolve to the person viewing the screen: a convenience, not the coordinate's source | — |
| 3 | otherwise | nothing | yes (inspection cycle, scheduler, boot): say no actor exists, not that authentication is needed; that place authenticates nothing |

- **Also**: never fall back to the deployment's default Universe.
- **Why**: nobody choosing differs from choosing the default, and with several Universes that default
  is someone else's.

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextVersionResolver#currentUniverseId` · `ContextVersionResolver#resolve`
- **Tests**: `ContextVersionResolverHeadlessTest`
<!-- /generated -->

#### CTX-C13 · Where Tool Tuning is applied
- **Applies to**: the tool definitions and the tool responses of an agent that runs on a version
- **Rule**:
  - a description is replaced when node configuration resolves the tool definitions for that version
  - a response rule is applied at the one dispatcher every agent node's tool call passes, over
    every result it returns: a handler's response, a gate refusal and a handler failure alike
  - a rewritten error response stays an error response, text after the response envelope is kept, and a
    response that is not an envelope is left as it is
  - an MCP forward surface applies both halves, descriptions and response rules together, on the version its call
    reads: a connection that reads or is pinned to a Branch gets that Branch's, one on main gets none (CTX-I11)
  - an edit a person applies (a confirmation card, a Suggestion) applies none: a person, not an agent, reads its result
- **Why**: the model sees one place for each, so a rule cannot be skipped by a path that builds its own
  message, and a handler needs no change to be tuned.

<!-- generated: spec-links — do not edit -->
- **Code**: `ComponentFactory#standing` · `NodeConfigResolver#resolveToolDefinition` · `ResponseRewriter` · `ToolDispatcher#executeTool` · `ToolDispatcher#tune`
- **Tests**: `ABranchConnectionReadsThatBranchTest` · `ComponentFactoryTest` · `McpDataSurfaceDirectToolFailureTest` · `QuviRuntimeConfigurationProviderTest` · `ResponseRewriterTest` · `ToolDispatcherTuningTest` · `ToolSurfaceResolvesWithoutToolTuningTest`
<!-- /generated -->

#### CTX-C14 · A wired prompt is never deleted
- **When**: a delete targets a prompt
- **If all**:
  - the same Version's node wiring points at that prompt
- **Then**: reject the delete
- **Otherwise**: delete it
- **Also**: a created prompt starts wired to no node; a Semantic Layer level wires it on the Agent screen, on a Branch.
- **Why**: deleting it would leave that node with no prompt and stop its execution.

<!-- generated: spec-links — do not edit -->
- **Code**: `AddContextHandler` · `ContextUsageService#findPromptUsage` · `DeleteContextHandler`
- **Tests**: `DeleteContextHandlerTest`
<!-- /generated -->

#### CTX-C15 · A response format's description is not an edit target
- **Applies to**: response format edits
- **Rule**: the description is not an edit target.
- **Why**: it is never sent to the LLM, so editing it has no effect (`sl_version.md` §5, identification and exposure per
  type).

<!-- generated: spec-links — do not edit -->
- **Code**: `EditContextHandler`
- **Tests**: `EditContextHandlerTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions (false-positive prevention)

#### CTX-A1 · A product-owned row is never edited; to differ, add a deployment row beside it
- **Applies to**: a deployment that wants different context
- **Rule**: wiring a deployment row (non-reserved description) with a standard prompt's name to a node
  gives that deployment its own prompt. Tools and response formats cannot have a same-name deployment
  row; deployment-specific usage guidance goes in the owner space. A Branch can try other tool wording
  with Tool Tuning (CTX-I10), which never reaches main.
- **Why**: CTX-I1 reverts edits to product-owned rows and never touches deployment rows.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfigResolver#resolveContent` · `PromptManagementService#rejectIfProductOwned`
- **Tests**: `SeedLoaderTest`
<!-- /generated -->

#### CTX-A2 · Ownership is split by description for prompts, by name for the other two
- **Applies to**: deciding whether a row is product-owned
- **Rule**: prompts by description; tools and response formats by name. Only what a deployment owns can be created
  and deleted: prompts whose description does not start with `seed`, and custom context (memory, skill). Tools and
  response formats are product-owned, so there is no place to create them. Only custom context can be renamed.
- **Why**: only prompts stand as several rows under one name, a node choosing one. Prompt, tool and response format
  names are what node wiring points at, so those are not renamed.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedOwnership#ownsPrompt` · `SeedOwnership#ownsResponseFormat` · `SeedOwnership#ownsTool`
- **Tests**: `SeedLoaderTest`
<!-- /generated -->

#### CTX-A3 · Standard prompts under pre-reserved names are migrated by content
- **Applies to**: a deployment row seeded under an old name (`system`, `user`, `default`, …)
- **Evaluation**: first matching row, top to bottom

| # | Condition | migrate |
|---|---|---|
| 1 | its body matches no edition once seeded under that name | no: it stays a deployment row, its nodes unchanged; the standard value is aligned separately under the `seed` name |
| 2 | a live Branch has edited that old row | not yet (deferred) |
| 3 | otherwise | yes, to the `seed` name |

- **Also**: old editions are fingerprints frozen from repository history, so a row hand-seeded before
  it stays a deployment row. A commit from before wiring rode the version axis can hold migrated wiring
  with the old prompt name; when a node's `seed` name is absent from that version (main reverted to
  it), read the same standard prompt's old name.
- **Why**: a differing body is the deployment's own edit. Migrating under a Branch's edit would point its node
  at the standard value and drop the edit from execution.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfigResolver#lookup` · `SeedLoader#renamesHeldByBranches` · `SeedLoader#syncMainPrompts` · `SeedPromptHistory#isStock`
- **Tests**: `NodeConfigDefaultPromptWiringTest` · `SeedLoaderTest`
<!-- /generated -->

#### CTX-A4 · Only tools have names checked at startup
- **Applies to**: the startup check
- **Rule**: prompts and response formats are not checked.
- **Why**: a tool name is bound to its code, so a mismatch means the call cannot happen; the other
  two have nothing to define a mismatch against (CTX-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: `NativeToolContractValidator#verify` · `SeedLoader#syncAllOnBoot` · `SeedPromptLanguage`
- **Tests**: none
<!-- /generated -->

#### CTX-A5 · Only the owner space ships empty
- **Applies to**: what a deployment receives
- **Rule**: prompts, tools and response formats arrive filled; the owner space arrives empty.
- **Why**: from the code it looks like a missed seed, but it is CTX-I5 itself.

<!-- generated: spec-links — do not edit -->
- **Code**: `CustomContextNodesBackfill` · `ProductSkills` · `SeedLoader#seedInto` · `UniverseCrudService`
- **Tests**: `SeedLoaderTest`
<!-- /generated -->

#### CTX-A6 · Examples are product-made but go to no deployment
- **Applies to**: examples
- **Rule**: they are in the repository and the release, but startup does not read them.
- **Why**: not dead files; they sit where people read (CTX-I4).

<!-- generated: spec-links — do not edit -->
- **Code**: `docs/context_examples/README.md` · `quvi-data/src/main/resources/seed/prompts.yaml`
- **Tests**: none
<!-- /generated -->

#### CTX-A7 · Envelope variants split by agent configuration stay in the standard values
- **Applies to**: a node's user prompt whose data slots differ by agent configuration
- **Rule**: all variants are in the standard values, though a deployment uses one. An exception to CTX-I3.
- **Why**: the axis differs: CTX-I3 splits by business domain, these by agent configuration. And
  they are not instructions but **the envelope of each question's data**, which no deployment authors;
  with no room for curation, carrying them encroaches on nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeType#defaultUserPromptDescription` · `SeedLoader#syncMain` · `quvi-data/src/main/resources/seed/prompts.yaml`
- **Tests**: none
<!-- /generated -->

#### CTX-A8 · A change in standard values advances the version axis one step
- **Applies to**: a startup's commit (CTX-C1)
- **Rule**: a startup where nobody did anything can commit; one with nothing to change does not, so
  normal restarts add no commits.
- **Why**: the live snapshot stays unedited.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#planWiring` · `SeedLoader#syncMainOf`
- **Tests**: `SeedLoaderTest`
<!-- /generated -->

#### CTX-A9 · Branch alignment makes no commit
- **Applies to**: aligning a live Branch (CTX-C2)
- **Rule**: no commit is made. Rows edited after the fork are kept, meaning decide: deployment rows only
  / any row differing from the fork point. An item changed to main's value is not a conflict.
- **Why**: a Branch has no commit to revert to, so overwriting an edit there loses it. An aligned row
  equals main, so merge has nothing to choose (`sl_version.md`).

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#syncBranch` · `SeedLoader#syncTools` · `SlVersionDiffService#isProductOwned`
- **Tests**: `SeedLoaderTest`
<!-- /generated -->

#### CTX-A10 · Supplying standard values cannot be turned off
- **Applies to**: CTX-C1
- **Rule**: there is no switch.
- **Why**: off, product-owned rows go stale against the code and break. A deployment differs through
  deployment rows and the owner space.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#startSyncAfterReady` · `SeedLoader#syncAllOnBoot`
- **Tests**: none
<!-- /generated -->

#### CTX-A11 · A tool's former names are migrated, not run
- **Applies to**: former names a renamed tool lists in the standard values
- **Rule**: the handler does not accept them; startup migrates deployment rows under them. Only values
  people wrote for comparison (such as per-tool test limits) fold a former name into the current one
  when read; startup does not migrate those.
- **Why**: one name runs; the others exist only to be moved.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader#activeFormer` · `SeedLoader#relinkTools` · `ToolName#canonicalKey` · `ToolName#matches`
- **Tests**: `AxisEvaluatorTest` · `DefaultWiringUsesOnlyCurrentToolNamesTest` · `SeedLoaderTest`
<!-- /generated -->

#### CTX-A12 · A response rule is matched by message text, so a code change can leave it matching nothing
- **Applies to**: a response rule that names part of the original message
- **Rule**: handlers have no stable key for their messages, so the rule matches on the error code and a
  part of the original text. When the handler's text changes, the rule stops applying and nothing fails.
  The log line written each time a rule applies is how to tell a rule that works from one that does not.
- **Why**: a catalog of message keys would put every handler message behind an indirection to serve a
  trial layer. That cost is taken only if tuning proves to be used.

<!-- generated: spec-links — do not edit -->
- **Code**: `ResponseRewriter` · `ToolTuningService#tune`
- **Tests**: `ResponseRewriterTest`
<!-- /generated -->

## 6. Out of scope

- **Running the version axis** (branch, merge, revert, which snapshot an edit lands on): `sl_version.md`;
  here only that standard values sit on it.
- **Which item a node refers to**: `agent.md`.
- **The places adding a tool touches**: the `/tool-authoring` skill; here only when a tool is exposed (CTX-I12).
- **How to write tool descriptions and parameter schemas**: the `/tool-authoring` skill; here only
  where they come from and who edits them.
- **Scope, injection and activation of owner-space instructions**: `agent_custom_context.md`.
- **Storage boundaries and schema changes**: `data_layer.md`.
- **Whether a prompt is good**: curation quality belongs to the evaluation harness.

## Appendix

### Open questions

- **How a deployment learns that standard values added an item**: only the startup log, so nothing tells
  it an upgrade brought a prompt the business domain needs adjusted. Together with the unhandled-tool mark
  (CTX-C6), or a separate signal: undecided.
- **CTX-A9 — which rows edited after the fork are kept?** Read alone it could keep product-owned rows
  differing from the fork point, which CTX-C2 never compares. Today the code keeps only deployment rows.
