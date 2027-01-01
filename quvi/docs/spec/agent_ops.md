# AgentOps Agent — Business Intent

> ID prefix: AOP
> Related: `ui_ux.md` (UX-I20 · UX-I6 · UX-C3 — the screen is a subset of the tools; a card is the person acting) ·
>   `sl_version.md` (SV-I27 · SV-I28 — the Branch an edit lands on, the person's merge) ·
>   `agent_custom_context.md` (ACC-I14 · ACC-I18 · ACC-I26 — what holds a change where quring has no Branch) ·
>   `quring_identity.md` (PID-I4 · PID-I34) · `quring_trigger.md` (PTG-I2 · PTG-I3) ·
>   `mcp_server_forward.md` (MSF-I10 · MSF-C8 · MSF-C16) · `orchestrator_adapter.md` (AGH-I35) ·
>   `suggestion.md` (SG-A10) · `survey.md` · `audit_log.md` (AU-I5) ·
>   ADR [`0106`](../adr/0106-no-autonomous-loop-tacit-knowledge-outside-workspace.md) ·
>   ADR [`7tnv2r`](../adr/7tnv2r-what-a-person-puts-in-is-knowledge-not-labour.md) ·
>   ADR [`2nftij`](../adr/2nftij-the-screen-is-a-subset-of-the-tools-and-the-agent-that-carried-them-is-not-named.md)

## 1. Purpose / Why

quring's agent looks after the agents a Universe runs. What the query agent reads (the Semantic Layer, context, prompts
and tool definitions), what grades it (Eval) and what shows what it did (traces, logs, recorded turns) are all in the
agent's reach through the operator tools. **The AgentOps Agent is the role quring's agent holds when it does that
work.** It is not a second agent: it has no identity, settings, screen or schedule of its own, and any agent that reaches
the same tools through the data door holds the role on the same terms. The work is QUVI's own agents; it makes no claim
over other agents a customer runs.

The work has four steps — observe, evaluate, change, decide. The agent takes the first three by itself and a person takes
the last. That split is the point. What the data or a record can settle is cheap for an agent and dear for a person
clicking through screens; what only people know (what a term means in-house, whether an answer is right by the
organization's standard) an agent cannot have, so a person's part is knowledge and judgment, not labour.

The value and the risk are one property: an agent that can change other agents can, if it is wrong or taken over,
change everything they do. So no principle here rests on the agent's obedience. Each is held where the write lands —
in the data server, in an approval path, in the person's own authority — so that the worst the agent can do is a change
nobody confirms. A security reviewer's first question about an agent that operates agents is "what if it is breached";
the answer is these cards.

Each principle has an owner spec that carries its detail. This spec states the whole quring must satisfy when it is
built, and which spec owns each part, so that a rule moved or reworded in one place cannot silently drop a principle.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| held | A change stored where no answer of the deployment reads it: on a Branch, in a PENDING Approval Request, or as a Suggestion. |
| in force | A change the deployment's answers read: merged into main, approved, or a person's own item read in that person's turns. |
| declined | A held change a person refused or closed. It never becomes in force. |

### Actions

| Action | Meaning |
|---|---|
| observe | Read what the agents did and how they stand — traces, logs, recorded turns, Eval results, definitions, settings. Writes nothing. |
| evaluate | Measure a definition or an answer against a standard — run an Eval, compare results, measure the Semantic Layer against the database's values. Changes no definition. |
| change | Write a definition, context, prompt, tool definition or setting, into a place that holds it (AOP-I3). |
| raise | Put a held change or a card in front of a person to decide. |
| decide | A person puts a held change in force or declines it, as themselves. |
| ask | Put to a person a question only they can answer, in the conversation or as a Question. |
| act | Take any step through a tool. |
| record | Write an Audit Log line for a step. |

## 3. Invariants

#### AOP-I1 · The agent takes observe, evaluate and change; a person takes decide
- **Applies to**: the operating work on a Universe's agents, on every channel and for every agent that calls the operator tools
- **Rule**:
  - observe, evaluate and change are the agent's, through the operator tools. Each has a tool path: whatever a screen shows of an agent's work (a turn's trace, a log, an Eval result, a diff) the agent reads too, and no step of the work is kept on a screen alone (UX-I20, AGH-I35).
  - decide is a person's, and no mode, schedule or better model gives it to the agent (AOP-I4).
  - what the agent cannot settle it asks (AOP-I2); what it can finish nothing of, it leaves as a Question, an Issue comment or a Suggestion for a person to take up later.
- **See**: UX-I20 · AGH-I35 · AOP-I2 · AOP-I4
- **Why**: the person's part in operating is the judgment and the facts only they hold. The reading behind them — a trace, a diff, a measurement — is what an agent does better and a screen can only dump, so a step kept on a screen alone is one the agent cannot help with.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditSettingAreasHandler` · `ReadSettingAreasHandler` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `WriteEndpointParityTest`
<!-- /generated -->

#### AOP-I2 · A person puts in knowledge and judgment, not labour
- **Applies to**: every surface and every skill that asks a person something while operating agents
- **Rule**:
  - what the data, the workspace or a record can settle — measuring, comparing, drafting, finding what to ask — is the agent's.
  - what only people know, and whether an answer is right by the organization's standard, is a person's. The agent asks, with the evidence beside the options, so that the answer is a pick.
  - progress is measured on the person's side: fewer questions, each sharper and cheaper to answer.
  - the person the work is designed for is the customer's own staff who know the business, not an engineer the vendor sends. A surface that only someone who knows the product's internals can work falls short.
  - a proposal is tested by one question: does it remove a fact or a judgment only a person has, or work the agent can do from what it can read? The first fails; the second is the direction.
- **See**: AOP-I4 · SUR-I9 · SG-A10
- **Why**: the judgment material is the organization's tacit knowledge, outside the workspace, so a loop with no person in it has no judge and runs without progress (ADR 0106). That argument is about information, not effort: it does not say a person must do more than supply the facts and judge, so reducing a person's labour is improvement (ADR 7tnv2r).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AOP-I3 · A change is held until a person decides it, wherever it lands
- **Applies to**: every change the agent makes to what a deployment's agents read — definitions, context, prompts, tool definitions, settings and the standards it is graded by — its own context included
- **Evaluation**: first matching row, top to bottom; the condition is where the change lands

| # | Condition | change | decide |
|---|---|---|---|
| 1 | a Universe's Semantic Layer, prompts, tool definitions, response formats or universe-owned context | only on a Branch the agent opened; never on main, and a call with no Branch is refused (SV-I27) | a person merges the Pull Request; closing it is theirs too (SV-I28) |
| 2 | an organization-owned or Group-owned item of quring's context | a PENDING Approval Request that loads into no turn (ACC-I26); for a holder of `quring.shared-context.maintain` nothing is written: the agent raises a confirmation card (ACC-C19) | a person who may decide it approves, or that holder confirms the card; either over an item that moved since is refused (ACC-I30, ACC-C19) |
| 3 | a setting, a permission or a fence of a screen's area | nothing is written: the agent raises a confirmation card (UX-C3) | the person confirms, with their own roles (UX-I20) |
| 4 | an Eval Case, the standard the agent is graded by | a Suggestion; the agent never writes one (SG-A10) | a person applies it |
| 5 | a person-owned item | nothing is written: the agent raises a confirmation card (ACC-C19); a commit of the person's set is taken just before the write (ACC-I18) | the owner confirms; the item is read only in the owner's turns (ACC-I27), and a commit restores it |
| 6 | otherwise | none: a kind of change with no row above is not offered to the agent | — |

- **Also**: the agent's own context — the memory and skills it loads — is a change like any other, so it lands by row 1, 2 or 5 according to its owner and reaches everyone only by the same review as any other curation.
- **See**: AOP-I4 · AOP-I5 · SV-I13 · ACC-I14
- **Why**: a change to what answers read affects every person of the deployment the moment it is in force, and an agent's own judgment that it is right is not a judge (ADR 0106). Holding the change makes the worst case of a wrong or taken-over agent a declined request, not a changed deployment. Even a person's own item waits for a press, because it loads into that person's questions with no merge and an instruction hidden in what the agent read could otherwise rewrite it (ACC-C4); row 4 keeps the agent from writing the yardstick it is graded by.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#openForOperator` · `ComponentFactory#forActor` · `EditContextHandler` · `EvalCaseVersionService#requireWritableCase` · `ToolDispatcher#executeTool` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextChanges.java`
- **Tests**: `EvalCaseChangeIsSuggestedNotWrittenTest` · `MainIsProtectedUntilTheAgentOpensABranchTest`
<!-- /generated -->

#### AOP-I4 · A decision is a person's act, run as that person, and no mode lifts it
- **Applies to**: approving, declining, merging or closing a held change, applying a Suggestion, answering a Question, and every other act a person is responsible for (UX-I6 row 1)
- **Rule**:
  - the agent prepares the act from the reading it does better — the diff, the blockers, the evidence — and raises it. Only the person's confirmation runs it, on the screen's own path with the confirming person's roles, so who may act and what blocks it are judged as on the screen.
  - there is no auto-approval, no bulk approval and no "proceed without confirming" for a decision; a person who asked for a request is not the person who decides it where the screen requires a second.
  - where a channel cannot put the question to a person, nothing is written and the result says why (MSF-C8 row 1).
- **See**: UX-I6 · UX-I20 · SV-I28 · MSF-C8 · MSF-C16
- **Why**: a permanent refusal concerns who judges, not ability, so a better model never lifts it. A card is the person acting, not the agent; an approval the agent gave would fill the second person with no person (SV-I13). What 0106 guards against — auto-approval, bulk approval, proceeding unasked — removes the facts and the judge, not the labour.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchCardHandler` · `ConfirmCardApplyService` · `McpServerToolService`
- **Tests**: `McpPersonDecisionTest`
<!-- /generated -->

#### AOP-I5 · The agent never widens its own reach
- **Applies to**: the agent's own wiring, the tools attached to it, permission settings and the fences it works inside
- **Rule**: these change only by a confirmation card a person confirms, never by the agent's own write. The standard prompts and tool definitions are the product's, not the agent's to edit. A tool the agent lacks and needs for raising a card is attached by a card, so the way back to a missing tool is never closed.
- **See**: UX-C3 · UX-A7 · CTX-I9 · ACC-C4
- **Why**: a conversation that could widen its own reach would make every other principle here optional. The person confirming the card holds the same roles as the person on the screen and sees what changes before it runs, so the card guards what the screen did (ADR pcz014).

<!-- generated: spec-links — do not edit -->
- **Code**: `EditContextHandler` · `EditSettingAreasHandler` · `SeedOwnership`
- **Tests**: none
<!-- /generated -->

#### AOP-I6 · The agent acts as a person, and the authority is checked when the step happens
- **Applies to**: every step the agent takes, a Conversation Trigger's fire included
- **Rule**:
  - a step runs under the authority of the person whose turn it is — the person who typed, or the owner of the trigger that fired. The agent holds no authority of its own and no standing operating privilege: an account that stops being usable, or a role lost, stops the next step, not the next save (PID-I4, PTG-I3).
  - no token names the agent as an acting party apart from the person (PID-I34); the agent's reach is never wider than the person's, because a tool or a card is offered only to a person who holds the role the screen gives that operation (UX-C3).
  - there is no run without a person's turn: an event opens the owner's ordinary conversation and runs as if the owner typed it, and a write that needs confirmation waits for them (PTG-I2).
- **See**: PID-I4 · PID-I34 · PTG-I2 · PTG-I3 · UX-C3
- **Why**: an agent with authority of its own is a second identity to secure, audit and revoke, and one that outlives the person who started it. Acting as the person means every existing control — roles, Access Rules, Masking, approval — already applies, and revoking the person revokes the agent.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AccessTokens.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/PersonRunChecks.java`
- **Tests**: none
<!-- /generated -->

#### AOP-I7 · The record names the person and says the agent's hand did it
- **Applies to**: every step the agent takes that an Audit Log line or a timeline line records
- **Rule**: the Actor is the person the agent worked for, never an identity of the agent's own, and the line says the step came through the agent (the channel of an Audit Log line; "via the agent" on an Issue's timeline). A refused step is recorded as well.
- **See**: AU-I5 · PID-I34 · ACC-I29
- **Why**: after an answer goes wrong the first questions are who changed it and whether a person or an agent did. A person and an agent are different subjects, and a record that cannot tell them apart makes the agent's changes unreviewable.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseScope#actor`
- **Tests**: none
<!-- /generated -->

#### AOP-I8 · Each principle is held where the write lands, not in the agent's instructions
- **Applies to**: every rule of AOP-I1 to AOP-I7
- **Rule**: the data server, the approval path or the identity issuer enforces the rule on the call, whichever agent made it and whatever its prompt says. A rule that exists only as an instruction to the model is not a principle of this spec. A kind of change or step added later gets the enforcement before it is offered to the agent.
- **See**: MSF-I10 · AGH-I35
- **Why**: the model that is told "write only on your Branch" can be wrong or manipulated; the server that rejects a write with no Branch cannot. The door serves the same rules to quring's agent and to an outside agent alike (MSF-I10), which is why the role is the same for both.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#openForOperator` · `McpServerToolService` · `ToolDispatcher#executeTool`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### AOP-C1 · quring's agent meets every principle through the one data door, as the person's grant
- **When**: quring's agent operates a Universe's agents
- **Rule**: it reaches a Universe's definitions only through the data surface's one door, with the person's own grant, as any outside agent does, and holds no operating authority of its own. What quring itself holds — the organization's and a Group's context, a person's own items — is held by the same principles with an Approval Request in place of a Branch (AOP-I3 rows 2 and 5).
- **See**: MSF-I10 · PID-I34 · AGH-I35 · ACC-I25
- **Why**: quring is a solution delivered to customers, not one company's agent. If its agent had a path to a Universe that the data server's door does not, the Branch and the merge would bind everyone else and not it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerToolService` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AccessTokens.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### AOP-A1 · A person's own item is decided by its owner alone; an organization's goes through an Approval Request
- **Applies to**: AOP-I3 rows 2 and 5
- **Rule**: a change to a person's own memory or skills is in force when its owner confirms the card, with a commit to return to; a change to an organization's is in force only when a person who may decide it approves the request, or a holder of `quring.shared-context.maintain` confirms the card (ACC-C19).
- **Why**: the first reaches no one but its owner, so the owner is the whole review; the second loads into every person's turns the moment it is stored, so a second look is the review. The difference is who reads the change, not how trusted the agent is.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditContextHandler` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextChanges.java`
- **Tests**: none
<!-- /generated -->

#### AOP-A2 · A few operations stay on a screen and are not tools
- **Applies to**: the operations UX-I20 lists as kept on a screen — Semantic Layer file import and export, and the inquiry purpose settings
- **Rule**: they weaken nothing in AOP-I1: each moves a file the person already holds or customizes what the chat screen asks, and none changes what a deployment's agents read without a person's act.
- **See**: UX-I20
- **Why**: as tools they would add a name the agent never has to choose.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- The Branch lifecycle, edit ops, validation and merge gates (`sl_version.md`), and how a card is built and confirmed (`ui_ux.md`, `mcp_server_forward.md`).
- How Survey measures and asks, how Prospector reads finished turns, and how an Eval grades (`survey.md`, `suggestion.md`, `eval_infrastructure.md`, `sql_eval.md`); this spec fixes only who takes which step.
- The Conversation Trigger's events, ownership and fire records (`quring_trigger.md`), and quring's tokens and grants (`quring_identity.md`).
- Operating agents other than QUVI's own, and any security architecture for moving data across network boundaries; neither is a claim of this domain.
- Tool naming, count and description (the `/tool-authoring` skill).
