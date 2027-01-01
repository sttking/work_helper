# Agent — Business Intent

> ID prefix: PL
> Related: `../adr/0001-smq-deprecation.md`, ADR [0014](../adr/0014-pipeline-config-set-redesign.md) (decision
>   narrative), `nl2sql_runtime.md` (SQL execution the nodes call), `mcp_server_forward.md` (operator tools), `suggestion.md` (Prospector, a BOT node), `sl_version.md` §6,
>   `auth_and_roles.md` (who may edit node config).

## 1. Purpose / Why

Agent settles every quvi-data execution unit that calls an LLM as one domain: **managing the common settings of each
NodeType, and injecting trace dependencies when a workflow node is created**. Those two are all it owns. AgentType
separates the established agents: NL2SQL (natural language to SQL), BOT (agents that work on the Semantic Layer and
context: the agent that edits them, and Prospector, which leaves Suggestions),
ORCHESTRATOR (the chat business agent that calls the data surface over MCP). quvi-data runs no tool loop: every node is
a settings row that tags, custom context and the node editor read, and no executor in quvi-data builds them.
**UTILITY** holds the nodes that fit none of them (the Document Indexer and the label review, each called on its own,
and the context compaction several agents' turns share) (PL-I2b). **Execution topology
is not a settings surface; code holds it** (PL-I4): operators touch only per-node settings and the on/off of optional
nodes, and a reordering edit could not hold anyway (no SQL, no Column Label node). A node config row belongs to one
NodeType for good (PL-I3), so no baseless combination exists for runtime to hide with a silent skip.

## 2. Vocabulary

### States

| State | Of | Meaning |
|---|---|---|
| optional | NodeType | Does not run until an operator turns it on (default off). The enum's optional flag is the single truth. |
| required | NodeType | Not optional. Seeded and backfilled by default (PL-I6, PL-I6b). |
| main scope | resolve | The Universe's **active main versionId**. Cached (PL-I8). |
| branch scope | resolve | A branch versionId. Never cached. |
| write-locked | version | A PR on it is open, merged or closed. Resolve saves nothing to it (PL-I6b). |
| Resident | (node, tool) | The tool is loaded with its definition from the first call. |
| Deferred | (node, tool) | The tool is loaded by name only until expanded. |

### Actions

| Action | Meaning |
|---|---|
| resolve | Build the settings an execution runs on for (Universe, versionId, optional agentScope). |
| seed | Create default rows for the required NodeTypes in a version with zero node config rows. Once per version. |
| backfill | Add a default row for each non-optional NodeType missing from a version that has rows. |
| wire | Write a node config row's system and user prompt selection by the naming convention (PL-I6c). |
| classify | Split one resolve result by AgentType for each execution pattern. A filter, not a validation. |
| cache | Keep a main-scope resolve result for reuse under (Universe, versionId). |
| evict | Remove the Universe's main-scope cache entry. |
| build | Create a node in the executor from its config row. |
| skip | Go on without building a node; nothing is thrown. |
| throw | Fail assembly with an error. |
| run | Execute a built node in the turn. |
| list | Offer the values selectable for a wiring field. Core does it, not the channel. |
| apply | Lay an Effort Preset's thinking level over one node's config for one question; nothing is stored. |
| validate | Accept or reject a wiring value when it is saved. Core does it, not the channel. |
| load | Put a tool into an LLM call, with its definition or by name only. |
| expand | The model calls `LoadTools` for a Deferred tool; its definition is loaded from the next call on. |
| replace | Rewrite a message already in the conversation in place, instead of appending. |
| append | Add a message at the end of the conversation, after what it already holds. |
| ignore | Treat a stored row as absent when it is read. |

### Other terms

- **AgentType**: the kind of agent: one per established agent (`NL2SQL`, `BOT`, `ORCHESTRATOR`) and `UTILITY`
  for the rest (PL-I2b). The code enum is the single truth.
- **NodeType**: the kind of node responsible for one step in an agent. An enum.
- **allowed AgentTypes**: the AgentTypes a NodeType may join. The NodeType holds them, and they never change at
  runtime.
- **node config**: one settings row of one NodeType in one version of one Universe: context name, system and user
  prompt selection, tool list, LLM override. The unit of the configurable surface; it holds no execution order or
  branching. Its selections are its **wiring**. Cells the LLM override leaves blank follow the model the caller
  answers with.
- **settings bundle**: all node config rows of one version, for every AgentType at once (PL-I5). A user reaches it
  through their Universe; it does not differ per person (UNI-I9).
- **Effort Preset**: one of four fixed levels (`none`, `low`, `medium`, `high`) a question may run on. Each node config
  may set its own thinking level (effort) for each preset; a preset it leaves empty follows the node's effort.

## 3. Invariants

### Mapping (NodeType ↔ AgentType)

#### PL-I1 · The NodeType's allowed AgentTypes are the single truth of the mapping
- **Applies to**: every reader of the NodeType ↔ AgentType mapping
- **Rule**: the node lists in admin and console, runtime's classification by type, and this spec's table all
  follow the enum.
- **Why**: a scattered mapping breeds baseless combinations that runtime hides with a silent skip; one place makes a
  violation show when a NodeType is added.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#nodeOptions` · `NodeOrder#nodesInOrder` · `NodeType#allowedIn` · `QuviRuntimeConfigurationProvider`
- **Tests**: `NodeEditorSurfaceTest` · `NodeTypeMatrixTest`
<!-- /generated -->

#### PL-I2 · Every NodeType belongs to at least one AgentType
- **Applies to**: every NodeType
- **Rule**: an orphan NodeType (no allowed AgentType) does not exist. A unit test enforces it.
- **Why**: an orphan NodeType is meaningless.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeType`
- **Tests**: `NodeTypeMatrixTest`
<!-- /generated -->

#### PL-I2b · UTILITY holds what fits no agent, and a node leaves it when it becomes one
- **Applies to**: the AgentType of a new or changed NodeType
- **Rule**:
  - a node that belongs to none of the established agents (NL2SQL, BOT, ORCHESTRATOR) goes in `UTILITY`. Its name says
    nothing about the work, so whatever lands there keeps it true.
  - a node that runs a tool loop or takes custom context has become an agent: it joins an established agent or gets a
    AgentType of its own. Prospector left this way for BOT: what it leaves is operator edit tool names and arguments.
  - `UTILITY` is not a custom context target (ACC-I7b): that axis says which agent an item loads into, and no node
    here takes one.
- **Why**: a name for the work in the bucket goes false the first time something else lands there; `ANALYTICS` did,
  holding authoring helpers, a document indexer and an agent. ADR
  [w4ut3k](../adr/w4ut3k-utility-holds-what-fits-no-agent-and-prospector-joins-bot.md).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentType` · `CustomContextAgentTypes#loadable` · `NodeType`
- **Tests**: `NodeTypeMatrixTest` · `RetiredAnalyticsTagReadsAsItsNodesTypesTest`
<!-- /generated -->

#### PL-I3 · A combination that violates the mapping cannot be made
- **Applies to**: node config rows
- **Rule**: a violation is structurally impossible, not refused. A row is for one NodeType and that NodeType's allowed
  AgentTypes are fixed, so a row for "a node not in this AgentType" cannot exist. Runtime classifies a
  Universe's node config rows into per-AgentType units for each execution pattern.
- **Why**: since a violating combination never exists, there is nothing to refuse or throw; classifying is a plain
  filter, not a check.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfig` · `NodeTypeConverter` · `QuviRuntimeConfigurationProvider`
- **Tests**: none
<!-- /generated -->

### Topology

#### PL-I4 · Execution topology is code's, not data
- **Applies to**: node execution order, branching and conditional skips
- **Rule**: node config holds only per-node settings (prompt, tool, response format, LLM). Each AgentType's
  execution flow is fixed in its component set and executor.
- **Why**: editable topology is an illusion under code dependencies (§1) and hinders adding independent nodes.
  Code-held topology keeps adding a node simple and narrows the settings surface to the part that means something.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfig` · `NodeOrder` · `NodeOverride`
- **Tests**: none
<!-- /generated -->

### Settings / lifecycle

#### PL-I5 · One version holds the node config of every AgentType
- **Applies to**: the settings bundle
- **Rule**: there is no bundle per AgentType and no agent choice. Runtime classifies the one bundle by
  AgentType for each execution pattern.
- **Why**: the former five pipeline foreign keys per bundle, one per AgentType, added complexity with no real
  value of separation. The unit of settings is user/common, not AgentType.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfig` · `NodeConfigResolver#resolve` · `QuviRuntimeConfigurationProvider`
- **Tests**: none
<!-- /generated -->

#### PL-I6 · The first resolve of an empty version seeds and goes on
- **When**: a resolve
- **If all**:
  - the version has zero node config rows
- **Then**: seed the required NodeTypes' defaults once, and go on with the result; do not throw
- **Otherwise**: backfill what is missing (PL-I6b)
- **Also**: a new Universe with no node config is normal; nothing is provisioned at Universe creation (lazy seed). A
  branch copies its source's wiring at fork, so it is normally not empty.
- **See**: PL-I6b (write-locked versions) · PL-C1
- **Why**: the enum is the mapping's single truth, so code knows the required set and can fill an empty Universe.
  Throwing on an empty definition as drift was left over from operators defining everything in the DB; now an empty
  Universe is uninitialized, not misconfigured.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultNodeConfigSeeder#buildDefaults` · `DefaultNodeConfigSeeder#seedIfAbsent` · `NodeConfigResolver#doResolve`
- **Tests**: `NodeConfigResolveOnFrozenVersionTest` · `NodeConfigResolverDefaultSeedTest`
<!-- /generated -->

#### PL-I6b · Resolve backfills missing non-optional nodes in a Universe that has rows (self-heal)
- **When**: a resolve of a version that has node config rows
- **If all**:
  - a non-optional NodeType of the enum has no row in it
- **Then**: backfill it with the default: context name, prompt wiring (PL-I6c), and the default tools if the node calls
  tools
- **Otherwise**: leave the rows as they are
- **Also**: on a write-locked version, this backfill, the seed (PL-I6) and the wiring fill (PL-I6c) are not saved; they
  are built inside that resolve only. The version's catalog is fixed too, so the result equals what saving would give.
- **Why**: seeding fills only empty Universes, so a required node added to the enum later stays absent from existing
  ones. A hand-kept allowlist for the backfill would miss each new required node, leaving its prompt on no node row
  (silent degrade) or throwing on required resolve; a later required node really was missed that way. Comparing against
  the whole enum generalizes the heal. An open PR is a freeze, so a read that writes rows would apply something other
  than what the approver reviewed.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultNodeConfigSeeder#buildDefault` · `NodeConfigResolver#backfillMissingNonOptional` · `NodeConfigResolver#writable`
- **Tests**: `NodeConfigResolveOnFrozenVersionTest` · `NodeConfigResolverBackfillTest`
<!-- /generated -->

#### PL-I6c · A node row is born wired, by description naming convention
- **Applies to**: the prompt wiring of a node config row
- **Evaluation**: first matching row, top to bottom

| # | Condition | wire |
|---|---|---|
| 1 | the row is being created (seed, backfill, or turning a node on in the editor) | yes |
| 2 | an existing row has both system **and** user blank | yes, at resolve (self-heal) |
| 3 | otherwise | no; the value is the operator's |

- **What is written**: among the live prompts under the node's context name, system gets `seed - system`, and user
  gets `seed - user`, or `seed` when there is none (the standard prompt names, a promise kept in `context.md`). A node
  whose standard prompt does not follow the convention gets its name from the enum (SQL_AGENT → `seed - user.gettable`,
  PL-A4). A name not in the catalog is not written.
- **Why**: a blank wiring cell means not "runs without a prompt" but "does not run": with both blank no prompt is
  assembled, so such a row is no operator choice. Universes born while seeding filled only the context name had BOT
  and NL2SQL stalled until an operator picked each node's prompt by hand, though every standard prompt was in place; the
  old initializer's per-node wiring table was lost on the move to node config rows. Choosing by convention, not a table
  in code, means a new standard prompt needs no table edit.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultNodeConfigSeeder#wireDefaultPrompts` · `DefaultPromptWiring` · `NodeConfigResolver#healUnwiredPrompts` · `NodeConfigResolver#newConfig`
- **Tests**: `DefaultPromptWiringTest` · `NodeConfigDefaultPromptWiringTest` · `PromptDiffLeavesNodeWiringTest`
<!-- /generated -->

#### PL-I7 · An optional node does not run until turned on; a required node is seeded
- **Applies to**: every NodeType
- **Rule**: an optional NodeType is off by default and runs only after an operator turns it on; seed and backfill
  exclude it. A required NodeType is guaranteed by seed and backfill. Which is optional is the enum's optional flag.
- **See**: PL-A1
- **Why**: optional nodes are add-on, independent functions, with no business reason to force them on every Universe;
  an operator opt-in fits their meaning.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultNodeConfigSeeder#buildDefaults`
- **Tests**: `NodeConfigResolverBackfillTest` · `NodeConfigResolverDefaultSeedTest` · `NodeEditorSurfaceTest`
<!-- /generated -->

### Editing surface

#### PL-I7b · Core lists and validates wiring values, not the channel
- **Applies to**: a value chosen for a node's wiring (prompt description, tool name)
- **Evaluation**: first matching row, top to bottom

| # | Condition | list | validate |
|---|---|---|---|
| 1 | the value is already stored on the row | yes, with a reason tag | accept |
| 2 | a prompt description live under the node's context name | yes | accept |
| 3 | a tool name that is an active native tool with a handler for that node, **or** one a connected MCP Server offers | yes | accept |
| 4 | otherwise | no | reject |

- **Why**: free input saves typos, which end not in an error at run time but in a silent drop with one log line, far
  from whoever made the edit. Validation in the channel splits validity as channels multiply. Passing stored
  values serves the same goal: otherwise a node with a stale mapping could not save a tool fix without also fixing its
  prompt, and the channel would hold an unrelated edit hostage. Filtering native tools by handler is a fact code
  decides, not a value operators fix; without it, a tool that fails with `Unknown tool` on every call would be offered.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeEditorService#apply` · `NodeEditorService#checkedDescription` · `NodeEditorService#checkedToolNames` · `NodeEditorService#promptChoices` · `NodeEditorService#toolChoices` · `WiringVersioning#checkedDescription` · `WiringVersioning#checkedToolNames` · `WiringVersioning#importNodes`
- **Tests**: `AgentWiringSettingAreasTest` · `NodeEditorSurfaceTest`
<!-- /generated -->

#### PL-I7c · A node's context name is set by the product and is not edited
- **Applies to**: a node config's context name
- **Rule**: the value is at once the prompt name and the response format name; no surface edits it.
- **Why**: one wrong letter makes the node lose its prompt **and** its response format, and both missing pass
  silently without stopping execution. A freely typed name would be a nameless switch that turns the node off.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfigPatch` · `NodeEditorService#apply` · `WiringVersioning#importNodes`
- **Tests**: `NodeEditorSurfaceTest`
<!-- /generated -->

#### PL-I7d · Where wiring is edited, what the node receives can be read alongside
- **Applies to**: the place where a node's wiring is edited (the Agent screen)
- **Rule**:
  - while choosing, the wired prompt's body, each tool's loading (Resident or Deferred), the response format and the
    custom context slot can be read while choosing
  - it is also the browser surface for editing context (CTX-I9, ADR ox6byw). Viewing and editing are one place: prompt
    choice, adding and removing tools, and the override are edited where the node is read; there is no separate place to edit it
  - wiring and prompt bodies are both version values, edited on the branch the version bar points to and raised to main
    by PR (SV-I1, SV-I13). Wiring choices are saved to the branch together
  - one core read answers "what does this node receive", on the same path as the resolve execution uses; the wiring
    screen shows that one read
  - it can resolve unsaved choices, which saves nothing
  - all prompts and response formats can be narrowed by agent type, and the tag is
    edited there, on the branch like other wiring (UX-A7); custom context can be browsed as universe-owned items
    or, for an operator, one named user's personal items (TUI-C13, ACC-C6)
  - a tool the product puts on this node by default that the node does not have is marked as a state, not a fault,
    with what turning it on does: on a BOT node it reaches the agent and its MCP surface once merged. A tool that
    stands on a BOT node with a linked one (CTX-I12) is not marked, since the agent already receives it
  - the screen reads through the read tool the agent has, `ListContexts` area `agentNodes`, whose views give what the
    screen's own requests give, for the same person on the same Version: the nodes grouped by agent, one node's editor,
    what one node receives (on the saved wiring or on unsaved choices), every prompt, tool and response format with its
    body and id. They are read by whoever reads the area; no tool reads them for the screen alone
- **Why**: deciding what to attach means seeing what it says; picking names here and reading bodies elsewhere ends in
  assembling by memorized names. Several read channels are harmless, having no state to split, but two screens
  resolving on their own would show different things, and split write channels split validity and defaults. Default
  wiring applies only when a node is made (CTX-I12), so a tool shipped later is missing on every existing node and
  nothing else shows it; it is not a warning because an operator may keep it off on purpose. What the screen reads,
  the agent can read too, so a screen never shows a person something the agent cannot read (UX-I20).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentNodeConfigController` · `AgentNodeViews` · `NodeConfigResolver#resolveOne` · `NodeContextViewService#view` · `NodeEditorService#toolChoices` · `NodeToolRefLegibility#unreceivedDefaultTag`
- **Tests**: `AgentNodeViewsTest` · `AgentUnreceivedDefaultToolTest` · `NodeContextViewServiceTest`
<!-- /generated -->

### Cache

#### PL-I8 · Resolve caches main scope only; branch scope is resolved fresh every time
- **Applies to**: resolve results
- **Rule**: the cache key is (Universe, versionId), and that versionId is the actual main commit id, so when main
  advances the key changes and a new entry starts.
- **Why**: main-scope prompt, tool and response format content is immutable within a commit, so the cache is stable.
  On a branch users change content freely, so caching risks staleness, and in so short a context the gain is below the
  noise.

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextVersionResolver` · `NodeConfigResolver#evictCache` · `NodeConfigResolver#resolve`
- **Tests**: none
<!-- /generated -->

#### PL-I9 · The main-scope cache is evicted after the Universe's settings change
- **Applies to**: every path that changes a Universe's node config, prompts, tools or response formats
- **Rule**:
  - evict that Universe's main-scope entry after a change to main commits. Branch scope has no cache and is unaffected
    (PL-I8)
  - (a) direct admin edits (the prompt, tool and response format management API, and node config saves) and Semantic
    Layer import at any scope land only on a live Branch, because the write gate rejects the active main. They owe no
    eviction: Branch scope has no cache (PL-I8), so no stale main entry can result
  - (b) Semantic Layer paths that bring prompt, tool, response format or wiring changes into a main commit (branch →
    main merge) evict after commit. They go through one event, because these paths have many callers (web, console,
    the operator tools) and per-caller evicts would scatter
- **Why**: serving the old definition after a change means the operator's edit never lands. Without (b), a prompt
  fixed through the operator tools and merged would stay stale until a pipeline reset.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentConfigCacheInvalidator` · `NodeConfigEditService#save` · `SlMergeService`
- **Tests**: `ImportWritesOnlyToAWritableBranchTest` · `NodeConfigCacheHoldsOnlyCommittedResolvesTest` · `NodeConfigEditCommitInvalidationTest` · `PromptMergeMainCacheInvalidationTest`
<!-- /generated -->

#### PL-I10 · The loop cap is set per node kind
- **Applies to**: every node that loops calling tools
- **Rule**:
  - loops of different nature do not share one value. An operator can set it per node, and each node kind has its own
    value for when none is set
  - seed writes the node kind's default cap as the override's `maxIterations` **value**. Only blank cells of rows made
    before seeding fall back to the enum value
- **Why**: tool-calling nodes do work of different size; a node editing several artifacts under the cap of one that
  builds a query is cut off before finishing, and the cut shows as a half-done answer, not a failure. An artifact
  authoring node really hit this ceiling, and the workaround (a floor for that node alone) is needed again at the next
  node. A cap that lives only as a code fallback is a number operators can see nowhere in settings.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultNodeConfigSeeder#defaultOverrideJson` · `NodeConfigResolver#ensureSystemManagedToolConfig` · `NodeType`
- **Tests**: `DefaultNodeConfigSeederOverrideTest` · `NodeConfigResolverDefaultSeedTest`
<!-- /generated -->

### Loading tools

#### PL-I11 · A tool-calling node loads Resident tools with definitions and Deferred tools by name
- **Applies to**: each tool linked to a tool-calling node, whatever the tool count
- **Evaluation**: first matching row, top to bottom

| # | Condition | load |
|---|---|---|
| 1 | the tool is `Skill` **or** `AskUserQuestion` | with definition (Resident), on every node |
| 2 | the node's override sets `residentTools` **and** lists the tool | with definition (Resident) |
| 3 | the node's override sets `residentTools` | by name (Deferred) |
| 4 | a manifest tool whose `residentIn` lists the node type | with definition (Resident) |
| 5 | otherwise | by name (Deferred) |

- **Also**:
  - row 5 covers every tool outside the manifest: external MCP tools on the node, and the data surface's
    `ListTables` and direct tools
  - the model expands Deferred tools with `LoadTools`. A node whose linked tools are all Resident is not given
    `LoadTools`. The executor makes `LoadTools`; it is no seed row, and it does not stand on the external MCP surface
    (MSF-I12)
  - `residentTools` is a node override field. Unset (`null`) follows row 4; set, it **replaces** them,
    so an operator can raise a tool the manifest defers and demote one it keeps Resident. An empty list is a value, not
    unset: every tool but the two of row 1 is Deferred. An operator sees each tool's loading mode
    and switches it per node; switching back to the product default stores `null`. Names are matched case-insensitively
    and a name the node does not link is ignored
  - Resident belongs to the (node, tool) pair, so by default the manifest's `residentIn` (node types) decides it, not the tool
    definition: the query agent's `GetTableSchema` is Resident, the operator tools' is Deferred. The test is **whether the
    node calls it in nearly every task**; an important but rare tool is Deferred. Everything starts Deferred and is
    raised once use shows the need
  - a manifest tool whose `requiredIn` lists the node type stands on that node even when its wiring lacks it — every
    Universe and every version gets it, a merged main included, without a write. The node editor and the
    `agentNodes` settings card refuse a tool list without it, and the Tools card marks it required. Required widens
    nothing: the role filter still hides or replaces it for a person whose roles do not load it, and it loads
    Resident or Deferred by the rows above. A tool is required where the node cannot do its work without it — the query
    agent's `ExecuteSql` — or where the agent needs it to attach any other tool by a card (opening a Branch, reading and
    changing node wiring, the Pull Request and its merge): `CreateBranch`, `ListContexts`, `EditContext`,
    `EditVersions` (PL-I11) — or where the operator surface would otherwise lack a screen's work: the read/edit pair of the
    Resources, QuFeed, Pipelines, Universes and Issues screens, so a deployment whose stored wiring predates a pair still offers it.
    With the card path's tools required, a tool missing from the operator tools' node is attached by a card put to the
    person, not only on the Agent screen
  - the conversation is the evidence of expansion: a successful `LoadTools` result left in it is the record, and the
    next turn continues from it. When compaction or truncation removes that result, the schema is gone from the
    model's view too, so the tool is Deferred again
  - the Deferred name list is the same whatever has been expanded. It is shown grouped under the manifest's `group`
    heads, each with the question its group answers (`groups[].when`); this is display only and locks nothing
  - a group's question stands only when every tool of that group stands on the node, Resident or Deferred. When only
    some do, the head stands alone and each of its Deferred tools carries the first sentence of its own description
    instead
- **Why**: a tool loaded with its definition costs input on every call, per turn, and external MCP tools make the count differ per deployment; even a node with few tools need not
  carry a rare tool's definition each call. Deferring schemas behind names matches retrieval's rule of loading a small
  catalog whole and leaving the choice to the LLM (SLR-I1, SLR-I3):
  no search narrows it, and lexical search goes on top the day the name list grows too long. quvi-data cannot control the
  count of tools outside the manifest, so their default is not loading. Which tools a node calls in nearly every task
  differs by business domain, which one manifest per product cannot express; the node override lets each deployment
  raise what its domain uses. A custom skill list stands in the system prompt, and with its tool loaded by name only that list would lie;
  asking back is needed at any time, and if expanding came first the model would guess instead of asking. If
  `LoadTools` were a linked seed row, existing deployments that never linked it would keep their Deferred tools locked
  for good, having no way to expand, and its name enum differs per node. A group's question speaks for every tool in
  the group; shown over a node that carries only part of it, it sent the model to a standing tool for the work of a
  missing one (to read an Issue, it called the Branch-opening tool over and over). A tool's first sentence speaks only
  for that tool. A separately kept expanded set would have to
  be reconciled with the conversation on every session restore, cancel and compaction. Marking expansion in the list
  would change the system prompt on every call and break the prompt cache.
  - Deferring here is quvi-data's own, not a provider's. A provider that defers on its side declares every tool up front,
    keeps the deferred ones out of the cached head and adds an expanded definition into the conversation, so the
    prompt cache holds; gemini and vllm offer no such thing, and the rule has to hold on every provider. A model can
    call only a tool whose definition stands in the request's tool definitions, so the schema in the `LoadTools`
    result alone is not enough: the expanded definition joins the tool definitions from the next call on. **That
    change to the head of the prompt loses the prompt cache once per expansion, and this is accepted.** The list
    stays the same for as long as the conversation does, so the cache holds again from the following call. It holds
    across turns too, the same on every tool-calling node that continues the earlier turn's conversation as sent: the `LoadTools` result travels in that conversation,
    so the next turn starts with the tool already expanded. A turn expands again only where that result is not in
    what it continues: an earlier turn that stands as a replay rather than its kept conversation, or a compaction that
    folded the result into its summary.
  - The miss is kept rare by Resident, not removed: a tool a node expands in nearly every conversation fails the
    Deferred test and belongs Resident. The two ways that remove it cost more. Loading every definition keeps the
    head fixed, but the definitions fill the context, the choice degrades as the count grows, and the count of
    external MCP tools is not quvi-data's to bound. One general tool that takes a tool name and its arguments keeps the
    head fixed too, but the provider then checks no arguments against the tool's schema, and everything that decides
    by tool name (trace, guardrails, Suggestions) has to look inside it.

<!-- generated: spec-links — do not edit -->
- **Code**: `ToolDeferral`
- **Tests**: `AgentWiringSettingAreasTest` · `NodeEditorSurfaceTest` · `ToolDeferralTest`
<!-- /generated -->

### Effort Preset

#### PL-I15 · A question runs on at most one Effort Preset, and it sets only the thinking level of the nodes that define it
- **Applies to**: every question run, and every node that runs for it
- **Evaluation**: first matching row, top to bottom

| # | Condition | apply |
|---|---|---|
| 1 | the version the question runs on has Effort Presets off | no preset |
| 2 | the request names a preset | that preset |
| 3 | the version sets a default preset | the default preset |
| 4 | otherwise | no preset |

- **Also**:
  - applying a preset sets the thinking level of each node whose config sets a level for it, over the node's own
    effort; every other item of that node, and every node that sets no level for it, keeps its node config
    (UNI-C7).
  - the switch and the default are version values (SV-I18), and the per-preset levels are node config (SV-I16): they
    are edited on a branch and reach main by merge.
  - a request naming a preset that is not one of the four is refused. In chat the pick belongs to the conversation:
    the chat sends it with each question, and quvi-data keeps it with the conversation and uses the kept one when a
    question names none. Below the Effort Preset floor (CW-I14) a chat pick does not apply and row 3 decides.
  - each turn records the preset it ran on and, with it, the thinking level each node answering the question ran on —
    marking where the preset set none for that node — and Trace shows both with the turn. A clarification answered
    later resumes on that recorded preset, whatever has been picked or set since.
  - a place that offers a preset — the version's default, the chat chip, an Eval Run's level — keeps offering a preset no
    node sets a level for, and says beside it that picking it changes no node.
  - a node run outside any question (a utility run) has no request, so row 3 decides.
  - a stored level that names a preset or an effort code no longer defines is refused on save.
- **Why**: one level for every node raises nodes whose job never needs thinking and answers with combinations
  nobody tested, while a node an operator fixed for speed would ignore a single level while the pick still shows
  as chosen. Fixed levels give chat, the API and MCP one vocabulary, and per-node values let operators decide what "high"
  means for each node and test it on a branch. A pick kept per conversation instead of per account keeps a chat
  choice out of the same account's API and MCP answers (ADR k5h14q). A turn no request names takes the
  version's level, or one Eval Case would be graded on a different level depending on who ran it (ADR dyrhyv). A
  preset no node defines still shows as picked while every node runs on its own effort, so runs meant to compare
  levels all run alike unless the picker and the record say so.

<!-- generated: spec-links — do not edit -->
- **Code**: `EffortPresets#applyTo` · `EffortPresets#definedBy` · `EffortPresets#nodeEfforts` · `EffortPresets#resolve` · `NodeOverrideChoices#presetEffortsRefusal` · `QuviRuntimeConfiguration#nodeEfforts` · `QuviRuntimeConfigurationProvider` · `SessionService#effortPresetOf` · `SettingController#getSetting` · `TurnAssemblyRecord#latestNodeEfforts` · `VersionSettingService#patch`
- **Tests**: `EffortPresetRecordsWhatEachNodeRanOnTest` · `EffortPresetSetsOnlyItsNodesTest` · `ImportedPresetEffortsTest`
<!-- /generated -->

### Stored node names

#### PL-I12 · A stored node name that code does not define is skipped on read
- **Applies to**: node names stored in node config rows, in custom context's node grouping, and in execution records;
  they outlive the code that drops a node
- **Rule**:
  - such a row is ignored where it is read. For execution records: decide: ignored as well / read under its own name
  - the queries that return node config filter out rows with no node, so startup wiring reconciliation, resolve, the
    editor, and fork, diff, merge and export never see them
  - such a row is deleted only when its whole scope is: version deletion and Universe dissolution delete it too. There
    is no other path that deletes it
  - diff apply and Semantic Layer import skip unknown node names
  - node names in the seed manifest (`defaultIn`, `residentIn`) are outside this rule: they ship with the code, and an
    unknown one stops startup
  - the filtering is not in SQL: known names written into SQL would be a second copy of the enum, and fixing one side
    would silently drop rows of known nodes
- **Why**: throwing on such a row would stop every startup that passes that query. A changeset aligning every
  deployment's rows with the code does not run on installs laid without Liquibase history, and in a rolling deploy old
  instances still write old names after it; only a tolerant reader guarantees it. So dropping a node is deleting one
  enum line. ADR
  [83buhx](../adr/83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md).

<!-- generated: spec-links — do not edit -->
- **Code**: `CustomContextNodes` · `NodeConfigRepository` · `NodeType#byStoredName` · `WiringVersioning#importNodes`
- **Tests**: `NativeToolDefaultsTest` · `UnknownStoredNodeNameIsSkippedTest`
<!-- /generated -->

#### PL-I13 · A tag stored under a retired AgentType name reads as the types its nodes went to
- **Applies to**: `agentTypes` of prompts, response formats and custom context, wherever they are read: the version's
  wiring, diff apply, the legacy migrations and Semantic Layer import
- **Rule**:
  - `ANALYTICS` reads as `BOT` and `UTILITY`: Prospector went to BOT and the rest to UTILITY, and a tag does not say
    which node it was for. For custom context only `BOT` is left, since UTILITY is no target (PL-I2b).
  - it is never dropped. An unknown name other than a retired one is dropped as before; Semantic Layer import still
    refuses it.
  - nothing rewrites the stored value; the next write of that name stores the current names.
- **Why**: startup seeding does not overwrite a name already tagged, so a deployment keeps its Prospector prompt tagged
  `ANALYTICS`. Dropping the name would leave the tag empty, and an empty tag is universal for prompts and response
  formats, and `NL2SQL` for custom context: an instruction written for Prospector would load into the query agent.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentType#fromStored` · `ContextScopeService` · `CustomContextScope` · `GlobalScopePortabilityService#importedAgentTypes`
- **Tests**: `RetiredAnalyticsTagReadsAsItsNodesTypesTest`
<!-- /generated -->

## 4. Contracts

#### PL-C1 · Settings resolve (Universe, versionId, agentScope?)
- **Applies to**: every resolve
- **Rule**:
  - with no versionId the resolve is main scope. The Universe decides it, not the actor, because this path also runs
    on pool threads with no authentication context
  - zero rows: seed and go on with the result (PL-I6). Rows present: backfill missing non-optional nodes (PL-I6b). New
    rows are wired by convention, and existing rows with both system and user blank are wired by the same rule; a row
    with either written is untouched (PL-I6c)
  - seed, backfill and wiring heal fill in the product's defaults, not a person's edit, so they write directly even to
    active main (write-locked versions: PL-I6b)
  - with no agentScope (the default) the result holds every NodeType's settings of the version, and runtime
    classifies them by AgentType (PL-I3, PL-I5). Narrowing: PL-C2
  - main scope uses the cache; branch scope is resolved fresh (PL-I8)
  - in-scope prompts, tools and response formats are read once per kind plus one batch of prompt bodies, not one
    lookup per name. The result set is the same as per-name lookup: the ACTIVE rows of that versionId
- **Why**: resolve runs where no actor is signed in, and defaults are the product's values, not edits awaiting
  review.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultNodeConfigSeeder#seedIfAbsent` · `NodeConfigResolver#resolve` · `NodeConfigResolver#writable` · `QuviRuntimeConfigurationProvider`
- **Tests**: `NodeConfigDefaultPromptWiringTest` · `NodeConfigResolverBackfillTest` · `NodeConfigResolverDefaultSeedTest` · `NodeConfigResolverReadsToolTuningOnceTest` · `SeedingResolveReadsTheCatalogOncePerKindTest`
<!-- /generated -->

#### PL-C2 · Narrowing a resolve by agentScope
- **When**: a caller passes a agentScope
- **If all**:
  - a agentScope is given
- **Then**: resolve only the nodes of that AgentType; the prompts, tools and response formats of nodes outside it
  are not even queried
- **Otherwise**: resolve every NodeType (PL-C1)
- **Also**:
  - a narrowed result must not be read as the whole settings: an out-of-scope node cannot be told from "a node not in
    settings". A caller passes only the AgentType it actually reads
  - the cache holds one full entry whatever the agentScope, and narrowing filters that cached entry
- **Why**: for a caller that resolves on every tool call (MCP forward, which reads one surface's tool list) the other
  AgentTypes' lookups are pure waste; narrowing is for performance and does not change meaning. Splitting cache keys
  by scope would only multiply evict targets, and on a hit there is no lookup left to save.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfigResolver#resolve` · `QuviRuntimeConfigurationProvider#buildToolSurfaceConfiguration`
- **Tests**: `NarrowedResolveQueriesOnlyItsNodesTest`
<!-- /generated -->

## 5. Intended asymmetries

#### PL-A1 · Optional NL2SQL nodes are off by default
- **Applies to**: SCHEMA_LINKING, EXPRESSION_LINKING, LABEL and SQL_AGENT in a new Universe
- **Rule**: SCHEMA_LINKING, EXPRESSION_LINKING and LABEL are left out of the seed and are off in a new Universe. Of the
  NL2SQL nodes, SQL_AGENT alone is required and on by default. From code alone these look like the same kind
  of NL2SQL node seeded unevenly; the intent is "add-ons are opt-in" (PL-I7).
- **Why**: so review does not read the uneven seed as a defect.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultNodeConfigSeeder#buildDefaults` · `NodeType`
- **Tests**: `NodeConfigResolverBackfillTest` · `NodeConfigResolverDefaultSeedTest`
<!-- /generated -->

#### PL-A4 · SQL_AGENT's default user prompt is not the convention name
- **Applies to**: SQL_AGENT's wiring at birth (PL-I6c)
- **Rule**: the standard prompt has two user variants (`seed - user.gettable`, `seed - user.tableselector`), so the
  convention (`seed - user`, then `seed`) cannot choose. The enum names `seed - user.gettable` because SCHEMA_LINKING is
  off by default, so picking tables itself is the default. An operator who turns SCHEMA_LINKING on switches to
  `seed - user.tableselector` in the node editor; it does not follow automatically.
- **Why**: wiring is decided once at birth and is the operator's value afterwards (PL-I6c).

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultPromptWiring#choose` · `NodeType#defaultUserPromptDescription`
- **Tests**: `DefaultPromptWiringTest` · `NodeConfigDefaultPromptWiringTest`
<!-- /generated -->

## 6. Out of scope

- **DB-driven DAG, edge conditions, execution topology definitions**: none. Topology is code's (PL-I4) and not edited
  as data; node order, parallel branches and conditional skips belong to each AgentType's executor.
- **Seeding agent definitions at startup**: none. An empty Universe is filled by the first resolve's lazy seed
  (PL-I6).
- **Node-internal logic, tool iteration, the meaning of each node's prompt**: the domain specs (`nl2sql_runtime.md`,
  `mcp_server_forward.md`, `report.md`).
- **Supplying and managing prompt, tool and response format content**: `context.md`. This spec covers only that node
  config refers to them.
- **Versioning of wiring (fork, diff, merge, revert) and side effects of branch-scope changes**: `sl_version.md`. This
  spec guarantees only that branch scope is never cached, so it is never stale (PL-I8).

## Appendix

### NodeType ↔ AgentType table

> The membership **this domain states**. Execution, console and admin read it from one place (PL-I1); a disagreement
> is a signal to fix, not something to settle by matching the table.
> `(opt)` = optional node (off by default, opt-in).
>
> Columns are only AgentTypes that have at least one node; today every value does. `YAJA` is not in
> the enum: the Query Guard subsystem runs outside the pipeline as a gate plus a nightly cycle.

| NodeType | NL2SQL | BOT | UTILITY | ORCHESTRATOR |
|---|:-:|:-:|:-:|:-:|
| SCHEMA_LINKING `(opt)` | ✓ | | | |
| EXPRESSION_LINKING `(opt)` | ✓ | | | |
| SQL_AGENT | ✓ | | | |
| LABEL `(opt)` | ✓ | | | |
| QUVI_BOT | | ✓ | | |
| CONTEXT_COMPACT | | | ✓ | |
| ORCHESTRATOR `(opt)` | | | | ✓ |
| UTTERANCE_REWRITE | | | ✓ | |
| REWRITE_ADVERSARY | | | ✓ | |
| PROSPECTOR | | ✓ | | |
| DOCUMENT_INDEXER | | | ✓ | |
| LABEL_REVIEW `(opt)` | | | ✓ | |
| ANALYSIS_INTENT `(opt)` | | | ✓ | |
| STARTER_HARVEST `(opt)` | | | ✓ | |

CONTEXT_COMPACT is one node that every agent's turn folds its conversation with, so it
belongs to none of them. A turn reads it with that turn's version and turn node overrides, like the turn's own nodes.

DOCUMENT_INDEXER works outside the question path, with no question and no person in the turn: it writes a Document's
name and description with one LLM call per document. quvi-data does not run it (DEP-D22, DOC-I18).

LABEL and LABEL_REVIEW are settings rows only: quvi-data runs neither (DEP-D22), so whether they are on changes no
Column Label, and only a person makes one ACTIVE (CL-I1). LABEL_REVIEW is a Decision Node, and its Training Set stays.

A deployment may still hold rows for node names not in this table; they are skipped on read (PL-I12).

### Open questions

- **PL-I11 — provider-side deferral where the provider offers it.** claude and gpt can keep deferred definitions out
  of the cached head and carry an expanded one in the conversation, which would remove the once-per-expansion miss on
  them. It would also put provider-specific items into the conversation every later turn continues (CV-I6), which
  compaction and a mid-conversation change of model would have to carry, while gemini and vllm stay on quvi-data's own
  deferral. Open until measured: how often each node expands, and how much input misses the cache after it.
- **PL-I12 — is an execution-record row with an unknown node name ignored on read, or read under its own name?** The
  rule's wording covers execution records, but its bullets name only node config reads; TR has the Trace screen draw
  old nodes under their own names, and ADR 83buhx does not count a plan's unknown node as "did not run". Today the
  Trace reads them under their own names.
- **Final form of node config provisioning**: an empty version is seeded lazily on first resolve (PL-I6). Whether to
  move to eager provisioning at Universe creation is open; lazy is enough now, and it is revisited if bulk Universe
  creation or observation needs arise.
- **Node tool references still dangling: retirement was never carried out.** Rot is closed by ADR 0083 (retirement
  unlinks node references) and invisibility by ADR 0084 (the list shows what is delivered, not what is stored), and
  startup's retired-row detection signals "ACTIVE with neither handler nor seed definition". **What already piled up
  stays**: `InspectGoogleSheet`, `GetExternalKnowledge`, `ListExternalKnowledge` and two more
  tools were retired only in code and remain ACTIVE in the tool source of truth, so 27 distinct rows
  and 75 references drop silently on every resolve. They came in through node settings' normal auto-correction, not a
  migration: those tools belonged to zero AgentTypes (universal), so the scope filter was a no-op.
  Cleaning up means **retiring the tools themselves** (the system-managed union undoes a hand turn-off on the next
  resolve). Two traps: **(1) do not set `DEACTIVE` directly in the DB.** Reference
  cleanup is attached only to the tool deletion service path (ADR 0083), so lowering the state by SQL fixes the 75 as
  truly dangling; go through the product path that retires tools and unlinks them (startup retirement, CTX-C4). **(2) The 6 SQL_AGENT rows are
  irreversible**: an operator-authored node has no union, so only a person turning them back on restores them
  (unlike the other 21; confirm before running). A cleanup changeset was not adopted: the
  first resolve after deploy restores system-managed rows, leaving only a permanent checksum; the tool list is stored as
  a JSON string that vendor-neutral SQL cannot cut; and context data changesets are forbidden.
