# MCP Guardrail — Business Intent

> ID prefix: GR

## 1. Purpose / Why

What reaches quvi-data's data and leaves through its tools comes in by several doors: an outside agent's tool calls on an
MCP surface, and what a person types in free text. The Guardrail is one policy over all of them: **every input a person
sends into quvi-data and every tool call on an MCP surface, arguments and results**, meet the same layers in the same
modes. The door a call came in by does not change the policy it meets. A filter on one door only is a filter the others walk around. A bank's review
asks the same two things of this layer: personal data in the input is detected and filtered, and what a prompt may contain
is limited.

The Guardrail is a first filter for exactly that, and it is deliberately not more: the deterministic gates (read-only SQL
check, Access Rules, Tool Policy) stay where they are and do not depend on a classifier. The filter's patterns are
probabilistic where they read language, and in Korean in particular they have false positives, so the Guardrail is first
watched (Monitor) and only then enforced (Enforce).

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| Monitor | Rules detect and leave an Event; the call and the result pass unchanged. The default. |
| Enforce | Rules also act: Block refuses, Mask hides the caught span. |

### Actions

| Action | Meaning |
|---|---|
| inspect | Run the enabled rules of one direction over the string values of an argument set or a result. |
| block | Refuse the call, or hold back the result, and tell the caller which rule caught it. |
| mask | Replace each caught span with a marker `[masked:KIND]` (input size truncates at the limit). |
| flag | Let it pass and leave only an Event. |
| reject | Refuse a request with an explicit reason, writing nothing. |
| record | Append one Event for one rule on one call. |
| preview | Cut the short, already-masked piece of text an Event keeps. |

### Other terms

- **Guardrail**: the whole feature of MCP Gateway: policies, a test of a sentence, and Events.
- **Direction**: **Inbound** is what a caller sends as tool arguments, and what a person sends into quvi-data;
  **Outbound** is what the tool returns as its result.
- **Person input**: what a person sends into quvi-data as free text for others and agents to read — the free answer to a
  Question. A rule sees it as the Inbound tool `UserInput` with the one field `text`.
- **Surface**: where an inspected call came from, as an Event names it and as a rule may name it in `<surface>:<tool>`: an
  MCP surface's server name (`quvi`, `quvi-data`) or, for a person input, the node name it is read by (`quviBot`).
  A bare tool name matches the tool from every surface.
- **Rule**: a direction, a detector, an action, the tools and fields it applies to, and the detector's own setting. It has
  an id, chosen once.
- **Detector**: built-in pattern readers: personal data (resident registration number, phone, card with a checksum),
  input size, hidden or encoded content (zero-width and bidirectional controls, HTML comments, long encoded runs),
  operator deny patterns (regular expressions), call rate per person, SQL statement (the whole input reads as a complete
  SQL statement). No detector judges prompt injection. A stored rule may still carry the detector value `PREFILL_JUDGE`;
  nothing acts on it, so such a rule catches nothing and leaves no Event.
- **Label**: the name of a deny rule's kind. A match is masked as `[masked:label]` and shown under that name in test results;
  without one it is `DENY`. One rule per kind (account number, business number) keeps them apart.
- **Event**: one rule catching something on one call. It keeps who, which tool, which rule, whether the action took effect,
  and a masked preview. Not the call, not the result.
- **Not-checked Event**: an Event with action `SKIPPED`. It is not a detection: a pattern ran out of its time budget on an
  input, or the input ran past the scan limit, and so part of it was not looked at. It is left out of the detection counts.
- **Starter rules**: a ready-made set of Flag-only rules an operator may add all at once.
- **Layer**: where a rule and a mode live. The **deployment layer** applies to every call; a **Universe layer** applies to
  calls by the people of that Universe, on top of the deployment layer. Each layer has its own mode.

## 3. Invariants

#### GR-I1 · Monitor never changes a call or a result
- **Applies to**: every call a rule applies to, in either direction
- **Rule**: while the mode is Monitor, a rule that would block or mask only leaves an Event with the action marked as not
  taken. The arguments the tool receives and the result the caller receives are exactly what they would have been with no
  Guardrail. A deployment with no rules behaves as before the Guardrail existed.
- **Why**: probabilistic detectors have false positives, in Korean most of all. A filter that starts by refusing real
  questions is switched off by the first customer it hurts. Watching first turns the choice of what to block into a
  decision made on the deployment's own traffic.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailService#guard`
- **Tests**: `GuardrailServiceTest`
<!-- /generated -->

#### GR-I2 · An Event keeps a masked preview, never the original
- **Applies to**: every Event
- **Rule**:
  - The preview holds a short window around the caught span. Every caught span is replaced by a marker, and personal data
    that merely sits nearby is masked again.
  - A size catch keeps only the length and the limit.
  - The table has no column for the original. A Guardrail test shows the operator their own typed sentence and stores
    nothing. The agent runs the same test for the person in the conversation, with no card; the sentence is a tool
    argument, and the Audit Log line of that call masks it like a secret.
- **Why**: logs and traces are customer data. A Guardrail log holding the original would be the same problem once more, in
  a place nobody thinks to protect.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailDetectors#preview` · `GuardrailEvent`
- **Tests**: `GuardrailDetectorsTest` · `GuardrailEventStoreTest` · `GuardrailServiceTest` · `GuardrailTestSentenceStaysOutOfAuditLogTest`
<!-- /generated -->

#### GR-I3 · Both directions are inspected; the outbound default is Flag
- **Applies to**: every inspected tool call
- **Rule**: a rule applies to the arguments (Inbound) or to the result (Outbound), per rule. The starter rules put an
  Outbound hidden-content rule on Flag.
- **Why**: an instruction planted in a DB value, a column label, a file or a web page reaches the agent through a result, so looking
  only at arguments misses it. A result is the product's own data, so refusing it is a larger step than refusing an input;
  an operator chooses it, the starter set does not.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailPolicyService#starterRules` · `GuardrailService#guard`
- **Tests**: `GuardrailPolicyNormalizeTest` · `GuardrailServiceTest` · `McpServerStatelessBoundaryTest`
<!-- /generated -->

#### GR-I4 · The Guardrail does not replace a deterministic gate
- **Applies to**: every call that passes the Guardrail
- **Rule**: the read-only SQL check, Access Rules, Masking and Tool Policy judge the call after the Guardrail exactly as they
  would without it. The Guardrail shows the read-only SQL check as an always-on row and cannot turn it off. A call the
  Guardrail lets pass is not thereby safe.
- **Why**: these gates do not depend on a classifier, and a classifier that fails open must not become the way past them.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#callTool` · `McpDataToolRouter#call`
- **Tests**: `McpGuardrailLeavesTheGatesTest`
<!-- /generated -->

#### GR-I5 · Detection runs inside quvi-data with no outside call
- **Applies to**: every built-in detector
- **Rule**: detection needs no network, so it behaves the same in an air-gapped deployment. An operator's regular expression
  has a time budget on each input; one that cannot finish counts as no match for that input, but never silently: an Event with
  action `SKIPPED` names the pattern (at most one per rule per minute per instance), and a Guardrail test marks the rule. A
  pattern that does not compile, is longer than 200 characters, reads too many characters on long probe inputs, or matches
  without any character (it would catch every value) is refused when the rule is saved; an empty match from a pattern saved
  before that check counts as no match. The inspection sits in quvi-data, not in mcp-fuse, which passes
  arguments and results through by design.
- **Why**: a regular expression is run against hostile input. Without a budget one pattern could hold every call. And a
  rule an operator believes is protecting something must not quietly stop doing so on a large result.
  Outside DLP products are a customer's choice to make and are not part of this version.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailDetectors#checkPattern` · `GuardrailDetectors#scan` · `GuardrailService#recordSkipped`
- **Tests**: `GuardrailDetectorsTest` · `GuardrailPolicyNormalizeTest` · `GuardrailServiceTest`
<!-- /generated -->

#### GR-I6 · Policy edits are Resources Version entries, one per rule
- **Applies to**: adding, changing or removing a rule, and switching the mode
- **Rule**: the policy is one document per layer, kept like Tool Policy; each rule and each layer's mode are separate
  Resources Version items, so undoing one rule does not move another, in its own layer or the other.
- **Why**: "who loosened the filter on that day" is the question an audit asks. Whole-document history would answer it with a
  pile of unrelated rules.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailPolicyService#recordChanges` · `ResourcesRestorer`
- **Tests**: `GuardrailVersionTest`
<!-- /generated -->

#### GR-I7 · A call meets the deployment layer and its caller's Universe layer, each in its own mode
- **Applies to**: every inspected call and result, and the Guardrail test
- **Rule**: the deployment rules run on every call in the deployment's mode. When the caller stands in a Universe, that
  Universe's rules run as well, in that Universe's mode. A Universe layer adds checks and cannot loosen the deployment layer:
  a deployment rule in Enforce blocks even when the caller's Universe is in Monitor. A call with no caller, or a caller in no
  Universe, meets the deployment layer only. The deployment layer is written by a System Admin; a Universe layer by that
  Universe's Universe Admins (and a System Admin). The policy that existed before layers is the deployment layer. A Guardrail
  test runs the layers that the person testing would meet.
- **Why**: a Universe is an organisation, and whether to mask resident numbers or to refuse suspected injection is that
  organisation's requirement. One policy for the deployment either made one organisation live under another's rules, or let
  any Universe Admin loosen every organisation's filter. What protects shared resources (input size, call rate) and the
  floor no organisation may go below stay with the deployment owner.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailPolicyService#current` · `GuardrailScope#writable` · `GuardrailService#guard` · `GuardrailService#test`
- **Tests**: `GuardrailServiceTest` · `McpGuardrailSentenceTestTest`
<!-- /generated -->

#### GR-I8 · An operator sees the Events of their own Universe's calls
- **Applies to**: the Events list, its rule filter, the false-positive mark and the detection counts on the Policies table
- **Rule**: a System Admin sees every Event. Anyone else sees only Events of calls made by people of the Universe they stand
  in, whichever layer's rule caught them, and can mark only those. Events from before layers, and of calls with no Universe,
  are a System Admin's only. A rule id may exist in both layers; an Event names the layer of the rule that caught it, and
  the filter and the counts keep the two apart. Deleting a Universe deletes its layer but keeps its Events.
- **Why**: even a masked preview is part of another organisation's question. Events are the audit trail, so they outlive
  the policy that produced them.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailEventRepository#countsSinceIn` · `GuardrailService#events` · `GuardrailService#markFalsePositive` · `GuardrailService#overview`
- **Tests**: `GuardrailEventStoreTest`
<!-- /generated -->

#### GR-I9 · A limit nobody set follows the rule's detector
- **Applies to**: the limit of a rule being added or changed, when its detector is changed
- **Rule**: while nobody has typed a limit since the rule was opened, and the limit it opened with is empty or the default
  of the detector it had then, the limit becomes the default of the new detector: 4,000 characters for input size, 60
  calls for call rate. A limit a person set stays as it is.
- **Why**: the two limits count different things. A call-rate default kept as an input-size limit blocks, under Enforce,
  every tool argument longer than 60 characters; a limit a person chose is theirs to change.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailRule` · `McpGuardrailSettingArea#limit`
- **Tests**: `McpGuardrailRuleLimitFollowsDetectorTest`
<!-- /generated -->

#### GR-I11 · A person's input passes the Guardrail before it is kept
- **Applies to**: every person input (see Vocabulary), on every channel that takes one
- **Rule**: the input meets the same layers and modes as a tool call, with the node that reads it as its surface
  (`quviBot`). It is inspected before it is recorded. An Enforce Block
  refuses it: nothing is recorded, the person reads which rule and detector caught it but not the caught text, and the
  Audit Log keeps a blocked `tool.UserInput` line. An Enforce Mask records the masked text.
- **Why**: a person's own words are the first place personal data comes from. Inspecting only what agents pass between
  them would let the same sentence through when it is typed instead of sent by an outside agent.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailService#inspectInput` · `IssueController#answer`
- **Tests**: `QuestionAnswerPassesTheGuardrailTest`
<!-- /generated -->

#### GR-I12 · A person's input that is wholly a SQL statement can be caught, and only that
- **Applies to**: a rule with the SQL statement detector
- **Rule**: the rule catches a string only when, trimmed of surrounding whitespace, all of it reads as complete SQL
  statements (a query or a write, one or several) in at least one of the dialects the detector tries; the whole trimmed
  range is one finding. A clause fragment, a single word, or a sentence that mixes words with SQL does not read that way
  and is not caught. A rule is saved only when it names the person-input tool (`UserInput`) and nothing broader, is Inbound, and does not Mask; it is not among the starter rules.
- **Why**: a person typing a SQL statement into the question box is a policy question, not a security boundary: the same
  statement meets the read-only SQL check, Access Rules, Masking and grants (GR-I4), and a word added in front passes this
  detector. Left on every tool it would also refuse the SQL an agent itself writes for `ExecuteSql`. Masking the whole input
  leaves nothing to read. English input such as `select top 5 customers from sales` reads as T-SQL and is caught, so a
  rule starts in Monitor.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailDetectors#scan` · `GuardrailPolicyService#normalize`
- **Tests**: `GuardrailDetectorsTest` · `GuardrailPolicyNormalizeTest`
<!-- /generated -->

## 4. Contracts

#### GR-C1 · A refusal reads as a tool result and leaves an Audit Log line
- **Applies to**: a call or result that an Enforce-mode Block rule caught
- **Rule**: the caller gets an error result naming the rule id and detector but none of the caught text. The conversation
  goes on. A refused call (Inbound) is recorded in the Audit Log as a blocked `tool.<name>` line, since the tool did not
  run and has no line of its own. A held-back result (Outbound) is not: the tool already ran and its own line stands, and
  the Event records the hold. The error result then says the call already ran, so the caller does not repeat it.
- **Why**: an agent can fix its input only if it is told which rule fired; echoing the match would copy the personal data
  into the agent's context. A held-back result read as a failed call is retried, and a write tool then acts twice.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardrailService#refusal`
- **Tests**: `GuardrailServiceTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions (false-positive guard)

- **Call rate is counted in memory, per instance.** A deployment with several instances counts per instance. It is a brake,
  not a quota.
- **Rate rules are Inbound only and cannot Mask**, and the Guardrail test does not run them: they depend on history, not on
  the sentence.
- **An Outbound size rule cannot Mask**; it Blocks or Flags. A result is structured data that its client parses, and cutting
  it at a limit leaves it unreadable. An older Resources Version entry that holds one restores as Flag. One that reaches a
  result anyway (saved before Mask was refused) cuts nothing, in any value, and leaves only an Event.
- **A Question keeps the answer the Guardrail let through.** A free answer to a Question is kept as the Guardrail let
  it through, since anyone who reads the Issue sees it.
- **An Eval Run's question is not person input.** It is a registered question, and inspecting it would change a
  regression run by a policy edit.
- **A detector reads the first 200,000 characters of each string value.** A large result can hold more; the input-size rule
  alone sees the full length. Scanning every character of a result of thousands of rows would cost more than the filter is
  worth. A value that runs past the limit leaves a Not-checked Event (at most one per rule per minute per instance), so the
  unread tail is never silent. It does not Block: the tail is unread, not caught.
- **The save-time check is a heuristic.** It runs the pattern over four 3,000-character probes, each allowed one million
  character reads. It counts reads, not time: a time budget would refuse ordinary patterns on a busy server. A linear
  pattern reads a few times the probe's length; nested repetition or a leading or trailing `.*` reads about its square.
  A pattern that passes can still run out of its time budget on another input, and a slow but sound pattern (a leading or
  trailing `.*`, for one) can be refused. The Not-checked Event is the net under it.
- **A pattern that did not finish does not Block.** The rule fails open for that input; the Event is how an operator learns
  it did. Failing closed would let one bad pattern refuse every call.
- **Only the first rule match on a call leaves the preview**; one rule leaves one Event per call even if several values
  match.

## 6. Out of scope

- Prompt injection. No detector judges it: a phrase list is no check, a classifier model would put a model call on
  every tool call and its Korean accuracy has to be measured on real samples before it can Block, and an outside
  agent's model is its owner's to guard.
- An external DLP provider, with fail-closed or fail-open on a failed connection — whether a customer wants it and which
  product it is are not known yet (daquv-core/quvi#2830).
- A draft and publish step for the policy. Every rule and mode change is already its own Resources Version item and can be
  undone one at a time, and Monitor is the place to try a rule before it acts.
- Sharing Events with Anomaly Watch. The Guardrail reads what one call carries; Anomaly Watch reads the pattern of a
  person's queries over time. A refusal already leaves an Audit Log line.
- What a customer's requirement requires of detection, masking or refusal is a sales question, not decided here.
