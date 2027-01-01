# Agent Custom Context — Business Intent

> ID prefix: ACC
> Related: `agent.md` (per-node settings, optional nodes), `access_shaping.md` (permission boundary),
> `nl2sql_runtime.md` (result surface), `sql_eval.md` (gold comparison), ADR `0112` (kind-axis vocabulary)

## 1. Purpose / Why

**One person's repetition.** A user repeats the same request on every question ("integers only", "weight
column before amount", "add a total row"). It differs per person, and the deployment's agent prompts are
shared by every user, so putting it there changes everyone's answers.

**Deployment differences.** Each deployment works differently (which tools in which order, when to stop, how
to handle analysis requests). With only the prompt to hold this, a node's prompt was copied per deployment,
and copies drift: a shared improvement lands in one and the rest silently fall behind.

This domain decides how **registered custom context is carried into the prompt at query time**. It has two
axes: **whose questions it loads into** (universe/user) and **when it loads** (memory/skill). Ownership sets
one bundle of policy (ACC-I20); kind sets only the load timing. All four combinations are open.

**This domain does not decide what may be instructed.** That was once a third axis ("expression only /
procedures too"), but nothing enforced it: registration checks only length, and the only thing that said it
was one sentence the system appended to the prompt. A deployment that wants to narrow what registrants may
write says so in a universe memory (ADR 0113).

**One boundary remains**: no custom context crosses permissions or row/column filters (ACC-I1-S), and that
one is enforced not by the prompt but by deterministic post-processing outside the generation loop (AS-I2).
What this domain guards is not "what may not be written" but **to whom and when it loads**.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| on | The item is active and loads wherever ACC-I3, ACC-I3-S and ACC-I7 allow. |
| off | Kept but not loaded. The console agent's tools list it, read it, edit it and delete it like an item that is on; each listed item says whether it is on (ACC-C4). |
| loaded | A skill whose `Skill` call succeeded in the conversation; the successful result is the evidence (ACC-I5d). |

### Actions

| Action | Meaning |
|---|---|
| inject | Put text into the value that fills a node prompt's injection slot. |
| list | Put a skill's name and application condition into the catalog. |
| pull | The LLM calls `Skill` and the skill's body comes back as the call's result (ACC-I5d). |
| register | Create a custom context. |
| edit | Change an existing custom context. |
| store | Save a register or edit. |
| reject | Refuse a register, edit, rename, decision or export; nothing is saved. |
| turn on | Set an item on. |
| turn off | Set an item off. |
| delete | Remove a custom context together with its body. |
| drop | Ignore a stored loading-node name when reading it. |
| fill | Write all of the agent's consumer-axis nodes into a loading-node value that was never written. |
| commit | Take a snapshot of one person's whole user-owned set. |
| restore | Forward-restore a person's user-owned set to a commit (ACC-I18). |
| proceed | Run the question without custom context. |
| show | Make visible to a person. |
| place | Put the injection slot token into a prompt. |
| skip | Pass over an imported item that is neither applied nor created, leaving a warning. |
| request | Hold a change to an organization-owned item as a PENDING Approval Request; nothing of it loads. |
| approve | Decide yes on a PENDING Approval Request and store its change in the same step. |
| decline | Decide no on a PENDING Approval Request; its change is never stored. |
| cancel | The requester withdraws their PENDING Approval Request. |
| import | Read a quvi-data deployment's Version export into quring once (ACC-C17). |

### Other terms

- **custom memory** (`MEMORY`): a document loaded on every question of its owner, unconditionally. A scope
  may hold several (presets), but **only the one chosen loads** (ACC-I7c).
- **custom skill** (`SKILL`): one instruction gated by its application condition; its body loads only when it
  fits this question. (`memory` and `skill` are this axis's names outside this repo too, resident authored
  context and a body loaded behind a gating description, and reach the LLM as tool argument values.
  `custom` means **registered and added** in a deployment or by a user, so only this domain's items carry it.)
- **custom context**: either of the above; one registered instruction with a name, body, owner and
  placement. Used **only where kind does not matter** (storage, management, which are physically one place).
  Where what loads is the point, say custom memory or custom skill.
- **application condition**: skill only. Natural language saying when it should load; written by the owner,
  and for universe-owned items also by the console agent.
- **activation decision**: choosing which skills load into this question. It is the LLM calling the `Skill`
  tool after seeing the catalog (ADR 0152).
- **catalog**: the skill list resident in the prompt: names and application conditions only, no bodies.
- **name**: a custom context's unique name, shown to people and the activation decision's label. Unique
  within the owner; **the console agent can change it** (ACC-C3); **not put into the prompt** (ACC-I15).
- **ownership**: **universe** (`UNIVERSE`) or **user** (`USER`). Universe-owned loads for every user of
  that Universe; user-owned for that person's questions only. Ownership and kind are the only two axes
  (ACC-I20).
- **target agents**: the agents an item loads into, a set of the AgentTypes `NL2SQL` · `BOT` ·
  `ORCHESTRATOR` (ACC-I7b).
- **commit**: user-owned only; a snapshot of the person's **whole** user-owned set at one point. Linear per
  person, no branch or merge (ACC-I18). Taken and restored on quring (ACC-A9).
- **injection slot**: the token `{custom_context}` in a node prompt body; **both ownerships share this one
  slot**. The old name `{agent_context}` still works as an alias (ADR 0153). Where it sits: ACC-I23.
- **consumer axis**: the nodes that declare `custom_context` as a format field. Unbounded.
- **loading nodes**: the consumer-axis nodes an item picks within its agent; one or more (ACC-I7).
- **decision axis**: the nodes that can pull a skill, the node kinds that call tools; a subset of the
  consumer axis (ACC-I5).
- **injection block**: a unit inside the value at the injection slot (ACC-I11-S, ACC-I15).
- **personal context setting**: quring's deployment setting that decides whether **user-owned** context can be
  used in the deployment. One for the deployment and on by default; while off, registration is closed too. Universe-owned
  ignores it.
- **Semantic Context**: the Universe-owned items, memory or skill, that load into NL2SQL's SQL_AGENT
  (ACC-I24). Their bodies cite the Semantic Layer and the Semantic Layer cites their Skills by `[[...]]` citation
  (SL-I32; a memory is not a citation target), and they are written on the Semantic Layer screen (ACC-C6).
- **organization-owned**, **group-owned** and **person-owned**: the three ownerships of the custom context quring
  keeps for its Orchestrator. Organization-owned loads for every person in the deployment, group-owned for the turns
  a Group applies to, person-owned for the turns of the one account that owns it (ACC-I25). Group-owned takes the
  place universe-owned holds on the data surface, and person-owned the place of user-owned.

## 3. Invariants

#### ACC-I20 · Two axes: ownership sets the policy bundle, kind sets only when it loads
- **Applies to**: every custom context
- **Rule**: the axes are orthogonal and all four combinations (universe memory · universe skill · user
  memory · user skill) are open. Ownership decides:

| | universe-owned | user-owned |
|---|---|---|
| Registers and edits | **a Semantic Layer level, on a Branch**; it is the deployment's behavior, changes with the definitions it cites and reaches main only by Pull Request (ACC-C7) | the owner (a Universe Admin of the same Universe may act for them) |
| Personal context setting | **ignored** (ACC-I3-S) | applies; on by default, and off closes registration (ACC-I3) |
| Kinds | `MEMORY` · `SKILL` | `MEMORY` · `SKILL` |
| Injection slot | `{custom_context}`, shared | `{custom_context}`, shared |
| Target agents | per item; unspecified = `NL2SQL`; **the version's wiring** (one per version, keyed by name) | per item; unspecified = `NL2SQL`; **outside the version**, on its own row |
| Loading nodes | per item; **one or more** (empty rejected); same place as target agents | per item; **one or more** (a screen that does not ask writes all receiving nodes); same place as target agents |
| Injection block | `# Organization memory`, **first** | `# User memory`, **after** |
| Version axis | **on it**: its own row per version | **off it**: one row |
| Edit scope | **on a Branch only** (create and delete included) | in place |
| Version export | carried | **not carried**: off the version axis, so no coordinate to point at |
| Length caps | generous | narrow |
| Permissions, row/column filters | cannot change | cannot change |

  Kind decides one thing: `MEMORY` loads on every question of its owner, `SKILL` only when the activation
  decision picks it for this question. **Either kind is open in either ownership**; a directive common to
  the domain that need not always load (a universe skill) is the textbook skill.
- **Why**: ownership is what an item hangs on (a person or the deployment), so it settles who writes, what
  gates it, how it is versioned and how large it may be; kind is only whether a gate stands before the body
  (ADR 0112).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#resolveInto` · `AgentCustomContextService#createResolved` · `AgentCustomContextService#snapshotForDiff`
- **Tests**: `AgentCustomContextOtherUniverseTest` · `AgentCustomContextOwnerAxisTest`
<!-- /generated -->

#### ACC-I1-S · The only ceiling on custom context: permissions and row/column filters
- **Applies to**: every custom context, any ownership and kind
- **Rule**: a custom context may direct tool use, exploration procedure, stop conditions and SQL-writing
  strategy, **but never changes access permissions or row/column filters**. That one limit is all, and it is
  enforced **by deterministic post-processing outside the generation loop, not by the prompt** (AS-I2).
  So the same question can get different answers per person: a user memory saying "always show this year
  only" really returns other rows. That is permitted use, not a defect; the observation record answers what
  made them differ. A deployment unwilling to pay this turns the personal context setting off; that switch is
  the undo unit of this decision.
- **Why**: opening permissions to custom context makes prompt-edit rights data-access rights, merging two
  permission systems into one, which an audit cannot undo. Keeping the ceiling to this one limit means
  **only what is enforced is an invariant**: what may be instructed is the registrant's call, and a
  deployment that wants it narrower writes so in a universe memory (ADR 0113).

<!-- generated: spec-links — do not edit -->
- **Code**: `AccessShaper` · `SemanticSqlGateway`
- **Tests**: none
<!-- /generated -->

#### ACC-I3 · User-owned context is on unless the deployment turns it off, and needs the slot
- **When**: a node prompt is built for a question
- **If all**:
  - the personal context setting is on
  - the node prompt has the injection slot
- **Then**: inject the user-owned items (placement per ACC-I7b and ACC-I7)
- **Otherwise**: do not inject them
- **Also**:
  - the setting is one for the deployment, kept by quring, and **on when nothing is saved**. It looks at no role and no
    Universe: whoever can sign in uses their own items. A System Admin changes it.
  - **while off registration is refused too**, on quring where people register (ACC-A9), and the refusal says the
    deployment turned it off: nothing is registered that would not load. Rows already registered stay, can be read,
    edited, turned on or off and deleted, and just do not load, so turning the setting back on brings them back as they were.
- **Why**: a person's own items change that person's answers only and cannot widen what they may see (ACC-I1-S), so
  there is nothing for a role or a Universe to protect; tied to a Universe, the setting was silently off for everybody who
  had none. The setting holds the deployment's *intent*, the slot holds *which node*; neither replaces the other. Being
  separate, undo works per layer:
  the whole deployment by the setting, all custom context of one node by removing its slot, one item from
  one node by that item's loading nodes (ACC-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractPromptBuilder#substituteAll` · `AgentCustomContextResolver#resolveInto` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/PersonalContextSettingArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/PersonalContextSetting.java`
- **Tests**: `AgentCustomContextOwnerAxisTest` · `AgentCustomContextResolverTest`
<!-- /generated -->

#### ACC-I3-S · Universe-owned context ignores the personal context setting
- **When**: a node prompt is built for a question
- **If all**:
  - the node prompt has the injection slot
  - the universe-owned item is on
- **Then**: inject it, whatever the personal context setting says (placement per ACC-I7b and ACC-I7)
- **Otherwise**: do not inject it
- **Why**: one setting serving two decisions would make a deployment open the whole personal feature to turn
  on deployment behavior, changing that deployment's users' answers unintentionally; the undo unit must equal
  the decision unit. The product seeds nothing into universe-owned space (ACC-C8), so a new deployment's
  space is empty and upgrade alone changes no answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#resolveInto`
- **Tests**: `AgentCustomContextOwnerAxisTest` · `AgentCustomContextResolverTest`
<!-- /generated -->

#### ACC-I4 · The user is never left guessing about state
- **Applies to**: every place where custom context is registered, and where a person asks questions
- **Rule**:
  - the registrant is told whether the item really applies in this deployment now and, if not,
    **which part is missing**: the setting, a target agent that loads user-owned items, the injection slot, or
    (skill only) the `Skill` tool link. Memory loads without a tool, so the last is for skills only.
  - a user-owned item applies only where a turn really loads user-owned items: the chat's Orchestrator (ACC-A8). The
    data surface runs no such turn, so an item that does not reach ORCHESTRATOR is told as not loading, whatever slots
    and links its nodes have, and quring lets its owner place it where it loads (ACC-A8).
  - beyond registration, a person asking questions is always told which user-owned items are now on,
    and which of them are on but not loading.
  - a person with none on is offered My context (ACC-C6) in that same place, and what they have, or that they have none,
    is seen there. It is not offered where nothing of theirs would load, nor while their state could not be read.
- **Why**: "saved fine but nothing happens" is a normal outcome (ACC-I3, ACC-A8). Not told apart from success,
  the user blames their own custom context and whoever set the setting believes it is on because the setting is. Silent
  failure is this domain's most expensive defect: hidden text that differs per person, hard even to reproduce.
  The place that tells what is on is also the way into My context, so left empty it would shut out whoever has nothing on.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeContextViewService#view` · `SemanticContextQueryService#list` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextPlacement.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonContexts.java`
- **Tests**: `NodeContextViewServiceTest` · `SemanticContextApplicabilityTest`
<!-- /generated -->

#### ACC-I5 · The decision axis is a subset of the consumer axis
- **Applies to**: which nodes receive custom context and which can pull skills
- **Rule**: the nodes that **receive** are all nodes declaring `custom_context` as a format field (consumer
  axis); the nodes that **pull** skills are the tool-calling ones among them (decision axis). In an agent
  with no decision-axis node, skills do not load; a directive that must load there is written as a memory.
  The axes are not written as node names.
  - **That a universe skill's blast radius is everyone is no reason to forbid it.** Whoever wrote
    it chose conditional loading; not loading when it does not fit is the definition, not a defect. The
    radius is handled by observation: the activation decision records both what fired and what did not
    (ACC-C15).
- **Why**: a skill is a gating description plus a body that comes only on request, so **with no requester
  there is no skill**: the options left are always loading (= memory) or the system choosing in advance
  (= the dropped routing LLM). Node names are not used because the two sets grow separately; more receiving
  nodes and more pulling nodes are different events, and names would make this rule false at each new node.
  ADR 0152 · 0153.

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractPromptBuilder#declaresCustomContext` · `CustomContextNodes#consumes` · `NodeType#toolCalling`
- **Tests**: `CustomContextWiringTest`
<!-- /generated -->

#### ACC-I5b · Skills are pulled by the LLM; memory is injected by the system
- **When**: a node prompt is built for a question
- **Evaluation**: first matching row, top to bottom

| # | Condition | inject | list |
|---|---|---|---|
| 1 | the node does not declare `custom_context` | nothing | no |
| 2 | the item is a memory | its body, unconditionally | — |
| 3 | the item is a skill, the node is on the decision axis **and** has the `Skill` tool linked | only a loaded-skill block, per ACC-I5d | yes |
| 4 | otherwise | only a loaded-skill block, per ACC-I5d (a skill on a node that cannot call `Skill`) | no |

- **Also**: the catalog stands inside the `{custom_context}` value after the memories, universe skills before
  user skills (ACC-I11-S). A body arrives only by pull.
- **Why**: a list on a node that cannot call `Skill` makes the LLM call a missing tool. Gate or no gate is
  what defines kind (ADR 0112). And the LLM's call left in the conversation separates "never called" from
  "called but not followed", which tells whoever reads the trace whether to fix the application condition or the body;
  injected text shows both as silence.

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractPromptBuilder#placeCustomContext` · `AgentCustomContextResolver#assemble`
- **Tests**: `CustomContextWiringTest` · `SkillHandlerTest`
<!-- /generated -->

#### ACC-I5d · A loaded body travels in the conversation; loading never changes the system prompt
- **When**: a node the skill loads into (ACC-I7) is built while the skill is loaded
- **If all**:
  - the skill's successful `Skill` result is **not** in this node's conversation (the node did not call it,
    cannot call it, or the result was removed by compaction or truncation)
- **Then**: inject its body as a loaded-skill block (`# Loaded skill: <name>`)
- **Otherwise**: do not inject it; the result in the conversation carries it
- **Also**:
  - a `Skill` result is one header line `Launching skill: <name>` followed by **the registered body
    verbatim**, not wrapped in JSON.
  - the catalog does not carry load state.
  - a consumer node that cannot call `Skill` sees no tool records, so it always gets the block.
  - what is loaded is evidenced by successful results left in the conversation.
- **Why**: this matches how current agents receive skills: a fixed list, and the body once, in the
  conversation where it was called. Re-adding the body to the system prompt would put the same instruction
  in twice and change the system prompt on each load, dropping the whole conversation after it out of the
  prompt cache. JSON escapes line breaks and quotes and makes procedures hard to read.

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractPromptBuilder#placeCustomContext` · `SkillHandler#handle` · `SkillHandler#loadedIn` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/SkillTool.java`
- **Tests**: `SkillHandlerTest`
<!-- /generated -->

#### ACC-I5e · Product skills stand in the same list but live outside the owner space
- **Applies to**: procedures needed only for one kind of task, whether or not every business domain has it (e.g.
  Code Mapping diagnosis and authoring, Gold SQL authoring; report and chart making, data analysis,
  prediction; analysis functions, `Document Search` and federation queries)
- **Rule**:
  - they are **Product skills**, read as-is from the product's seed manifest and never stored in the DB, so
    no one edits them and an upgrade is the update.
  - as with custom skills, target agents pick the agents, the list shows only name and application
    condition, and the body is pulled with `Skill` (ACC-I5b, ACC-I5d).
  - a Product skill may also name its loading nodes; unnamed, it stands at every node of its agents. BOT's are
    named to quviBot: they are procedures for the agent that edits, and BOT also holds Prospector, which only reads and suggests.
  - in the list they stand as their own group before universe skills (ACC-I11-S).
  - a custom skill whose name equals a Product skill's does not load: the name is `Skill`'s argument, so
    which one was called could not be told apart.
- **Why**: a procedure not needed every time, put in the standard prompt, makes every call pay for it; as a skill
  a deployment that never has the task pays one list line. It is
  not seeded into the owner space because that space starts empty by definition (CTX-I5).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#resolveInto` · `ProductSkills` · `SkillCatalogs#lines`
- **Tests**: `AgentCustomContextResolverTest` · `ProductSkillsTest`
<!-- /generated -->

#### ACC-I5c · A node receives custom context through one format-field line
- **Applies to**: making a node a consumer
- **Rule**:
  - add `custom_context` to that prompt type's format fields. Even then only items that target that agent
    **and** picked that node (ACC-I7) load there; that makes the one line safe.
  - resolution, substitution, catalog and handler sit on the shared path, so no code is copied per node.
    Skills also need the `Skill` tool linked to the node, which is deployment setting, not code.
  - an undeclared node receives nothing. **Every tool-calling node declares it**: linking `Skill` without
    the declaration gives a callable tool but no list.
  - the declaration only opens the place; whether anything loads is decided by whether the prompt body has
    the slot, so the declaration alone loads nothing.
- **Why**: extension cost must not make product decisions. "Should this node get memory too?" would become
  "is copying the resolution path for it worth it?", and the answer would almost always be no. The default
  "does not receive" leaves one-off LLM call sites untouched (ACC-I12).

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractPromptBuilder#placeCustomContext` · `CustomContextNodes#loadsAt` · `CustomContextScope` · `PromptType`
- **Tests**: `CustomContextWiringTest` · `SkillHandlerTest`
<!-- /generated -->

#### ACC-I6 · The activation decision reads only name and application condition
- **Applies to**: the activation decision
- **Rule**: it sees only the name and application condition, never the body. The name is the one the user
  sees on screen; there is no separate alias for the decision.
- **Why**: the sentence written under "when should this apply" must decide activation, so a user whose item
  does not fire knows what to fix. The body would spread the input to what the user does not see and scale
  cost with body length, not item count. A decision alias could silently diverge from the screen name.

<!-- generated: spec-links — do not edit -->
- **Code**: `SkillCatalog#block` · `SkillCatalogs#lines`
- **Tests**: `SkillHandlerTest`
<!-- /generated -->

#### ACC-I7 · An item targets agents and picks one or more loading nodes in them
- **When**: an item's loading nodes are registered or edited
- **Evaluation**: first matching row, top to bottom

| # | Condition | reject | store |
|---|---|---|---|
| 1 | no loading node is picked | yes | no |
| 2 | a picked node is not a consumer-axis node of the target agent, except ORCHESTRATOR picked in an `NL2SQL` item | yes | no |
| 3 | the item is a skill **and** no picked node is on the decision axis (it could never be listed) | yes | no |
| 4 | otherwise | no | yes |

- **Also**:
  - **empty is not "all nodes of the agent"; read, it loads nowhere.** A directive for every stage picks
    all of the agent's consumer-axis nodes. A channel that does not ask for nodes (the user-owned owner
    surface) writes all of them as the value and never creates a stored empty value.
  - ORCHESTRATOR has its own AgentType (`ORCHESTRATOR`, ADR m8qx2c) but also reads `NL2SQL` items:
    ORCHESTRATOR picked in an `NL2SQL` item loads there (row 2).
  - picked nodes do not split by ownership; they load as the same block.
  - a loaded skill's body goes to **every** consumer node the skill loads into, even when the call came from
    one decision-axis node: **where it is called and where it loads are different axes** (ACC-I5). Nodes not
    picked get no body either.
  - the value lives with the target agents (ACC-I7b): the version's wiring for universe-owned, the item's
    own row for user-owned.
  - in an item loading into several nodes, ignoring a directive one stage cannot realize is left to the LLM.
  - stored names are read per ACC-I21; values from before this axis are filled per ACC-I22.
- **Why**: a directive for one stage is read as a **rule**, not noise, at another: SCHEMA_LINKING's
  table-picking criterion becomes a SQL condition at SQL_AGENT. The axis was once absent because "the person
  picking gets it wrong" ("total row" is realized only when writing SQL, ACC-A1, so picking only the answer
  node fails without error); that trap is real, but the registrant is shown per item whether it loads at each node
  (ACC-I4). The opposite trap had no fix: blocking one node meant removing its slot, closing all its custom
  context, and no one can edit standard prompts (CTX-I1). An early default read empty as all nodes
  (ADR qgajfd), leaving that trap open to all who did not pick, so picking is required. Loading nowhere
  would be a second "off" indistinguishable from off, so empty does not mean that either. ADR 6ozsfk.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#requireScopeFits` · `CustomContextScope#canPull` · `CustomContextScope#effectiveNodes` · `SkillHandler#handle`
- **Tests**: `AgentCustomContextBirthStatusTest` · `ImportChecksLoadingNodesTest`
<!-- /generated -->

#### ACC-I21 · Stored node names are read against the nodes that exist
- **When**: an item's stored loading nodes are read
- **Evaluation**: first matching row, top to bottom

| # | Condition | drop | inject |
|---|---|---|---|
| 1 | the name is `RESPONDENT` or `NODATA_RESPONDENT` | no | at ORCHESTRATOR |
| 2 | the name is not an existing node | yes | — |
| 3 | otherwise | no | at that node |

- **Also**:
  - an item reaching ORCHESTRATOR by several names loads there once; saving the item again writes
    `ORCHESTRATOR`.
  - **an item whose names are all dropped loads nowhere**, and editing it is rejected with `실릴 node 가
    없습니다 — …(전에 고른 node 가 더 이상 없는 node 라면 다시 골라야 합니다)`. An item with retired names
    beside living ones loads on the living ones.
- **See**: PL-I12 (unknown names are skipped on read)
- **Why**: the one place that writes the answer's sentences is the ORCHESTRATOR node, so a
  directive on the answer ("integers only") is not silently lost. ADR e7etyh's substitute delivery moved
  into name reading (ADR 83buhx).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#requireScopeFits` · `CustomContextNodes#parse` · `CustomContextScope#effectiveNodes`
- **Tests**: `CustomContextTargetingTest` · `UnreadableNodeValueIsNotFilledTest`
<!-- /generated -->

#### ACC-I22 · Upgrade fills never-written node values once
- **When**: upgrade meets a loading-node value stored before the value existed
- **If all**:
  - the value was never written (stored empty)
- **Then**: fill it, so it loads where it did and no stored empty value remains
- **Otherwise**: leave it. A value that was written but has no readable name (only retired nodes) is not
  filled.
- **Also**: universe-owned values are filled in every version of that Universe, past mains included, because
  a revert carries a past version's wiring over as is. Restoring an export or snapshot fills empty values the
  same way (ACC-C11).
- **Why**: filling a written value with no readable name would make an item that loaded nowhere load on every
  node of the agent. Filling old values keeps the fact from before the value existed; upgrade alone must not
  change answers.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#importItem` · `CustomContextNodesBackfill` · `CustomContextScope#filled`
- **Tests**: `CustomContextNodesBackfillTest` · `UnreadableNodeValueIsNotFilledTest`
<!-- /generated -->

#### ACC-I7b · An item targets the agents it loads into
- **Applies to**: an item's target agents
- **Rule**:
  - each item loads only in its target agents' runs. **Unspecified is `NL2SQL`** (not universal); an empty
    set is rejected.
  - a target agent must have a node that takes custom context; one with none (`UTILITY`) is rejected on write
    and dropped on read.
  - **for universe-owned items the value is version wiring, like node wiring**: one per version, keyed by
    name, edited on a Branch, shown as a wiring item in the diff, and taken to main by Pull Request (SV-I1).
    User-owned rows are outside the version, so it sits on the item's own row.
  - loading nodes live in the same place: the two are two cells of one question, "where does it load".
  - for universe-owned items, changing it turns off no other memory; the Semantic Layer level editing the Branch picks
    what to turn off, and the registrant is warned of overlap (ACC-I7c).
- **Why**: "integers only" written for queries, loading in another agent, is an
  instruction **for other work**, and which work it is for is something the registrant knows. Unspecified is
  not universal because every item registered before this axis was for queries; universal would leak them
  all once another agent opens. Empty would be a second "off" indistinguishable from off (ADR 0154). It is a
  wiring item apart from the body because "where to plug it in" is the same kind of value as node wiring and
  the target agents of prompts and response formats; one name with different rules per resource shows the
  writer a rejection here for what worked on the next screen. All three were once outside the version
  (ADR 0141 · 0156); trying other wiring is the most common experiment, so they moved in (ADR 9wrv2k).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#resolveInto` · `ContextEditController#createCustomContext` · `CustomContextAgentTypes` · `CustomContextScopes#setForVersion`
- **Tests**: `AgentCustomContextResolverTest` · `AgentWiringOnVersionAxisTest` · `ImportRefusesTargetAgentsThatLoadNowhereTest` · `UniverseCustomContextRegistrationTargetsTest`
<!-- /generated -->

#### ACC-I7c · One memory per node in a scope; skills may be many
- **When**: a memory is turned on
- **If all**:
  - another memory in the same scope (the universe's version, or the user) is on **and** shares a loading
    node with it
- **Then**: turn off that other memory
- **Otherwise**: nothing else is turned off. Skills turn on in any number, and each skill that is on is
  listed.
- **Also**:
  - a memory only for SCHEMA_LINKING and one only for SQL_AGENT are on together.
  - **exclusivity is enforced on turning on, not on reading**: a deployment that already has several on
    loads them all, as now, until someone next turns on a memory; the console shows that state.
  - merge does not re-enforce it: the Branch's choice is already in the diff as two status changes.
- **Why**: "what loads now" must be answered by one document; a structure where the whole is seen only by
  collecting the pieces that are on feeds silence, this domain's most expensive failure. It pairs like a node
  carrying one prompt and many tools, so its writers need nothing new explained. Not cutting on read is
  because upgrade alone must not change answers; enforcing on turning on tidies a deployment while
  a person is looking. Per node and not per agent, because one per agent would leave no way to turn on a
  one-stage directive separately, so it would be mixed into one memory, the mixing ACC-I7 prevents.
  ADR 0155 · qgajfd.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#deselectOverlappingMemories` · `AgentCustomContextService#setActive` · `CustomContextScope#overlaps`
- **Tests**: `ImportTurningAMemoryOnDeselectsItsRivalTest` · `MemoryIsOnePerScopeTest` · `VersionCustomContextSettingAreasTest`
<!-- /generated -->

#### ACC-I24 · Whether an item is Semantic Context is decided in one place
- **Applies to**: every custom context, wherever Semantic Context is told apart: citation targets and citation
  checks (SL-I32, SL-I33), the rename cascade (SL-I38), Semantic Context as the Semantic Layer screen lists it
  (SL-C12) and as the Agent screen marks it read-only (ACC-C6)
- **Rule**: an item is Semantic Context when it is universe-owned **and** its loading nodes, read as the run
  reads them (target agents, unspecified meaning `NL2SQL`, ACC-I7b; node names per ACC-I21), include NL2SQL's
  SQL_AGENT. On or off does not count: an item that is off is still Semantic Context, and a Skill that is off
  is still a citation target. Of Semantic Context, only a Skill is a citation target or carries citations along
  on rename; a memory is neither (SL-I32). Every place above asks this one judgment, plus the kind where citation
  is concerned; none keeps a flag or a list of its own.
- **Why**: what binds an item to the Semantic Layer is that it steers the SQL written over it, so membership
  follows from where it loads. Two places judging apart would call an item Semantic Context that never reaches
  SQL writing, or rewrite citations to an item the Semantic Layer screen does not list as Semantic Context. Turning off is reversible (ACC-C12); if
  it dropped the item from Semantic Context, every citation to it would break and come back when it is turned on.
  Only a Skill's name gives the agent something to act on (SL-I32), so the kind decides citation, not
  membership.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticContexts#isCitable` · `SemanticContexts#isItem` · `SemanticContexts#list`
- **Tests**: `SemanticContextCitationTest` · `VersionCustomContextSettingAreasTest`
<!-- /generated -->

#### ACC-I8 · Failure falls opposite ways per kind
- **When**: reading custom context or the activation decision fails
- **Evaluation**: first matching row, top to bottom

| # | Condition | proceed | inject |
|---|---|---|---|
| 1 | memory cannot be read | yes | no custom context |
| 2 | the activation decision fails | yes | no skill |
| 3 | otherwise | yes | per ACC-I5b |

- **See**: ACC-C14 · ACC-A2
- **Why**: memory is expected (the user already turned it on), so not reading it is a loss, but a missing
  personal preference is no reason to block the question. A skill by definition does not load by default,
  so when the decision cannot be made, not applying is neutral. Falling toward loading everything would
  stamp an unrequested total row into the table: **wrong is worse than missing**.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#readBodies` · `AgentCustomContextResolver#resolveInto` · `SkillHandler`
- **Tests**: `AgentCustomContextResolverTest`
<!-- /generated -->

#### ACC-I10 · Length caps are enforced at registration
- **When**: a custom context is registered or edited
- **If any**:
  - the body **or** the application condition is longer than its cap
- **Then**: reject; nothing is cut and loaded silently
- **Otherwise**: store
- **Also**: **cap values differ by ownership.** There is no cap on how many custom contexts an owner holds, for
  either ownership or kind. The upgrade that turned each retired analysis topic into a Semantic Context skill
  registered them without these caps (ADR p76ee9), so a Universe can hold a longer body than its cap. Nothing is
  cut: an over-long body is rejected at its next edit until a Semantic Layer level brings it within the cap on a
  Branch.
  - The application condition cap is never stricter than the public Agent Skills specification's description
    limit (1024 characters), for either owner. The condition is a short trigger label that stays resident in
    the catalog, and the public guidance asks for a sentence or two, so 1024 is a ceiling, not a target; it
    matches that specification so a skill written to it is not refused here. The one exception is the storage
    width: the condition is also held to 4000 UTF-8 bytes, the widest column every supported DBMS counts the
    same way. Characters in the Basic Multilingual Plane (Korean, Latin, common CJK ideographs) take at most
    3 bytes, so 1024 of them always fit; the byte ceiling binds first only when the average passes about 3.9
    bytes, which takes text dense in 4-byte characters (emoji, rare ideographs). It is rejected, never cut.
  - A rename cascade rewriting a citation inside a body is not an edit: no cap or required value is checked.
- **Why**: a memory body loads on every question and every skill's application condition enters the decision, so
  a single over-long text would push the prompt out; cutting silently leaves no way to know why a new item does
  not work. Universe-owned caps are generous because only a Semantic Layer level writes them, on a Branch that
  reaches main by Pull Request. The number of items is not capped: a person who writes many carries their cost,
  and which skill loaded in a conversation is kept in its trace (ACC-I5d). A condition cap below the public
  specification forces cutting a skill written for other agents before it can be moved here. A cascade touches
  only the cited name; checking it would refuse a rename over text nobody edited.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#createResolved` · `AgentCustomContextService#importItem` · `AgentCustomContextService#rewriteCitedBody` · `AgentCustomContextService#validateBody` · `AgentCustomContextService#validateDescription`
- **Tests**: `AgentCustomContextOwnerAxisTest` · `RenameCascadeSkipsCustomContextCapsTest`
<!-- /generated -->

#### ACC-I11 · Conflicts are listed, not merged
- **Applies to**: custom contexts that contradict each other
- **Rule**: the system does not resolve them. Within a block they are listed in priority order. Beyond that
  the system says nothing: **precedence is not stated in the prompt**. The system fixes only block
  placement (ACC-I11-S).
- **Why**: custom context is natural language, so "override" cannot be defined; a system imitating
  resolution only adds one more custom context the user cannot predict. The order is deterministic, so the
  user can reason from the result. The order is not explained in the prompt because real conflicts are rare
  while the explanation would load on every query; a rare case does not get a standing cost. A deployment
  that must tell the LLM a precedence writes it in a universe memory.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#ORDER` · `AgentCustomContextResolver#render`
- **Tests**: `AgentCustomContextResolverTest`
<!-- /generated -->

#### ACC-I11-S · One slot, separate blocks in a fixed order
- **Applies to**: the value at the injection slot
- **Rule**:
  - universe-owned and user-owned load into **one injection slot** but render as **separate blocks**, never
    one merged, sorted list. **Universe blocks come first, user blocks after.**
  - the system fixes the order, not the prompt editor: universe memory (`# Organization memory`) → user
    memory (`# User memory`) → Product skill list (ACC-I5e) → universe skill list → user skill list
    (ADR 0155). On the data surface no user block or list appears, as nothing there reads user-owned items (ACC-A9). Loaded-skill bodies follow, on the nodes ACC-I5d injects them into.
  - an empty side's block is left out whole.
  - **the prompt does not declare precedence**; the system fixes placement only.
- **Why**: merged and sorted, whichever side came last would mean "personal preference beats deployment
  behavior" or the reverse; they are different layers, not competing directives, so the blocks show the
  layer in the prompt's structure. Precedence is **policy that can differ per deployment**: the system once
  headed the universe block with "takes precedence over expression rules", but that is the deployment's
  call; one that needs it, or wants to remove the ambiguity left (by convention the later part reads
  stronger), writes it in a universe memory. With two slots **the order was in the prompt
  editor's hands**, a precedence decision visible nowhere; one slot puts it in code, in one place. What
  is lost is "only one ownership on this node", but nodes are picked per item, not per ownership (ACC-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractPromptBuilder` · `AgentCustomContextResolver#assemble` · `AgentCustomContextResolver#memoryBlock` · `SkillCatalogs#lines` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextBlock.java`
- **Tests**: `AgentCustomContextResolverTest`
<!-- /generated -->

#### ACC-I12 · Without custom context the prompt is unchanged
- **When**: a node prompt with the injection slot is built
- **If all**:
  - no custom context applies
- **Then**: inject an empty string; no empty injection block is left
- **Otherwise**: inject per ACC-I11-S
- **Why**: only then is "turning the feature on changes nothing for users who use no custom context" a
  testable statement. An empty block feeds meaningless input to the LLM and erases the regression baseline.

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractPromptBuilder` · `AgentCustomContextResolver#assemble` · `SkillCatalog#block`
- **Tests**: `AgentCustomContextResolverTest`
<!-- /generated -->

#### ACC-I13 · Custom context is kept in one place
- **Applies to**: storage of custom context
- **Rule**: custom context is stored in one place only; agent settings and prompt definitions hold no copy.
- **Why**: with two places for one concept, every read, cleanup and naming rule must judge which one, and
  once they diverge nobody can say which is true.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContext` · `AgentCustomContextRepository` · `CustomContextScopes`
- **Tests**: none
<!-- /generated -->

#### ACC-I14 · Ownership decides version-axis participation
- **Applies to**: how a custom context is versioned
- **Rule**:
  - **universe-owned has its own row per version**: body, on/off state and application condition are that
    version's values (target agents excepted: they sit outside the row, as the version's wiring, ACC-I7b),
    and editing, turning on or off, creating and deleting all happen on a Branch and reach operation by merge.
  - **user-owned is off the version axis**: one row, the same whichever version reads it. Its undo points
    are the person's commits instead (ACC-I18).
- **Why**: custom context is prompt text, and overwriting live text leaves no undo point: the reason prompts,
  tools and response formats are edited only on a Branch, with the same machinery. Version scope asks "what
  does this row hang on", so ownership decides: universe-owned moves with that Universe's catalog, user-owned
  hangs on a person. Users already reach a Universe through Settings; a second axis could contradict it, and
  per-version copies would split one person's preference by version count while merge overwrites them with
  each other. All custom context was once off the axis ("expression preference is a personal fact unrelated
  to catalog version"); that was false **only for universe-owned**, which is deployment behavior: a skill edit
  absent from the diff left nobody able to see what changed.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#forkToScope` · `AgentCustomContextService#requireWritable` · `CustomContextScopes#set`
- **Tests**: `AgentCustomContextResolverTest` · `AgentWiringOnVersionAxisTest` · `CustomContextBranchBirthMergeTest`
<!-- /generated -->

#### ACC-I15 · Names are not put in the prompt
- **Applies to**: what an injection block holds
- **Rule**:
  - a block holds only **registered bodies and their headings and boundaries**; the system adds no prose.
    Name and application condition are not loaded, and within a block items are separated only by the
    boundary `---`. Names and conditions appear only in the catalog and the loaded-skill heading (ACC-I5b,
    ACC-I5d).
  - blocks are the same markdown as the prompt around them: headings are md headings, bodies are verbatim as
    authored (not indented), and memories on together in one scope are separated by one `---` line. Skill
    list group headings are `## Product skills` · `## Organization skills` · `## User skills`.
  - heading words are **words the model reads**; they never carry the code's ownership name (universe)
    (ADR sab944).
- **Why**: a name is a label for picking from a list and the decision's key, not a directive; loaded, it is
  read as one, the more so the shorter and more imperative it is ("total row" reads as a request). The
  application condition is the input to "load this?", not "do this", so it has nothing to say once loaded.
  The boundary prevents the opposite failure: bodies running together, an earlier item's condition attaching
  to a later one. Cost: the prompt alone does not say what loaded; the observation record does, by name.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#assemble` · `AgentCustomContextResolver#render` · `SkillCatalog#block` · `SkillCatalogs#lines`
- **Tests**: `AgentCustomContextResolverTest`
<!-- /generated -->

#### ACC-I23 · Where the injection slot sits
- **Applies to**: placing `{custom_context}` in a node's prompts
- **Evaluation**: first matching row, top to bottom

| # | Condition | place |
|---|---|---|
| 1 | the node has a system prompt | at the very end of the system prompt |
| 2 | the prompt is not split into system and user, and its dynamic part sits between directives | at the end of the last directive block |
| 3 | otherwise | just above the dynamically filled part |

- **Also**: the slot goes in the prompt that states the node's **role and procedure**, never in the user
  prompt that carries each question's data, and only once (ACC-I11-S). A prompt without the token loads no
  custom context.
- **Why**: custom context is a role directive, and the LLM reads the two kinds of prompt differently. One
  value loads there, so a second slot would load the same block twice. At the end of the fixed directives,
  the standard directives before it stay the same prefix whatever the deployment or user.

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractPromptBuilder#placeCustomContext` · `quvi-data/src/main/resources/seed/prompts/en/orchestrator.system.prompt` · `quvi-data/src/main/resources/seed/prompts/schema_linking.system.prompt` · `quvi-data/src/main/resources/seed/prompts/sql_agent.system.prompt`
- **Tests**: `CustomContextWiringTest`
<!-- /generated -->

#### ACC-I16 · The owner key is the authenticated actor, with no fallback
- **When**: the owner of personal context is looked up
- **If all**:
  - the entry authenticated an actor identity
- **Then**: inject that actor's user-owned context (per ACC-I3)
- **Also**: only quring looks one up (ACC-A9)
- **Otherwise**: proceed without any custom context, the same direction as ACC-I8. The config tenant key is
  never used, neither as the key nor as a fallback.
- **Why**: in a deployment mode with shared settings the tenant key collapses to one value for many users,
  so looking up by it **loads someone else's custom context into my query**: a leak, invisible because it is
  prompt text. No fallback is half of this rule: a fallback lands on that very key, reviving the leak for
  "requests with an empty identity". Failing closed is cheap: missing a personal preference is a loss,
  carrying someone else's is a defect.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#resolveInto` · `AgentCustomContextService#list`
- **Tests**: `AgentCustomContextResolverTest`
<!-- /generated -->

#### ACC-I17 · The console agent sees universe-owned items only, and can edit all it sees
- **Applies to**: the console agent's view of custom context, and the human screens that edit it
- **Rule**:
    - the console agent sees only **universe-owned custom context**. Nobody's personal context appears for it, its
    caller's included: not in its list, detail or edit targets. A person's own is read and changed on quring (ACC-A9).
  - **for the agent, everything listed is editable**: its view is its edit range.
    - that second point holds for the agent only. On human screens a person may see more than they edit: a
    person reads their Universe's universe-owned items **read-only**, whatever their role, since they need to
    see the text loaded into their queries (ADR 0119 D4-b; ADR bolsc0 D6).
  - the boundary lives in **one check that builds the list**; the three places that call for the list do
    not each filter.
- **Why**: a boundary drawn by edit checks instead of view makes the agent try to edit what it sees, be
  refused every turn, and pile that round trip into the conversation (the same reason off items are hidden,
  ACC-C4). People see it read-only and do not make that round trip. Seeing personal
  context has no value: the agent can do nothing with it, yet that person's text rides into the prompt.
  Filters at three call sites would be three judgments, and one day one would be missed and become a path to
  read others' context.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#list` · `CustomContextLookup#find`
- **Tests**: `AgentCustomContextConsoleVisibilityTest`
<!-- /generated -->

#### ACC-I18 · User-owned context is undone by per-person commits, taken automatically before an agent edits
- **Applies to**: undo for user-owned custom context
- **Rule**:
  - user-owned custom context has a **linear commit** history per person. One commit is a snapshot of the
    person's whole user-owned set (name, kind, application condition, body, on/off, target agents, loading
    nodes).
  - a person commits when they want, and a commit is **taken automatically just before an agent's edit or
    delete of user-owned items is written**, in the same transaction as the agent's edit, so a rejected edit
    leaves no commit. No commit is taken when the state equals the last commit. Only the most recent 50
    commits per person are kept; older ones are dropped in the same transaction as the commit that pushes
    them out.
  - undo is a **forward restore**: past commits stay, and the result of returning to that point is taken as a
    new commit. What was deleted since is revived and what was created since is deleted, so **the state just
    before the restore is committed first** (a restore can itself be undone).
  - items are matched by name, not row id; a revived item is a new row. On/off is that point's value as is,
    and a memory's "one per node" is not re-chosen: that point was already under the rule. Restore works
    with the personal context setting off: it is a restore, not a registration.
- **Why**: quring's Orchestrator edits and deletes its person's items on their card (ACC-C19), but user-owned is off
  the version axis, so a Branch cannot be the undo point; an agent's overwrite had no place to return to. The
  reason for no axis (ACC-I14) still holds: personal items have nothing to merge with and need no Branch, only
  undo points. So it takes the shape of linear commits plus forward restore, with no branch or merge. Kept commits are
  capped because every commit stores the whole set again and rewrites the whole commit list: the count and
  body caps (ACC-I10) bound one snapshot, not how many pile up.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/OrchestratorContextEdits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonalContextCommits.java`
- **Tests**: none
<!-- /generated -->

#### ACC-I19 · A session's selection sits on top of the version's on/off; it never edits version rows
- **Applies to**: a console conversation session
- **Rule**:
  - the session takes the Branch's on/off as its default but may choose, for itself only, a different memory
    and any skills (the shape of ACC-I7c: one memory, many skills).
  - the choice is a session attribute (where the Branch and loaded skills live); the
    version rows' status does not change.
  - with a choice, only what the choice lists loads in that session: it can turn on what the version has off
    and turn off what it has on.
  - the personal context setting, target agents and loading nodes still apply: the choice never pulls an item
    outside `BOT` into BOT, nor onto a node the item did not pick.
- **Why**: "drop this directive in this session only and see" is a common shape of regression measurement.
  Done by turning version rows on and off, it becomes a shared write hitting other sessions and people on
  the same Branch, and a third write channel beside the screens and the agent. On the session, the effect
  never leaves that conversation, so it can live on the conversation screen (UX-I15).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#resolveInto` · `ComponentFactory` · `CustomContextSelection`
- **Tests**: `AgentCustomContextResolverTest` · `NodeContextViewServiceTest`
<!-- /generated -->

#### ACC-I25 · On quring, ownership is the organization, a Group or the person
- **Applies to**: every custom context quring keeps for its Orchestrator
- **Rule**: quring holds the Orchestrator's custom context and never takes it from a data server over its
  connection; what a data server sends as its own instructions and skills is the data side's and stays beside it,
  apart. A person-owned item is the person's own user-owned item on the data surface's database, read and written
  there (ACC-A8). Ownership decides, as ACC-I20 does on the data surface:

| | organization-owned | group-owned | person-owned |
|---|---|---|---|
| Loads for | every person in the deployment, except those a Group turned `ORGANIZATION_CONTEXT` off for (PID-I43) | the turns the Group applies to (PID-I31's groups that apply) | the account that owns it, on the turns it opens (ACC-I27) |
| Registers and edits | a holder of `quring.shared-context.write`; the change loads only once approved (ACC-I26) | the same | the owner; a Universe Admin who shares a Universe with the owner may act for them (ACC-C16) |
| Personal context setting | ignored (ACC-I3-S) | ignored (ACC-I3-S) | applies (ACC-I3) |
| Kinds | `MEMORY` · `SKILL` | `MEMORY` · `SKILL` | `MEMORY` · `SKILL` |
| Where it loads | the end of the Orchestrator's system prompt (ACC-I23), which the subagents it delegates to inherit | the same | the same |
| Injection block | `# Organization memory` first; `## Organization skills` after the Product skills | `# Group memory` after the organization's, one block per Group in name order; `## Group skills` after the organization's | `# User memory` after; `## User skills` after the groups' |
| Undo | each approved change keeps the item as it stood before | the same | per-person commits (ACC-I18), one history with the data surface's (ACC-A8) |
| Length caps | the universe-owned caps (ACC-I10) | the universe-owned caps (ACC-I10) | the user-owned caps (ACC-I10) |
| Deleting the owner | — | deleting the Group removes its items and cancels its PENDING Approval Requests | deleting the account removes its items and commits (ACC-C13), those that load only on the data surface included |
| Permissions, row/column filters | cannot change (ACC-I1-S) | cannot change (ACC-I1-S) | cannot change (ACC-I1-S) |

- **Also**: each Group is an owner of its own, so names are unique and one memory is on per Group. Every rule that names
  organization-owned items — ACC-I26, ACC-I30, ACC-C19, ACC-A7 — holds the same for group-owned items.

- **See**: ACC-A7 · ACC-A8
- **Why**: the Orchestrator runs on quring, so its memory and skills are quring's. Taken from a data server
  they would vanish from a conversation with no data server attached, and with two data servers nobody could say
  whose apply; a data server is a general MCP server that gives every client the same thing. quring has no
  Semantic Layer, so the deployment's behaviour belongs to the organization and is written by the people the customer
  trusts with it (PID-I16). What a Universe's people shared on the data surface is shared on quring by the Group
  that reaches that Universe, so it loads for the same people (PID-I33); a Group linked to no Universe shares among
  its members wherever they work. A person's own preferences keep every rule they have on the data surface, being
  the same items.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextRules.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/Ownership.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/QuringCustomContext.java`
- **Tests**: none
<!-- /generated -->

#### ACC-I26 · An organization-owned item changes only through an approved Approval Request
- **When**: a person registers, edits, turns on, turns off or deletes an organization-owned item
- **Evaluation**: first matching row, top to bottom

| # | Condition | reject | request | store |
|---|---|---|---|---|
| 1 | the person does not hold `quring.shared-context.write` | yes | no | no |
| 2 | the change fails a registration check (ACC-C1, ACC-I10) | yes | no | no |
| 3 | the person holds `quring.shared-context.maintain` | no | no | yes: kept as an Approval Request its requester approved, recorded as both |
| 4 | otherwise | no | yes | no |

- **Also**: one Approval Request carries one item's change together with the item as it stood when asked. A PENDING
  change is shown to its requester and to whoever may decide it (ACC-C16) and loads into no turn. It does not
  expire; its requester may cancel it while it is PENDING. Turning a memory on turns the other memory of the same
  owner off when the request is approved (ACC-I7c, ACC-A7).
- **See**: ACC-I30 · AP-A2
- **Why**: an organization item loads into every person's turns the moment it is stored, and quring has no
  Branch to hold it, so the review a Pull Request gives on the data surface is given here by an Approval Request; a
  pending change that loaded anywhere would make the review advice. Screens call it an Approval Request because Pull
  Request is a name people outside the Semantic Layer do not know. A request that never expires is safe because
  approving it over an item that moved since is refused (ACC-I30). Holding `quring.shared-context.maintain` stands
  where a Semantic Layer Maintainer merging their own Pull Request stands, so a deployment with one System Admin can
  still change its organization items.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextChanges.java`
- **Tests**: none
<!-- /generated -->

#### ACC-I27 · A quring turn loads the person-owned items of the account that opened it
- **When**: the Orchestrator builds a turn's system prompt, in a conversation with one or more people
- **If all**:
  - an account opened the turn with its own input
  - the personal context setting is on (ACC-I3)
- **Then**: inject and list that account's person-owned items that are on, and no other participant's
- **Otherwise**: inject and list no person-owned items
- **See**: ACC-I16 · ACC-I3
- **Why**: several people may share a conversation, but a person's preferences are theirs alone: another participant's
  would load into a turn they did not ask for, a leak hidden in prompt text (ACC-I16). Failing closed costs a
  preference; carrying someone else's is a defect.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/OrchestratorInstructions.java`
- **Tests**: none
<!-- /generated -->

#### ACC-I29 · Every quring change, decision and import leaves a record
- **Applies to**: register, edit, turn on, turn off, delete, commit, restore, request, approve, decline, cancel and
  import of quring custom context, and every refusal of them
- **Rule**: each leaves one Audit Log line naming the actor, the ownership and name of the item (or the Approval
  Request) and the outcome. The body and the application condition are never in it.
- **See**: AP-I9
- **Why**: text that steers every answer is the first thing asked about after an answer goes wrong. The body stays
  out because the item holds it, and an Audit Log reader is not always someone who may read a person's items.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextChanges.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditEntry.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditKind.java`
- **Tests**: none
<!-- /generated -->

#### ACC-I30 · Who decides an organization Approval Request
- **When**: a person approves or declines a PENDING Approval Request for an organization-owned item
- **Evaluation**: first matching row, top to bottom

| # | Condition | reject | approve | decline |
|---|---|---|---|---|
| 1 | the person's account is not usable | yes | no | no |
| 2 | the person is the requester | yes | no | no |
| 3 | the person does not hold `quring.shared-context.approve` | yes | no | no |
| 4 | the request is not PENDING | yes | no | no |
| 5 | approving, **and** the item changed or was deleted after the request was made, **or** a same-named item now exists for a registration | yes: the requester asks again against the item as it is | no | no |
| 6 | approving | no | yes | no |
| 7 | otherwise | no | no | yes |

- **See**: AP-I4 · ACC-I26 · PID-I15
- **Why**: no one approves their own change, as a Semantic Layer Approver merges only other people's Pull Requests and
  AP-I4 row 1 refuses every requester; standing is read at each decision, so a Custom Role withdrawn stops deciding at
  once. Approving a change over an item that moved since would silently undo the newer change, so it is asked again.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextChanges.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/QuringCustomContextChangeRepository.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### ACC-C1 · Registering and editing
- **Applies to**: registering or editing a custom context
- **Rule**:
  - the caller gives name and body, and for a skill the application condition. It may pick target agents
    (default `NL2SQL`) and **must pick one or more loading nodes**, under ACC-I7 and ACC-I7b. Placement is
    version wiring, edited on a Branch (ACC-I7b).
  - edits of universe-owned custom context happen **all on a Branch**: body and application condition, and
    create and delete too (ACC-I14). User-owned items are off the axis and are edited in place, on quring (ACC-A9).
  - over a cap, it is rejected, not saved (ACC-I10).
  - the name is unique within the owner; a duplicate is rejected at registration, because the activation
    decision finds the item again by name. The system removes from the name any character that would break
    the structure of the injection block or catalog before storing it.
  - observation records name an item by its name at the time; a later rename does not follow them.
- **Why**: one validation for every surface keeps caps, required values and ownership from differing per
  screen (ACC-C6).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#applyEdit` · `AgentCustomContextService#createResolved` · `AgentCustomContextService#normalizeTitle` · `AgentCustomContextService#requireUniqueTitle`
- **Tests**: `AgentCustomContextBirthStatusTest` · `AgentCustomContextOwnerAxisTest`
<!-- /generated -->

#### ACC-C2 · Ownership and kind are fixed at creation
- **Applies to**: an existing custom context
- **Rule**: ownership and kind are set at creation and no edit changes them.
- **Why**: if ownership could change, what a user made could be promoted into deployment behavior.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContext#update` · `AgentCustomContextService#applyDiff` · `SlVersionDiffService`
- **Tests**: none
<!-- /generated -->

#### ACC-C3 · A name can change, and the key moves with it
- **Applies to**: renaming a custom context
- **Rule**: the name is a key: the diff matches items across versions by it, universe-owned target agents
  hang on it (ACC-I7b), and agent tools aim at their target with it. So on rename:
  - a new name that duplicates one within the same owner is rejected, as at registration. A skill whose new
    name equals a Product skill's is rejected too: such a custom skill does not load (ACC-I5e), so it would
    vanish silently on rename. A Semantic Context Skill (ACC-I24) cannot take a name an expression, a join or a
    table of its version holds (SL-I21), at registration or rename or when new loading nodes make it one.
  - universe-owned target agents are copied to the new name. The old name's value is not deleted: main reads
    the old name until merge.
  - the diff reports a delete of the old name and an add of the new one, and merge applies them as they are.
  - on/off, body and application condition stay as they are.
  - **a Semantic Context Skill (ACC-I24) takes the citations of its old name along** (SL-I38 row 5). The
    rename of a Semantic Context memory, which is not a citation target (SL-I32), or of an item that is not
    Semantic Context touches no citation.
  The names of prompts, tools and response formats do not change: node wiring points at those names, and
  tools and response formats are product-owned.
- **Why**: a rename that left the key behind would detach the item from its diff history and its wiring
  (ADR h7rnn3).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#requireRenamable` · `CustomContextScopes#carry` · `SlVersionDiffService`
- **Tests**: `CustomContextRenameTest` · `SemanticContextCitationTest`
<!-- /generated -->

#### ACC-C4 · The console agent creates, edits and deletes; turning on or off and placement are a person's card
- **Applies to**: custom context through the console agent's tools
- **Rule**: custom context is read and edited with the same tool family as prompts, tools and response
  formats. The agent may **create universe-owned items, edit name, body and application condition, and
  delete**. Turning on and off is a person's decision: it is a confirmation card the person confirms,
  with the person's own surface beside it (UX-I20). Renaming exists here and on the
  surfaces ACC-C6 names for universe-owned items. The agent sees universe-owned items, **on or off**, each saying
  whether it is on (ACC-I17). "Agent" here is whoever calls these tools for a person because a model chose to — the
  console agent, an outside MCP client, quring's Orchestrator.
  - **it creates only universe-owned items, and they start on.** An item that is off is not loaded on Branch
    runs, so one the agent created off would change nothing it could check. Creation happens
    only on a Branch, so starting on leaves operation's answers unchanged until merge.
  - **it does not create a memory where another memory is already on for the same node**: turning it on
    would turn the other off (ACC-I7c), and the agent must not make the decision that a whole existing
    directive drops out. Instead it appends to that memory's body or picks only nodes that do not overlap.
  - **placement (target agents and loading nodes) is set by the agent only at creation.** Afterwards a person
    changes it, by a confirmation card or on the screen that writes the item (ACC-C6): which agent
    carries what is a person's decision.
  - **the agent writes application conditions too**: a skill without one is never pulled, so having the
    agent make skills while leaving that sentence to a person does not work.
    - **an edit or delete needs no card**: it is written on a Branch and reaches operation only through a merge.
- **Why**: turning on and off is the deployment's intent about applying the item (ACC-I3-S).
  Create and delete were once outside this tool family, on the ground that "all four must stay grouped as
  editing what exists"; as a result an agent tuning a domain could not create the one memory it needed and
  had to hand off to a person.

<!-- generated: spec-links — do not edit -->
- **Code**: `AddContextHandler` · `AgentCustomContextService#createUniverseForConsoleTrusted` · `CustomContextLookup#find` · `EditContextHandler`
- **Tests**: `AgentCustomContextBirthStatusTest` · `EditContextHandlerTest` · `ListContextHandlerTest` · `OffCustomContextIsListedAndEditableForEveryCallTest` · `VersionCustomContextSettingAreasTest`
<!-- /generated -->

#### ACC-C5 · User-owned commits are taken and restored only by the owner
- **Applies to**: commits of user-owned custom context
- **Rule**: list, direct commit and restore live on the owner's own screen on quring (ACC-C6, ACC-A9) and as a
  confirmation card the owner confirms (UX-I20). The target is always the authenticated principal (ACC-I16), with
  no owner argument. An agent never takes or restores a commit by its own write: it reads the list, hears
  of the commit taken just before its edit together with the edit's result, and raises the card; the decision to
  restore is the person's. Deleting a user also deletes that person's commits.
  The owner's screen calls a commit a state they kept and shows it with the number an agent names it by, so what the
  agent says finds the same row.
- **Why**: undoing a personal state is the owner's decision (ACC-C6). The owner's items load into their questions at
  once and pass no merge, so a restore the agent wrote itself could be steered by an instruction hidden in what it
  read; a card the owner confirms keeps the decision theirs while the agent prepares it, as on every other screen
  operation (ADR pcz014).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonalContextCommits.java`
- **Tests**: `DeleteContextHandlerTest` · `EditContextHandlerTest`
<!-- /generated -->

#### ACC-C6 · One editing surface per channel
- **Applies to**: listing, adding, editing, turning off and deleting custom context
- **Rule**:
  - these happen on **the screen the owner uses**: personal context on quring, in the owner's own window (My
    context) and nowhere else (ACC-A9), universe-owned context on the Agent screen, **where prompts are edited**,
    **except Semantic Context** (ACC-I24).
  - My context asks before it deletes an item: a deletion there takes no commit (ACC-I18), so the item may be in none.
  - **Semantic Context is listed, added, edited, renamed, turned on and off and deleted on the Semantic Layer
    screen** (SL-C12), its one place. **Its writes are Semantic Layer writes**:
    whoever may write the Semantic Layer's definitions on a Branch (Semantic Layer Editor, AR-C5) writes it,
    only on a Branch, and it reaches main by Pull Request with the rest of the Semantic Layer (SL-C12). Those
    write calls touch only Semantic Context: what they create is universe-owned, loads into NL2SQL's
    SQL_AGENT and starts off (ACC-C9), and they refuse an item that is not Semantic Context, a placement change
    that would drop SQL_AGENT, and turning on a memory that would turn off (ACC-I7c) a memory that is not
    Semantic Context. They reach the same core as every other surface, so caps, required values and ownership
    checks are the same (ACC-C1).
  - on the Agent screen a person sees Semantic Context for the nodes it loads into, read-only; a
    universe-owned item added or placed there cannot take SQL_AGENT.
  - **a channel that cannot draw screens gets its own handle** (UX-I1 · UX-I7): outside agent clients.
    Without it that channel's owners could not touch their context at all.
    - universe-owned context other than Semantic Context is edited on the Agent screen and by a confirmation card under
    the confirming person's roles (UX-I20). Another person's personal context is a Universe Admin's to edit on quring
    (ACC-C16 row 5); naming yourself as the owner there is refused, because your own is edited from your own place.
  - one surface per channel is about surface count; it does not narrow the permission system (ACC-C7 holds).
    The Agent screen opens to Universe Admins only, so a Semantic Layer level without Universe Admin writes
    universe-owned items other than Semantic Context through the console agent's tool, on a Branch; a Universe
    Admin without a Semantic Layer level opens the screen and reads it, but its writes are refused (ACC-C7).
  - **the console agent's tool is the same surface**: custom context enters the tool for prompts, tools and
    response formats as two types (`type=memory` · `type=skill`), with no tool family of its own. Turning
    on and off and changing placement go out as confirmation cards (ACC-C4); **off custom context is listed and edited
    like the rest** (ACC-I17), and the card that turns an item on names it from the list. The tool aims at
    its target by type and name and takes no proof of reading (MSF-C15).
- **Why**: custom context is text loaded into the prompt, so a separate place would leave no screen showing
  "all text that really loads into this node"; the Agent screen still shows Semantic Context for its nodes
  for that reason. Semantic Context is written with the Semantic Layer because its body cites the Semantic
  Layer and the Semantic Layer cites its Skills (SL-I32): writing it there shows what it cites and what cites a
  Skill, and lets a missing
  citation become an Expression in the same place. Its writers are the Semantic Layer's because an item and
  the definitions it cites change together: a person who may rename an Expression but not the procedure citing
  it would leave the procedure behind, and the procedure's change would miss the review the definition gets.
  Those calls refuse what would change custom context outside Semantic Context, a memory switched off
  included, because Semantic Context is only what the Semantic Layer cites and is cited by; a change landing
  outside it would be one nobody writing the Semantic Layer can see. Leaving Semantic Context writable on the Agent screen
  too would give one item two write places in one channel. A second place in a channel would also let caps,
  required values and ownership checks differ per screen. In the tool, it keeps the agent from editing a prompt while blind
  to the custom context that loads into it.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#createSemanticContext` · `AgentCustomContextService#deleteSemanticContext` · `AgentCustomContextService#editSemanticContext` · `AgentCustomContextService#setSemanticContextActive` · `ListContextHandler` · `SemanticContextController` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextController.java`
- **Tests**: `AgentCustomContextAgentKeepsSemanticContextTest` · `SemanticContextHasOneWritePlaceTest` · `SemanticContextWritesFollowSemanticLayerTest` · `UniverseItemCardFollowsSemanticLayerTest` · `VersionCustomContextSettingAreasTest`
<!-- /generated -->

#### ACC-C7 · Ownership boundary
- **Applies to**: who owns and who may write a custom context
- **Rule**:
    - the owner of an item registered on the data surface is always the Universe: the Agent screen and, for Semantic
    Context, the Semantic Layer screen register it (ACC-C6), and no request names an owner. A person's items are
    registered on quring, where the owner is **the authenticated principal** or the person a Universe Admin names
    (ACC-C16).
  - **every register, edit and delete of universe-owned items is a Semantic Layer write**: it requires a
    Semantic Layer level (AR-I1), on a Branch only, on every surface. Universe Admin alone does not write it;
    on the Agent screen it opens the screen, and the write still needs the level. Semantic Context is that
    same Branch write (ACC-C6).
  - **the console agent's tool path checks the level twice**: the session loads the write tools only for a
    Semantic Layer level and gives others their Suggest tools (MSF-I15), and the thread the tool runs on
    carries the person's authentication context, so the Version write guard checks the level again on the
    call. What the list decides there is **which items the agent can reach** (ACC-I17): an item not in the
    list has no detail and no edit, so personal context is kept from the agent by the one
    check that builds the list, not by a check on each edit.
  - **the installation flow is the only path that skips the level check**: while it fills an empty slot of
    main (SV-I13), the domain note the person wrote is registered as universe-owned memory on the installation
    Branch it imports the tables into, and that person has no role yet. It is safe only because it writes
    nothing but into the Universe the caller has just set up, on that Branch, and only while main has no
    semantic table; once the slot is filled the same call is refused and the write goes through a Branch
    like any other. It takes no target Universe, so it cannot reach another's scope.
- **Why**: universe-owned is deployment behavior; if users could edit it, a path would open for users to
  write the deployment's behavior. A Branch is not such a path: nothing on it reaches operation except by a
  Pull Request (SV-I13), the gate every Semantic Layer definition passes. Prompts and custom context change
  together with the definitions they cite, so they are written by the same level as those definitions:
  holding them to Universe Admin would split one change across two people without adding a review the Pull
  Request does not already give, and letting a Universe Admin without the level write them would open a
  Semantic Layer write that bypasses the Semantic Layer's own role.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#list` · `AgentCustomContextService#requireManageable` · `ContextEditController` · `SemanticContextController` · `VersionWriteGuard#rejectIfNotWritable` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextController.java`
- **Tests**: `SemanticContextWritesFollowSemanticLayerTest` · `UniverseItemCardFollowsSemanticLayerTest`
<!-- /generated -->

#### ACC-C8 · The product seeds nothing into this space
- **Applies to**: custom context in a new deployment
- **Rule**: the product plants nothing here (CTX-I5). Reference writings exist only as example documents, and
  copying them is that deployment's own act, so a new deployment's custom context space is empty.
- **Why**: the space is for owners to fill; anything seeded would show a deployment directives it never
  wrote in their own list.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProductSkills` · `SeedLoader` · `quvi-data/src/main/resources/seed/skills.yaml`
- **Tests**: `SeedLoaderTest`
<!-- /generated -->

#### ACC-C9 · Universe-owned items made on a screen start off
- **When**: a universe-owned item is created
- **Evaluation**: first matching row, top to bottom

| # | Condition | register |
|---|---|---|
| 1 | the console agent creates it | on (ACC-C4) |
| 2 | a version import creates a missing Semantic Context item (ACC-C11) | on **or** off, as the file carries it |
| 3 | otherwise | off; turning it on is a separate act on the Branch |

- **Also**: row 3 is a Semantic Layer level creating it on a screen: the Agent screen **or** the Semantic Layer
  screen (ACC-C6).
- **Why**: the agent can neither see nor turn on an item that is off, while a person on the screen can and
  decides separately whether to apply it (ACC-I3-S). An import restores what another version already decided,
  as it does for an existing item's on/off (ACC-C11); it lands on a Branch, so nothing reaches operation before
  a merge.

<!-- generated: spec-links — do not edit -->
- **Code**: `AddContextHandler` · `AgentCustomContextService#createResolved` · `AgentCustomContextService#createSemanticContext` · `AgentCustomContextService#createUniverseForConsoleTrusted` · `AgentCustomContextService#importMissingSemanticContext`
- **Tests**: `AgentCustomContextBirthStatusTest`
<!-- /generated -->

#### ACC-C10 · Branch changes: applying and cancelling
- **Applies to**: custom context edited on a Branch
- **Rule**: a Branch's edits **reach main by merge**, and on merge **the old main state (body, on/off,
  application condition) is kept as that commit's snapshot**, the basis for later seeing "what did this
  commit change". Cancelling before merge is **discard** of chosen items (SV-C11) or discarding the Branch.
  Undo after merge belongs to version-level revert, not this domain.
- **Why**: applying a custom context change writes the target version's own row, so applying in reverse on a
  Branch touches only that Branch, never main.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#applyDiff` · `SlMergeService#discardBranchChanges` · `SlVersionDiffApplyService`
- **Tests**: `CustomContextBranchBirthMergeTest` · `SlMergeCheckServiceTest`
<!-- /generated -->

#### ACC-C11 · Version export carries universe-owned items; import creates only missing Semantic Context
- **When**: a version export's custom context item is imported into a version (the import's Branch)
- **Evaluation**: first matching row, top to bottom

| # | Condition | store | register | skip |
|---|---|---|---|---|
| 1 | an existing custom context matches the item by (version, ownership, name) | yes: its body, on/off, application condition, target agents and loading nodes into that row; placement overwrites the Branch's wiring (ACC-I7b) | no | no |
| 2 | the item is universe-owned **and** its placement makes it Semantic Context (ACC-I24) | — | yes: a universe-owned item with the file's kind, body, application condition, placement and on/off (ACC-C9); when a cap or another registration check refuses it, skip it with a warning naming the item and the reason, and the import goes on | no |
| 3 | otherwise | no | no | yes, with a warning |

- **Also**: export carries each item with its kind, body, on/off, application condition, target agents and
  loading nodes (the last two read from that version's wiring); Semantic Context goes in the SL block and the
  rest in the Global block (SL-I57). A file without kind is read
  as a skill when it has an application condition, else a memory. From an old export, an absent loading-nodes
  value leaves the target's untouched, and an empty one is filled per ACC-I22. The import's summary counts
  custom context updated, added and skipped. **Only universe-owned items are carried**: other deployments of
  the same domain using similar custom context is a statement about deployment behavior, which does not hold
  for personal items.
- **Why**: a Semantic Context item is part of the Semantic Layer's definition, as an Expression is, and
  import creates Expressions: a file that brought the definitions without the procedures citing them would
  arrive with its citations broken. Creating it is safe for the same reason creating an Expression is: the
  import lands on a Branch and reaches operation only by a Pull Request's merge. Other custom context is not
  created: it is deployment behavior outside the Semantic Layer, steering other agents and nodes, and a file
  moved for its definitions should not plant it. Personal items are not carried because **(1)** they could
  never apply: import matches by (version, ownership, name), personal rows have no version and import creates
  none; **(2)** the owner key is that deployment's user id and does not cross deployments; **(3)** export is a
  file moved between deployments, so it would take every user's directives out without their
  knowing. Writing without the version would let an import entering on a Branch turn on operation's strategy
  and overwrite other Universes of the deployment.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#createResolved` · `AgentCustomContextService#importItem` · `AgentCustomContextService#importMissingSemanticContext` · `AgentCustomContextService#importedScope` · `AgentCustomContextService#snapshotForDiff` · `CustomContextPortabilityService#export` · `CustomContextPortabilityService#importedKind` · `CustomContextPortabilityService#merge` · `GlobalScopePortabilityService#mergeCustomContexts` · `SemanticContexts#isItem`
- **Tests**: `ImportCreatesMissingSemanticContextTest` · `SemanticContextTravelsInTheSlScopeTest` · `SlExportImportLegacyTest`
<!-- /generated -->

#### ACC-C12 · Turning off and deleting
- **Applies to**: ending an item's effect
- **Rule**: turning off keeps the item and stops only its loading. Deleting removes the item and its body.
- **Why**: off is reversible, so the item stays to be turned back on; there is no count cap for a slot to be held
  against.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#deleteItem` · `AgentCustomContextService#setActive`
- **Tests**: none
<!-- /generated -->

#### ACC-C13 · Deleting a user removes their custom context
- **When**: a user is deleted
- **If all**:
  - the user owns custom context
- **Then**: delete it with its bodies (and their commits, ACC-C5)
- **Otherwise**: nothing
- **Also**: the cleanup is the application's job; it does not rely on storage cascade delete.
- **Why**: referential cleanup belongs to the application on every DBMS, not to vendor-specific cascades.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#purgeForUserDeletion` · `quvi-agent/src/main/java/com/daquv/quviagent/account/AccountDeletions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonalContextCommits.java`
- **Tests**: none
<!-- /generated -->

#### ACC-C14 · Querying does not depend on custom context
- **Applies to**: the query interface
- **Rule**: the caller need not know personal context exists. With or without custom context, the setting on or
  off, the query interface is the same. Failure to read custom context or to make the activation decision
  never fails the query (ACC-I8).
- **Why**: custom context is an addition to the prompt, not a part of the request contract.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#readBodies` · `AgentCustomContextResolver#resolveInto` · `SkillHandler`
- **Tests**: `AgentCustomContextResolverTest`
<!-- /generated -->

#### ACC-C15 · What loaded is observable afterwards
- **Applies to**: the observation record of a query
- **Rule**: which custom contexts loaded into a query can be checked afterwards, memory and fired skills
  told apart. Skills that **did not fire** can be checked too.
- **Why**: "why did my skill not apply" is the most common question, and the prompt alone cannot answer it
  (ACC-I15).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#resolveInto` · `SkillHandler`
- **Tests**: none
<!-- /generated -->

#### ACC-C16 · Who reads and writes quring custom context
- **Applies to**: every read and write of quring custom context, on any surface
- **Evaluation**: first matching row, top to bottom

| # | Condition | show | edit |
|---|---|---|---|
| 1 | the caller's account is not usable | no | no |
| 2 | an organization-owned item | yes, read-only, to every person but those a Group turned `ORGANIZATION_CONTEXT` off for (PID-I43); among them only to holders of `quring.shared-context.write` **or** `quring.shared-context.approve` | a holder of `quring.shared-context.write`, through ACC-I26 |
| 2a | a group-owned item | yes, read-only, to the Group's members and to holders of `quring.shared-context.write` **or** `quring.shared-context.approve` | a holder of `quring.shared-context.write`, through ACC-I26 |
| 3 | a PENDING Approval Request | to its requester and to holders of `quring.shared-context.write` **or** `quring.shared-context.approve` | its requester cancels it; a holder of `quring.shared-context.approve` decides it (ACC-I30) |
| 4 | the caller's own person-owned items | yes | yes; registering only while the personal context setting is on (ACC-I3) |
| 5 | another person's person-owned items, **and** the caller is a Universe Admin, **and** one of that person's Universes is one of the caller's Universes | yes | yes, as the owner would, except commits (ACC-C5) |
| 6 | otherwise | no | no |

- **See**: ACC-C7 · PID-I20
- **Why**: the boundary of ACC-C7, drawn with quring's roles. The people the customer trusts with
  deployment-wide skills and memories hold the Permission (PID-I16). A Universe Admin, who on quring reads the
  accounts it shares a Universe with (PID-I20 row 4), checks a person's claim by reading what loaded into that
  person's turns. Whoever the organization's items load for sees them, and a Group's members its items, since they load
  into their turns.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextChanges.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextController.java`
- **Tests**: none
<!-- /generated -->

#### ACC-C17 · A quvi-data deployment's Orchestrator items are imported once
- **When**: a System Admin imports a quvi-data deployment's version export (ACC-C11)
- **Evaluation**: first matching row, top to bottom, for each item in the file

| # | Condition | skip | request | register |
|---|---|---|---|---|
| 1 | the item does not load at the data surface's Orchestrator: its target agents and loading nodes, read as ACC-I21 reads them and filled as ACC-I22 fills them, do not reach `ORCHESTRATOR` | yes, silently | no | no |
| 2 | the same owner has an item of that name, case ignored, **or** a PENDING Approval Request registering one, with the same kind, body and application condition | yes, silently: imported before | no | no |
| 3 | the same owner has an item of that name, **or** a PENDING Approval Request registering one | yes, with a warning naming it | no | no |
| 4 | universe-owned, **and** a registration check refuses it (ACC-C1, ACC-I10) | yes, with its reason | no | no |
| 4a | universe-owned, **and** no Group was made for its Universe (PID-I33) **or** that Group was deleted | yes, with a warning naming the Universe | no | no |
| 5 | universe-owned | no | yes: one per item, by the importing System Admin, registering a group-owned item of the Group made for its Universe with the file's kind, name, body, application condition and on/off | no |
| 8 | otherwise | yes, silently: the person's own items are used where they are (ACC-A8) | no | no |

- **Also**: the import answers how many items it requested and skipped, with the warnings. Nothing links an imported
  item to the data surface afterwards: the file is read once, and a later change on either side does not travel.
- **See**: ACC-I21 · ACC-I22 · ACC-I26 · ACC-A8 · PID-A1 · PID-I33
- **Why**: a deployment moving to quring must keep what steered its Orchestrator, without the import becoming a
  way around the review: shared items enter as Approval Requests like any other change, each Universe's under the Group
  that reaches the same people (PID-I33). Run again, the import finds what it brought and makes nothing twice.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextImport.java`
- **Tests**: none
<!-- /generated -->

#### ACC-C19 · quring Orchestrator edits custom context only as its person may, and on their card
- **Applies to**: the Orchestrator's tools for quring custom context
- **Rule**: the tools see what the account that opened the turn would see that is on: its own person-owned items and
  the organization-owned items and the group-owned items of the Groups that apply to the turn (ACC-I17); nothing else
  exists for them. They create, edit and delete; turning on or
  off is a person's act, on the screen or on a card of the screen's area (UX-I20). That area shows what the screen
  shows: for the person's own, every item they own, on or off and wherever it is placed (ACC-A8).
  - an edit or delete of the person's own item is written only when the person confirms the write-confirmation card,
    and a commit is taken just before it (ACC-I18). The tools do not create person-owned items.
  - creating, editing or deleting an organization-owned item makes an Approval Request in the person's name, and
    only for a holder of `quring.shared-context.write` (ACC-I26); an item it creates is on once approved.
  - a holder of `quring.shared-context.maintain` gets a confirmation card first, showing the current and new values;
    the request is made and applied (ACC-I26 row 3) only when they confirm it, and is refused if the item moved since
    the card was made. A request no one pressed for stays PENDING, whosever name it is in.
  - in a turn no person is present for, nothing is written.
- **See**: ACC-C4 · ACC-I26
- **Why**: the reasons of ACC-C4. The person's own items load at once with no review, so an instruction hidden in what
  the agent read could otherwise rewrite them; organization items already pass a review, so the agent's call only
  asks for one. Where the person may skip that review, their press is the only one left, so it is asked for.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/OrchestratorContextEdits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/context/AddContextTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/context/CustomContextLookup.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/context/DeleteContextTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/context/EditContextTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/context/GetContextTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/context/ListContextsTool.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### ACC-A1 · Display requests are realized only at the SQL-writing stage
- **Applies to**: directives like "column order" and "total row"
- **Rule**: to the user these are display requests, but they are realized only when SQL is written: the
  table the user sees is a direct projection of the SQL result (column order = SELECT list order, table rows
  = result rows), with no stage between that reorders or adds rows. The agent that answers receives
  that table's row count and a sample. The screen does not handle them either: a grand total needs
  all the data, which the screen does not have. If the loading nodes include ORCHESTRATOR, the item loads
  there too (ACC-I7), but the table cannot be fixed from there; not inventing a total from the sample is the
  right behavior. So such a directive's loading nodes must include a node that writes SQL; picking only the
  answer node fails without error.
- **Why**: it looks as if display directives belong on the answer or the screen; they cannot be realized
  there.

<!-- generated: spec-links — do not edit -->
- **Code**: `CustomContextNodes` · `CustomContextNodes#consuming`
- **Tests**: none
<!-- /generated -->

#### ACC-A2 · Failure directions are opposite by kind
- **Applies to**: ACC-I8
- **Rule**: one kind fails open, the other closed. Two failures in one domain fall opposite ways because the
  expected default state is opposite.
- **Why**: memory is expected to load, a skill is expected not to.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#resolveInto` · `SkillHandler`
- **Tests**: `AgentCustomContextResolverTest`
<!-- /generated -->

#### ACC-A3 · Only skills pay the catalog cost
- **Applies to**: the prompt of a user with custom context
- **Rule**:
  - memories add no catalog lines. Custom skills reach the catalog only for a user with at least one skill, and
    those few lines are names and application conditions, not bodies.
  - Product skills (ACC-I5e) stand in the catalog whatever the user holds, so a node with Product skills carries
    the catalog even for a user with only memories or no custom context; that is the one line per Product skill
    ACC-I5e prices in, not a cost memories add.
- **Why**: the gate is the skill's feature, so only skills pay for it.

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractPromptBuilder` · `SkillCatalog#block` · `SkillCatalogs#lines`
- **Tests**: none
<!-- /generated -->

#### ACC-A5 · One surface, but a different screen per person
- **Applies to**: where custom context is edited
- **Rule**: owners see their context in the screen they use, quring's My context; a Semantic Layer level writes universe
  context on the Agent screen. No person ever faces two surfaces in one channel, so this does not add a surface. What
  differs is **the range of the list shown**, not caps, required values or ownership checks, which live in
  one core place.
- **Why**: when the only surface was the admin console behind its role floor, owners could not open the
  list of items that load only into their own queries (ACC-I16), an undecided side effect. A stopgap opened the
  console to owners, but sending someone who came to ask questions to the admin channel is no answer (UX-I10); the owner's place is their own screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#list` · `ContextEditController#customContext` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextController.java`
- **Tests**: `AgentCustomContextCustomerScopeTest`
<!-- /generated -->

#### ACC-A6 · What the registration screen asks is exactly what the system uses
- **Applies to**: fields of a custom context
- **Rule**: no derived field exists that the user did not write: the name is one value on screen, in the
  decision and in the injection block, and no axis asks the user about the system's needs (such as a
  category). Loading nodes are asked, but they are a fact the registrant knows (which stage the directive is
  for), not a system need, so they are asked and empty is rejected (ACC-I7).
- **Why**: this domain fails by silence (ACC-I4), so input the user cannot see that changes decision or
  placement would leave no place to fix.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextResolver#render` · `AgentCustomContextService#requireScopeFits` · `quvi-data/src/main/java/com/daquv/quvi/service/agentcustomcontext/AgentCustomContextService.java`
- **Tests**: `AgentCustomContextResolverTest` · `CustomContextTitleIsOneValueTest`
<!-- /generated -->

#### ACC-A7 · Organization and group items have no Branch, version, target agents or loading nodes
- **Applies to**: quring custom context
- **Rule**: an organization-owned or group-owned item is one row, changed in place when its Approval Request is approved; it
  has no Branch, no version and no export (ACC-I14, ACC-C10 and ACC-C11 do not apply). It picks no target agents or
  loading nodes: quring's one agent is the Orchestrator, so it loads there (ACC-I7, ACC-I7b and ACC-I21 do not
  apply), and ACC-I7c holds with that one node, so one memory per ownership is on. A person-owned item is a user-owned
  item of the data surface (ACC-A8) and keeps its target agents and loading nodes: they decide whether it loads at the
  Orchestrator, and ACC-I7c turns off the person's memories that share a node with the one turned on. The one placement a
  person can choose is "where conversations load it" (ACC-A8). Universe-owned items on the data surface keep every rule above.
- **Why**: a Branch exists so that a change waits for review before it reaches operation, and on quring the
  Approval Request is that wait (ACC-I26); placement exists because the data surface runs many nodes, and the
  quring runs one. A person's item is the data surface's own item, so it keeps the placement that decides where it
  loads there.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextPlacement.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/QuringCustomContext.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/QuringCustomContextRepository.java`
- **Tests**: none
<!-- /generated -->

#### ACC-A8 · A person's items on quring are the user-owned items of the data surface's tables, never a copy
- **Applies to**: person-owned items and their commits on quring
- **Rule**:
  - quring runs on the database of the quvi-data it is deployed beside (PID-A1), and a person's person-owned items
    are that person's user-owned items there, read and written in quvi-data's tables by quring alone (ACC-A9). quvi-data's schema creates and changes these tables and quring's never does; on a database
    without them quring does not start.
    - quring lists and edits **every** item the person owns, and loads those that reach the Orchestrator, their target
    agents and loading nodes read as the data surface reads them (ACC-I7b, ACC-I21, ACC-I22). An item that is on and
    does not reach it is told as not loading (ACC-I4), and its owner, or a Universe Admin for them, can place it at the
    Orchestrator's node; no other placement is offered and nothing moves it on its own. Names are unique, and ACC-I7c is
    decided, across all the person's user-owned items.
    - an item quring registers targets the Orchestrator and loads at its one node, and takes its id the way the data
    surface gives one.
    - commits are kept with them (ACC-I18), those quvi-data took in an earlier version included, and are listed and
    restored alike. A snapshot holds all the person's user-owned items, wherever they are placed.
  - organization-owned items and Approval Requests have no counterpart on the data surface and stay in quring's
    own tables.
- **See**: ACC-I25 · PID-A1
- **Why**: quring arrives where quvi-data already runs, and its people already have their preferences there; using
  the same rows means nobody is moved, rehearsed or rolled back. A copy would drift silently: a preference edited in
  one place would keep steering answers from the other. The
  Orchestrator's own node is the place a preference written for quring's turns is for; writing the query
  agent's nodes would steer SQL with a sentence meant for the answer. An item the data surface's own screen once
  registered stands at the query agent's nodes, where no turn loads a person's items: hidden, it would hold a name
  its owner cannot see taken, and moved without asking, it would start steering answers nobody asked it to.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextPlacement.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonCustomContext.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonPlacements.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonalContextCommits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/QuviTexts.java` · `quvi-agent/src/main/resources/db/changelog/v1.0.0/001-require-quvi-tables.xml`
- **Tests**: none
<!-- /generated -->

#### ACC-A9 · quring alone writes and reads a person's items; quvi-data only converts and deletes them
- **Applies to**: user-owned custom context and its commits
- **Rule**: a person's item is registered, edited, renamed, turned on or off, placed, deleted, committed and restored on
  quring only (ACC-C16). quvi-data has no endpoint, setting area or tool that writes one or names a person as an owner, and
  a write that aims at a person's item by its id finds nothing. No prompt, screen or answer of quvi-data reads one
  either: whether an item loads is told where its owner keeps it, on quring (ACC-I4). What quvi-data does to these rows is only:
  - the conversion at startup of values an older version stored in another form, which changes how a value is written
    and not what it says;
  - deleting them with the person (ACC-C13).
- **Also**: what quvi-data serves over MCP — its instructions, prompts and skills — carries no person's item (MSF-IC1),
  so it is the same whatever people keep here.
- **See**: ACC-A8 · AR-I30
- **Why**: quvi-data has no screen of its own and no turn that loads a person's items, so a second writer there
  served nobody and could only differ: it registered at the query agent's nodes, where nothing loads them. Two
  writers of one row are also two copies of every check — caps, names, one memory per node, the commit before an
  agent's edit — and the weaker copy decides.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#list` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/PersonalContextCommits.java`
- **Tests**: `AgentCustomContextConsoleVisibilityTest` · `PersonalContextIsWrittenByQuringOnlyTest`
<!-- /generated -->

## 6. Out of scope

- **A version screen just for custom context**: this domain has no version axis of its own; universe-owned
  rides the Semantic Layer's Branch and merge (ACC-I14) and user-owned is off the axis. A screen editing main
  without Branches would bypass that rule, so there is none, and any new screen gets the same rule from core.
- **Default custom context shipped by the product**: none. Owners fill this space and the product seeds no
  content (CTX-I5). Bodies for capabilities with tricky idioms exist in the product repo as examples, read
  and copied by the deployments that use them.
- **Team ownership**: ownership has two values only. A team value once sat reserved in the vocabulary with
  no way to create it, and was removed: adding a value means deciding registration rights, setting
  dependence, caps and version-axis participation together, and an empty reserved slot leaves all four
  undecided. The system has no team concept, so team modeling must come first.
- **Permissions and data access control**: this domain cannot change permissions or row/column filters
  (ACC-I1-S); row/column access is `access_shaping.md`.
- **Report rerun path**: refreshing a saved report does not run the query pipeline, so personal context does
  not reach it. No separate isolation exists.
- **Semantic validation of bodies**: the system does not judge whether a custom context makes sense, is
  realizable or contradicts others (ACC-I11). A bad one makes answers worse, and that feedback loop is the
  user's.
- **Automatic learning or suggestion of personal custom context**: the system does not watch a user's
  repeated requests and suggest custom context to them; registering personal custom context is the owner's
  explicit act. The path where an agent answering users leaves an **organization** definition settled in
  conversation as an operator edit call (Suggestion) is owned by `suggestion.md`; there too
  registration is a Branch edit a Semantic Layer level makes with the console agent.
- **Turning items on or off for a single question**: there is no such operation. The user turns the item off
  or writes the request into the question.

## Appendix

