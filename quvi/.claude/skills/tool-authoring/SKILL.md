---
name: tool-authoring
description: >
  seed tool(`quvi-data/src/main/resources/seed/tools.yaml`)의 `description` 과 `parameters`(JSON Schema)를 쓰거나
  고칠 때의 작성법과 checklist — tool 이 돌려주는 결과·거절 문구, tool 을 새로 둘지 말지, 고친 뒤 확인하는 법까지.
  Use when: "tool 설명", "tool description", "tool parameters", "tools.yaml", "tool 추가", "tool schema",
  "EditContext tool", "인자 schema", "tool 응답", "에러 메시지", "tool 을 쪼갤까 합칠까", "tool 개수"
---

# Writing Tool Definitions — `description` and `parameters` are the entire contract an agent reads

**These two fields are everything a reader who cannot see the handler has when deciding whether to call a
tool and what to pass it, so every fact that changes that decision belongs here and nothing that doesn't.**
The same reader then reads what the call returns (§4), and before any of it someone decided the capability
should be a tool (§5). Tool *naming* is out of scope — that is the `ToolName` contract (ADR `0058`).

## 1. Who reads these fields

The `CLAUDE.md` Javadoc rule is *"write only what cannot be derived from the code"*, decided by the test
*"if I delete this comment, does the reader lose anything?"*. That rule leans toward deletion because
**the reader has the code right there under the comment.**

A tool description's reader has none of those conditions.

| | Javadoc | Tool description |
|---|---|---|
| Reader | the next maintainer | an LLM agent |
| Sees the implementation? | yes, directly below | **never — the handler is invisible to it** |
| Can experiment? | yes, reads and re-reads | no — the description is read once, then it commits |
| Cost of being wrong | a compile error, or a review comment | **a wrong call that already happened** |
| For a write tool | — | possibly unrecoverable |

**The test is the same and the answer inverts.** Delete a Javadoc line and the reader recovers it from the
code; delete a description sentence and there is no path to it at all. State this explicitly to yourself
before writing, because the minimalism this repo trains for comments will otherwise leak here and leave
nothing but a restatement of the tool's name.

## 2. The description

**Write it in English** — one edition for every deployment (ADR `m2kq7v`). Tool text is product-owned and never
edited by customers, so there is no one to choose a language for, and the same meaning costs fewer tokens in
English. Product vocabulary keeps its `ui_glossary.md` spelling. (Seed *prompts* are different: they ship a Korean
and an English edition and the deployment picks one — edit both.)

### What earns a place

Three things, roughly in order of how often they prevent a bad call. If you cannot fill any of them, the
tool is not "simple" — it is not yet written.

1. **The boundary.** Under what condition to reach for this tool instead of a neighbour attached to the
   same node. The expensive failure is almost never "the agent didn't know what the tool does" — it is
   "the agent confused it with the one next to it". A description that explains *why this tool is the only
   thing that moves a particular outcome*, and why the adjacent-looking one does not reach it, is worth
   more than three paragraphs of feature description.
2. **Side effects and irreversibility — in the first sentence.** By the time the agent is filling in
   arguments, it has already decided to call. A warning placed at the end of a long description arrives
   after the decision it was supposed to inform.
3. **Call order.** If a tool must be preceded by another, name that tool. `"call X first; a value you have
   not read is rejected"` converts a guaranteed failed call into a correct sequence.

These are also the measured winners. Across documentation fields, adding *when to use it* and *what must hold
before calling* helped on nearly every LLM and agent setup tested, while most other fields helped on one LLM and
hurt on another.

### What does not earn a place

- **Restating the name.** For a tool named `EditColumn`, `"Edits a column's description"` tells the reader
  exactly what the name already told it. Nothing is lost by deleting it, which is the definition of a line
  that should not exist.
- **Implementation.** How the handler does it is invisible and irrelevant to the caller. What is *observable*
  — side effects, ordering, rejection rules — is not implementation and does belong.
- **Anything the schema already states.** See §3.
- **Tools that are not attached to the same node.** See below.

### The reader's world is a node, not a pipeline

An agent sees only the tools listed on its node. `defaultIn` does not spell that list out — it names the
nodes whose list the tool is *seeded* into, the operator edits each node's list afterwards, and a tool can
also be attached by name at runtime without being linked to any node at all. What sits beside you
is therefore a runtime fact, not something you can read off the tag.

Write boundaries only against tools that actually do appear beside this one. Pointing at a tool the agent
does not have is pointing at a name that, for that reader, does not exist; it cannot change any decision.

### Length

There is no cap by rule — but storage has one: `description` and `parameters` each fit 4000 **bytes** of UTF-8
(Oracle counts bytes; `—`, `·`, `→` are three each), and `SeedToolTextFitsColumnTest` fails past it. Short of that,
one wrong destructive call costs more than any description. The constraint is not length
but relevance: every sentence must survive *"which decision does this sentence change?"*.

That test cuts in both directions. It removes name restatements, and it also removes the long
philosophical passages that accumulate on mature tools — especially when the same reasoning gets copied
into two or three sibling tools. Duplication across tools is the failure mode of long descriptions: when
you later edit one, nothing tells you the copies in the others have drifted. If a fact is genuinely shared
by several tools, state it once in the tool where the decision is actually made and let the others refer
to that tool by name. The same holds against the node's system prompt: a rule the prompt already states is
not reinforced by restating it in a description, only copied.

### The first sentence is read before the tool is opened

A Deferred tool shows only its name until `LoadTools` expands it (PL-I11), and a client calling the MCP surface
often defers too, choosing what to open by searching names and descriptions (MSF-I12). So the first sentence
is often read by a search index, before anyone has decided to call. Write it in the words a user asks with —
the action and the object it acts on — not in the handler's terms: `"Finds Workflows (questions that actually
came in) by date, user or text"`, not `"Queries the workflow store"`. The side-effect warning stays in that
sentence. On quvi-data's own nodes the only other text seen before expansion is the tool's `group` head and its
`when` sentence in `tools.yaml`, so a tool filed under a group whose `when` does not cover its question is not
opened at all.

### Do not steer with a sentence what a rejection or the wiring can enforce

A sentence saying "do not use this when …" is the weakest control there is. Agents given a sanctioned route kept
taking another one, and adding an instruction to the prompt did not change that, while changing the
configuration did. When the condition is checkable, reject the call (`PRECONDITION_NOT_MET`) or leave the tool
off that node; the description then tells the reader why it will be rejected, instead of carrying the rule
alone.

### Examples

Default to none. Schema keywords and field provenance teach the value; few-shot examples can narrow how the
model explores, and the measured effect of usage examples changes sign between LLMs on the same task. Add one
only for a value whose correct form no keyword can state — the shape of an SQL fragment, which fields of a
nested object go together. Use a realistic value from this product's domain, put it in the description of the
field it illustrates, and check it on more than one LLM (§6).

## 3. The `parameters` schema

### Constraints go in keywords, not in prose

```json
// no                                              // yes
{ "type": "integer",                               { "type": "integer", "default": 50, "maximum": 200,
  "description": "Page size (default 50, max 200)" }  "description": "Page size" }
```

A constraint written in prose is not enforced. Nothing stops the agent from violating it, and nothing
tells a later editor that the prose and the schema have diverged. **A contradiction is worse than a gap**:
missing information makes an agent behave conservatively or ask, whereas two sources that disagree make it
pick one and proceed — with even odds of picking the wrong one.

Everything expressible as a keyword should be one: `default`, `maximum` / `minimum`, `enum`, `minItems`,
`required`, `pattern`. Prose then carries only what types cannot — units, ownership, ordering, cross-field
rules.

### Field descriptions carry provenance, not meaning

`"the table name to look up"` has an information content of zero — the field is named `tableName`. What the
reader does not know is **where the value comes from**: `"the table name to look up; the `name` value
returned by ListTables"`. Free-text fields are almost always the place where a previous tool's output goes,
and when that link is unwritten the agent invents something plausible instead. Naming the source removes an
entire guess-and-retry round trip.

### The two levels do not repeat each other

Both the tool `description` and the per-field descriptions are serialized into the same block and read
together, so repeating a fact is not merely wasted tokens — it is a seed for future divergence, since the
two copies will be edited at different times.

Split them by the decision each one serves: the top level answers **whether to call**, the field level
answers **what value to pass**. A fact that no single field can hold — mutual exclusion between two fields,
"exactly one of these is required" — is not duplication; the top level is its only home.

The one deliberate exception is irreversibility (§2). It is nominally about a field, but it must appear at
the top because the field level is read too late. Write it as framing there and as mechanics in the field —
two different sentences, never a copy.

### Pick the form that makes the wrong call impossible

Before writing a sentence that warns against a mistake, see whether the parameter's form can rule it out —
an `enum` instead of a free string, one field instead of two that must not both be set. Identifiers are the
ones the reader already holds from a previous read (a `name`, an `expr` as the read tool returned it), not an
internal id it would need another call to learn. Strict validation belongs to the same move: a malformed call
rejected with a reason is a mistake caught, not a cost.

What brevity must never trade away is parameter names, types, `required` and `enum` values — those are what a
model reads most. Filler words in a description can go.

## 4. What the result tells the agent

The result is read the way the description is, and it stays in the conversation for every later call. Its
envelope is fixed for every tool (MSF-C12, MSF-C13) and is not described per tool; what goes inside it is the
author's.

- **Write it in English, as the description** — the rejection reasons and notes a handler writes are product-owned
  tool text too: no one to choose a language for, fewer tokens, and one language beside an English description and
  an English prompt edition. Korean text left in existing handlers is not a pattern to follow; a reason you add or
  edit is English.
- **The description says what one call returns** — which rows or fields, in what order, at most how many. Of the
  documentation fields measured, return type and response template were among the few whose removal hurt in
  every domain tested (on one LLM).
- **A rejection names the rule that failed, and gives the valid value when the server knows it.** "unknown
  column" makes the agent guess; "no column `cust_nm` on `customer`; its columns are …", or the stored value
  echoed back (MSF-C14), ends the retry loop. A per-rule reason beat a generic error on every model measured.
  Literal fix values helped further where the reason alone could not name the fix, but once led the agent to
  apply them to the wrong item — when a suggested value could land in more than one place, say which.
- **Incomplete is said, never implied.** A truncated, paged, masked or partial result carries that fact and how to
  continue (the continuation point, SBX-C4). A result that is wrong but looks right — silently cut, or empty
  because something failed — is worse than an error: agents followed it to scores below what they got with no
  tool at all, and telling them in the description that results may be unreliable barely helped. "Nothing
  matched" and "the lookup failed" must not look alike.
- **Size it to the next decision.** Extra lines the agent did not ask for are paid for on every later call.
  Return what the next step needs and a way to get more.

## 5. Whether a capability is a tool at all

Which tools a node gets is wiring (§9). Whether a capability becomes a new tool, an argument on an existing one,
or nothing is decided when the tool is written.

- **Do not build a tool that pre-digests what the agent can already read.** A summarizer, path-finder or
  validator over material that is legible on its own is a second copy of that material, and removing such tools
  made a text-to-SQL agent faster and no less accurate — on the stated condition that its semantic layer was
  already good documentation. Here that material is the Semantic Layer: when the agent misreads it, fix its
  content rather than adding a tool that re-explains it.
- **The tool count is a cost (UX-I5).** Before adding a tool, find the tool that already reaches the same screen: a
  read joins it as a `view`, a write as an `op`. A screen gets at most one read tool and one write tool; a setting
  screen's settings, records and buttons go through its sidebar bundle's pair — `ReadResources`/`EditResources`,
  `ReadQuFeed`/`EditQuFeed` — a Context-bundle screen through its own tool, and a Pipeline through
  `ReadPipelines`/`EditPipelines` (UX-C3).
- **No two tools on one node may both fit the same request.** Picking the wrong one of two similar tools is the
  most common failure, and narrowing the list by keyword relevance did worse than showing every tool. Merge them,
  or redraw the boundary so one fact decides (§2). Read and write stay separate tools, so wiring and gates can
  treat the write one differently.
- **A tool must change what the agent can see or do.** Tools that only hold the agent's own text — notes,
  hypotheses, a scratchpad — changed behaviour little: the model writes its usual reasoning into them. A tool of
  that kind (`UpdatePlan`) is justified by what it does for the person watching, and is judged by that.
- **Granularity follows the weakest LLM a deployment runs — and the largest request the tool can get.** Narrow,
  strictly validated tools made weaker models markedly more consistent (fewer malformed edits), while strong models
  spread the same work over more turns. Bundling saves turns. So a write tool keeps one change per call with strict
  validation (a read tool may bundle what is read together, SL-C6) — **unless its targets can reach hundreds and an
  "all of them" request is natural**. Then one change per call is thousands of calls, and every call is also written
  into the conversation and every screen that shows it (one "all columns" request sent about 3,800 single-column
  calls). Such a tool takes a list: `items: [{…}]` with a `maxItems` the tool owns (state it in the description, and
  say to send the rest in the next call), and keeps the strictness *per item* instead of per call —
  - every item is validated on its own, by the rules the single form has;
  - an item that fails is named with its reason and the rest are written (the result is the record of what happened;
    one typo must not cancel hundreds), except where a failure makes the rest wrong — then reject the whole call;
  - the result lists each item with an outcome (changed, already the same, not found, ambiguous, refused), in the
    order given, so the agent never infers what was written from a count;
  - the list is an argument of the same tool, not a second tool (UX-I5), and the single form stays for what needs a
    person's confirmation card per target.
  A tool whose targets stay in the tens does not need it. The cap is the tool's own: take the number the same tool or
  its neighbours already use before inventing one, and check it on the weakest LLM a deployment runs (§6).
- **Every definition is paid for on every call it rides.** Resident definitions go out with every call (PL-I11),
  and many clients resend the whole MCP catalog with every exchange — in one measurement that cost about 3× the
  tokens of loading schemas on demand.

## 6. Checking a change

Nothing fails a build on description quality (§7), and a description change is a behaviour change.

- **On more than one LLM.** In one study 12 of 17 documentation fields switched between helping and hurting
  depending on the LLM. A wording that helps one provider can hurt another; check on the LLMs deployments run.
- **More than once.** Identical runs differed by a median 1.5× in token cost in one measurement, and reported
  gains often had confidence intervals spanning zero. One run before and one after shows nothing.
- **By the Trajectory, not only the verdict.** Did the agent pick this tool, in what order, and where did its
  errors go? Declare the intended behaviour as an Expected Call or Prohibited Call on an Eval Case, so the next
  change is checked against it.
- **Read the failed traces before trusting the score** — the expected answers and the harness can be wrong too.

## 7. Shipping a change

Every tool named in `tools.yaml` is product-owned: on every boot `SeedLoader` sets each Universe's main (on a
new commit) and every live Branch to the manifest's `description` and `parameters`, and the operator surfaces
(the Agent screen, `EditContext`) refuse to edit it. So **editing `tools.yaml` is the whole change** — the next boot
of each deployment applies it. There is nothing to re-apply by hand, and an edit made in a deployment would be
undone at the next boot anyway. A Branch row that was edited after its fork is left alone and surfaces as a
merge conflict.

Renaming a tool: change the name in `tools.yaml` and `ToolName`, and list the old name under `formerNames` in
`tools.yaml`. The next boot renames the deployed row and rewires every node to the new name. Do not keep an alias
in the enum — handlers take the current name only. Removing a tool: delete it from `tools.yaml` and `ToolName`, and
the next boot deactivates the deployed row (no handler runs it) and detaches it from every node.

**Adding a tool touches six places** (no Liquibase — definitions and links are data; the rule is CTX-I12). Missing
one is a silent gap, so go down the list:

1. **`tools.yaml` entry** — name, description, parameters JSON schema; inserted idempotently at boot.
2. **Handler** — the handler structure of MSF-C12; for a native tool the name match refers to the `ToolName` member.
3. **Conditional registration** — registered when the operator tools' surface is built, by the allowed list; for a
   native tool the check refers to the same `ToolName` member, so registration and handler share one symbol.
4. **`NodeToolHandlers`** — the tool joins the table of tools that have a handler on that node. A tool linked to the
   node but missing there is exposed as a definition and ends as an unknown tool; the Agent screen and default wiring
   read the same table. Registration (3) does not read it, so `NodeToolHandlersMatchRegistrationTest` keeps the two in
   line.
5. **Fresh-deployment link** — name the node in the entry's `defaultIn`. Default agent initialization and the backfill
   of a missing node (PL-I6b) read the default tools from there, so there is no separate edit. Startup stops when a
   `defaultIn` node is not tool-calling or has no handler for the tool in the table (4).
6. **Name contract** (native tool) — the name joins `ToolName`. Before startup aligns any row, the boot check
   compares that set with `tools.yaml`, so a name missing from either fails boot; after alignment a name without an
   ACTIVE row is logged as an error and does not stop the service.

Existing deployments get the link when a Semantic Layer level links it on the Agent screen, on a Branch. A read tool
the manifest pairs with a tool the node already carries (`standsWith`) stands without that link.

**What is enforced today:** `NativeToolContractValidator` fails the boot on a *name* mismatch (enum ⊆ ACTIVE
rows, seed ⊆ enum). Description and schema quality is checked by nobody, so nothing here fails a build —
which is exactly why it drifts unless the author applies it.

## 8. Checklist

- [ ] Description and field descriptions are in English.
- [ ] The description says something the tool's name does not.
- [ ] Its first sentence names the action and the object in the words a user asks with.
- [ ] It states when to use this tool rather than the neighbour attached to the same node.
- [ ] Side effects and irreversibility are in the first sentence.
- [ ] Any required predecessor tool is named.
- [ ] A condition the server can check is a rejection or wiring, not only a sentence.
- [ ] It says what one call returns.
- [ ] Every constraint that a JSON Schema keyword can express is a keyword, not prose.
- [ ] Every free-text field says where its value comes from.
- [ ] Any example is there because no keyword can state the value's form.
- [ ] No sentence appears at both the tool level and the field level, or in the node's system prompt.
- [ ] No sentence survives that fails *"which decision does this change?"*.
- [ ] Rejections name the rule that failed; truncated, masked or partial results say so and how to continue.
- [ ] Rejection reasons and notes the handler writes are in English.
- [ ] The largest request the tool can get ("all columns") takes how many calls? If hundreds or more, it takes a list
      with a cap, validates each item and reports each item's outcome (§5).
- [ ] A new tool went through all six places (§7).
- [ ] A new tool does not overlap a neighbour on the same node and does not re-explain what the agent can read.
- [ ] The change was checked by Trajectory, more than once, on more than one LLM.

## 9. Out of scope

- **Tool names and renames** — the `ToolName` contract, ADR `0058`. A rename produces a stale seed surface.
- **Which tools a node gets** — node configuration, not the tool definition.
- **Choosing `defaultIn` and `category`** — `defaultIn` names the tool-calling node types that get the tool by
  default, so it is an exposure decision, not a description one; `category` is the group the settings screen
  files the tool under. Both are read from `tools.yaml` at run time, not stored on the row. A deployment
  changes which node uses a tool in the node editor of the Agent tab, not through `EditContext`. Tools
  have no `agentTypes` (ADR hnd7rh).

## 10. Where the measured claims come from

How far to lean on a rule depends on its evidence, so the measured claims in §2–§6 are traced here. Most come from
one product or one benchmark. Treat them as reasons to check, not as settled.

| Claim | Source | Strength |
|---|---|---|
| *When to use* and *what must hold first* help on nearly every LLM; return type helps; most fields and usage examples change sign by LLM | DocsChisel (arXiv 2608.10037) | 3 LLMs × 3 domains; field ablation without repeats |
| Few-shot examples narrow exploration; a rule repeated in prompt and description adds nothing | Deep Agents v0.7 (LangChain, 2026-07), quoting Anthropic | reported, not measured; reward CIs span zero |
| Per-rule rejection beats a generic error; literal fix values help where the reason cannot name the fix, and once misled | Self-Reflective APIs (arXiv 2606.05037) | 3 LLMs, 10 tasks, 3 runs each |
| Plausible-wrong results score below no tool; "may be unreliable" warnings barely help | Don't Blindly Trust It (arXiv 2606.21409) | synthetic corruption, mostly 7–8B models |
| Truncated or paged results report it and give the next offset | Deep Agents v0.7 | design change, not measured alone |
| Removing pre-digesting tools (17 → 2) made a text-to-SQL agent faster with no accuracy loss | "We removed 80% of our agent's tools" (Vercel, 2025-12) | 5 queries, one run; precondition: a well-documented semantic layer |
| Keyword-filtered tool lists did worse than the full list; wrong-tool choice between similar tools dominates | ToolChoiceConfusion (arXiv 2606.06284); Advanced tool use (Anthropic, 2025-11) | 102 synthetic tasks, mocked tools; vendor evals |
| Notes-only tools change little; narrow tools help weak models, bundling saves turns | The Devil Is in the Interface (arXiv 2608.11386) | 11,700 coding trajectories, 3 LLMs |
| Instruction did not stop an agent using another route, configuration did; catalog resent every exchange ≈3× tokens; identical runs differ by a median 1.5× | The Scaffolding Matters More Than the Interface (arXiv 2608.08654) | one task, mostly single runs; the 3× rests on one client |
| A tool can consolidate several operations under the hood; bulk-update MCP tools commonly take a capped list (tens to about a hundred) and return a result per item with a summary | "Writing tools for agents" (Anthropic); published bulk-update MCP server tool docs | vendor guidance and unmeasured conventions; a list argument is sometimes sent as a string or one object, so validate its shape |
| Compound writes can apply only partly while the response says success — verify the state, do not trust the status alone | Verified Tool Calls Under Non-Atomic Failures (arXiv 2608.02645) | one study |
| Instructions written for the product's workflow cut cost about 20%; results stay in the window | "Better tools made Copilot code review worse" (GitHub, 2026-07) | one product, unspecified control |
