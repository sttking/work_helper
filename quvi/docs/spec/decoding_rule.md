# Decoding Rule — Business Intent

> ID prefix: DR
> Related: `column_profile.md` (where VALUE_PENALTY takes its values) · `code_mapping.md` (the post-generation
>   conversion this domain does not replace) · `agent.md` (node config) · `llm_provider.md` (the model server seam) ·
>   `sl_version.md` (the Version axis).

## 1. Purpose / Why

A self-hosted model writes SQL token by token, and nothing stops it from writing a literal the column never holds: a
code that does not exist, a name spelled the way the user said it instead of the way the DB stores it. The DB does not
complain; it returns zero rows, and the agent reports "no data" as if that were the answer. quvi-data knows two things the
model server does not: **where in the agent's output a value is being written** (the SQL structure) and **what that
column can hold** (Column Profile). A Decoding Rule hands both to the model server so that, while the model writes,
the probability of a token is changed at the positions quvi-data recognizes and nowhere else. This needs the token choice
itself, so it applies only to models quvi-data serves through a model server that takes a decoding processor; a hosted
model's API exposes no such hook.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| enabled / disabled | Whether a rule is sent. A disabled rule stays on the Version and does nothing. |
| eligible | The call can carry rules: the node's model is served by a model server with the decoding processor, and quvi-data knows that model's tool-call format (DR-I3). |
| complete | A Column Profile that holds every distinct value of its column (CP-I4). |

### Actions

| Action | Meaning |
|---|---|
| send | Attach the call's rules to the LLM request, with the values and the user's words they need. |
| probe | Send the model server one tiny request that asks the decoding processor to answer with its marker. |
| record | Remember a probe's answer for the model server and model. |
| skip | Send the call without rules. The call itself always goes out. |
| leave out | Drop one rule from what is sent while sending the others. |
| penalize | Add `log ε` to the score of every token that would leave the allowed values at a site, once per literal. |
| mask | Make every such token impossible. |
| measure | Record at a site what the model would have done, changing nothing. |
| exempt | Treat a word span from the user's own messages as allowed at a site. |
| resolve | Find, on a Version, the active semantic column that maps a rule's physical column — the name the SQL may use for it. |
| write | Store a rule on a Version. |
| reject | Refuse an edit with an explicit error, writing nothing. |

### Other terms

- **Decoding Rule**: a rule that changes how the model chooses tokens at one kind of position in the agent's output,
  for one node. It has a **kind** (what it does), a **site** (where), a **target** (one physical column of one physical table, or `*` for every
  column of that site) and kind-specific **params**. A target says where the rule's values come from; the rule acts at
  every site of the target's names (DR-A5).
- **names** (of a rule with a target): the target's physical column name and the name of the active semantic column that
  maps it, each without its table; one name when the two differ only in case. The decoding processor knows the column
  at a site by name alone.
- **site**: a position in the agent's output that quvi-data recognizes while the model writes it. `VALUE` is a literal
  compared with a column (`col = 'x'`, `col <> 'x'`, `col IN ('x', 'y')`, including inside `CASE WHEN`; for a name
  sent as a number also the unquoted `col = 5`, `col IN (1, 2)`, DR-I4), inside the SQL argument of the SQL-running
  tool call, after the reasoning. `ANSWER_TEXT` is the text the model writes for the user: output that is neither
  reasoning nor a tool call. `TEMPLATE` is the expression inside a hole of the `template` argument of `MakeDataResponse`
  (its conversion and format spec, and the text around the holes, are not). Other sites (`IDENTIFIER`, the whole `SQL` argument, `REASONING`, the choice of
  `TOOL`) are names reserved for kinds that need them.
- **kind**: `VALUE_PENALTY` lowers the probability of a literal leaving the target column's values. `CHARSET_PENALTY`
  lowers the probability of a token that would write a character of a blocked character set. `TEMPLATE_GRAMMAR` lowers
  the probability of a token that would write, inside a hole, what the hole grammar does not read. Other kinds
  (`SAMPLING`, `FORCE`, `RESAMPLE`, `BEST_OF_N`) are names reserved for later.
- **character set**: a named set of characters from the product's vocabulary: `HAN` (every Han character),
  `TRADITIONAL` (Han characters that have a distinct simplified form), `SIMPLIFIED` (Han characters that are the
  simplified form of a distinct traditional one), `SHINJITAI` (the Japanese simplified forms of Han characters that
  differ from their traditional form), `HIRAGANA`, `KATAKANA`, `CYRILLIC`. A Han character that reads the same in both
  traditional and simplified writing belongs to neither `TRADITIONAL` nor `SIMPLIFIED`.
- **context character**: a character of a blocked character set that occurs in the words of the user or in a tool
  result the call carries. It is exempt at an `ANSWER_TEXT` site.
- **strength**: the VALUE_PENALTY param, a number from 0 to 10. 0 measures; strength `s` below 10 penalizes with
  `ε = 10^-s`; 10 masks.
- **decoding processor**: the component on the model server that reads the rules sent with a request and applies them
  while the model writes. It is outside quvi-data; the request is its only input.
- **question span**: a word span of the turn's question, of the user's answer to a clarifying question, or of words the
  user adds to the running turn.

## 3. Invariants

#### DR-I1 · Decoding Rules live on the Version axis
- **Applies to**: every Decoding Rule and its params
- **Rule**: a rule belongs to one (Universe, Version) and is unique by (node, kind, site, target). Active main is never
  edited directly; a rule is written only on a writable branch and reaches main through an approved Pull Request
  (SV-I13). Fork copies rules, merge applies a per-rule diff, revert restores that point's rules.
- **Why**: strength is the experiment's knob. On the Version axis, two branches that differ only in strength are
  compared by Eval like any other Semantic Layer change, and what main runs has an approver.

<!-- generated: spec-links — do not edit -->
- **Code**: `DecodingRuleVersionService#applyDiff` · `DecodingRuleVersionService#deleteByScope` · `DecodingRuleVersionService#forkToScope`
- **Tests**: `DecodingRuleVersionAxisTest`
<!-- /generated -->

#### DR-I2 · A rule acts only at the sites quvi-data recognizes, never elsewhere
- **When**: the model writes a token while rules are in force
- **Evaluation**: first matching row, top to bottom

| # | Condition | penalize |
|---|---|---|
| 1 | the model is still reasoning | no |
| 2 | the output is not inside the SQL argument of the SQL-running tool call | no |
| 3 | the position is not a site of a rule that was sent | no |
| 4 | the literal already left the allowed values earlier in this literal | no |
| 5 | the token keeps the literal inside the allowed values **or** inside a question span | no |
| 6 | otherwise | yes, or mask or measure by the rule's strength (DR-I5) |

- **Why**: the model's reasoning, other tools' arguments and SQL around the values are where it must stay free. A
  literal that already left is penalized once, not on every following token, so a strong rule does not turn one
  departure into garbage.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DR-I3 · Rules are sent only to a call that can carry them
- **When**: a node makes an LLM call
- **Evaluation**: first matching row, top to bottom

| # | Condition | send |
|---|---|---|
| 1 | the call does not write what the rule acts on: for `VALUE_PENALTY` a call that is offered no SQL-running tool, for `TEMPLATE_GRAMMAR` one that is offered no `MakeDataResponse`, for `CHARSET_PENALTY` and `TEMPLATE_GRAMMAR` a call a subagent makes | no: leave out that kind |
| 2 | the call is not eligible: the provider is not `vllm`, **or** the model's tool-call format is unknown, **or** the model server is not known to run the decoding processor (DR-I9), **or** the processor is older than the one that first reads the model's tool-call format | no: skip |
| 3 | nothing is handed out for the call (DR-C3) | no: skip |
| 4 | the processor is older than the one that first reads the kind, **or** the kind is `CHARSET_PENALTY` and it is not known whether the call's output starts inside the reasoning | no: leave out that kind |
| 5 | the kind is `TEMPLATE_GRAMMAR`, a `VALUE_PENALTY` rule is sent in the same call, and the processor reads one tool argument per request | no: leave out that kind |
| 6 | otherwise | yes |

- **Also**:
  - a call that writes SQL is one offered the SQL-running tool, whichever agent makes it: the person's own turn or a
    subagent it hands a question to. A subagent's text goes back to the agent, not to the user, so the two rules about
    the answer stay out of it.
  - the turn's record names the kinds that were sent in the turn and, for each kind no call carried, why.
- **Why**: a rule sent with the wrong tool-call format never finds the SQL, so it does nothing while looking switched
  on. Skipping keeps "sent" meaning "can act". The `vllm` label does not prove a vLLM backend (LLM-A7), and a gateway
  attached under it can refuse the whole request over an unknown field (LLM-I10), so presence is proven, not assumed;
  one build goes to every deployment, so nothing is sent until it is. A processor that reads one tool argument per
  request takes the template rule's and silently drops the value rules, so with such a processor the older kind wins and
  the other is recorded as left out rather than both looking sent.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/llm/DecodingRuleXargs.java`
- **Tests**: none
<!-- /generated -->

#### DR-I4 · VALUE_PENALTY takes its values from a complete Column Profile only
- **When**: building what is sent for a VALUE_PENALTY rule
- **Evaluation**: first matching row, top to bottom, per target column

| # | Condition | send |
|---|---|---|
| 1 | no active semantic column on this Version maps the target | no: leave out |
| 2 | the rule has no strength of its own **and** no enabled `*` rule gives one | no: leave out |
| 3 | that column has no collected Column Profile | no: leave out |
| 4 | its Column Profile is not complete | no: leave out |
| 5 | one of its names is also a name of an active semantic column of another physical column on this Version **and** no rule that rows 1 to 5 do not leave out targets that column | no: leave out |
| 6 | the values already sent in this request plus its group's would pass the request's value cap | no: leave out, with its group and every group after it in semantic-name order |
| 7 | otherwise | yes, with its group (below) |

- **Also**:
  - row 5 is judged again after each rule it leaves out, until none more goes: a rule left out can leave another
    column of its names without a rule.
  - what is sent is one entry per name. Rules that share a name form a **group** (joined through any name they share).
    Each name of a group carries the union of the profile values of the group's rules that send it, at the lowest of
    their strengths. A group is sent whole or left out whole (row 6); groups are taken in the order of their first
    semantic name.
  - a name is sent as a number when any rule of its group that sends it targets a column whose semantic column `type`
    is numeric (`integer` or `number`, or a DB type that maps to one), and as a string otherwise. A number name's
    values are allowed unquoted and quoted (`10001`, `'10001'`); a string name's only quoted.
  - the cap is 20,000 values per request, counted per name sent (semantic and physical, one when the two differ only in
    case). A `*` rule names no column of its own; it gives the strength for every column that has a rule with a target.
    The SQL may name the column by its semantic or its physical name, so both names are sent, without the table: the
    decoding processor sees only the column name at a comparison, so the rule acts at a comparison with any column of
    those names, whatever its table (DR-A5).
- **Why**: a penalty over a partial list pushes the model off values that exist, and a name's list is partial unless
  every active column of that name has given its values. Same-named columns of different tables can hold different
  code systems (`1` in one table, `00001` in another for the same thing), so the target's values alone would push the
  model off codes that exist in the other table (row 5). The union keeps every known value allowed; the lowest strength
  is the one no author of the group objects to. Leaving a rule out costs only the help it would have given. The cap
  (row 6) keeps the rules every SQL_AGENT call carries from growing without bound; groups are taken in semantic-name
  order, so the ones that lose are the last by name, not the least useful. A group is not split at the cap, because
  half a group sends a partial list under its shared name. The agent writes a numeric column's literal unquoted, and
  under a string name that is no site: the rule looks sent and does nothing, at strength 0 not even measuring. One
  numeric column makes its name a number because a number name still allows every value quoted, so the name's string
  columns lose no site.

<!-- generated: spec-links — do not edit -->
- **Code**: `DecodingRulePayloadSource#select` · `TypeMapper#isNumeric`
- **Tests**: `DecodingRulePayloadSourceTest`
<!-- /generated -->

#### DR-I5 · Strength decides how hard a departure is pushed
- **Applies to**: a VALUE_PENALTY site where row 6 of DR-I2 holds
- **Evaluation**: first matching row, top to bottom

| # | Condition | penalize |
|---|---|---|
| 1 | strength is 0 | no: measure |
| 2 | strength is 10 | no: mask |
| 3 | otherwise | yes, with `ε = 10^-strength` |

- **Also**: the strength of the rule whose target is that column wins over the `*` rule's.
- **Why**: one number from "watch only" to "never" lets an operator raise pressure step by step and compare the steps,
  as with temperature, instead of choosing between doing nothing and a hard constraint.

<!-- generated: spec-links — do not edit -->
- **Code**: `DecodingRulePayloadSource#select`
- **Tests**: `DecodingRulePayloadSourceTest`
<!-- /generated -->

#### DR-I6 · The user's own words are exempt at every strength
- **Applies to**: every site, mask included
- **Rule**: exempt every question span of the turn's question and of the user's answers to clarifying questions in
  that turn. Words quoted in the question are exempt whatever their length. Words the user adds to the running turn
  are exempt from the first call after they join, and stay exempt for the rest of the turn, also after the conversation
  is summarized to fit the context. A call a subagent makes exempts the same words; the task text the model wrote for the
  subagent is not the user's and exempts nothing.
- **Why**: a value the user named that the column lacks must reach the SQL as named, so that the answer can say "that
  value does not exist" instead of silently swapping it for a near one. Added words often correct the value the
  question named, so the same holds for them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/llm/DecodingRuleXargs.java`
- **Tests**: none
<!-- /generated -->

#### DR-I7 · A rule never stops the call
- **When**: building or applying rules fails
- **Rule**: skip and send the call; the failure is logged without values.
- **Why**: the rule is an aid to the answer, not a gate on it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/llm/DecodingRuleXargs.java`
- **Tests**: `McpDecodingRulesTest`
<!-- /generated -->

#### DR-I8 · What leaves quvi-data and what is logged carries no values
- **Applies to**: logs on both sides and the request identifier sent with rules
- **Rule**: logs carry counts, site outcomes and probability masses, never a value, a question span or SQL text. The
  request is identified to the model server by a digest of the workflow, not by its identifier.
- **Why**: values are customer data, and the text log is neither encrypted nor masked (DM-I6).

<!-- generated: spec-links — do not edit -->
- **Code**: `DecodingRulePayloadSource#select`
- **Tests**: none
<!-- /generated -->

#### DR-I10 · A Decoding Rule is a declaration from a vocabulary the product defines
- **Applies to**: every rule, its site, its kind and its params
- **Rule**: each kind says which sites it takes and which params it reads, and the product owns that list. A rule
  whose site, kind or param is outside it is refused when saved and never stored. Adding a kind or a site to the
  list adds no schema. A rule is sent only to a processor known to read its kind, and a rule of a kind the call's
  processor does not read is left out of the request (DR-I3).
- **Why**: what may be asked of the model while it writes varies by deployment, and one rule written in code per
  requirement is a release per requirement. A free-form rule could not be refused on save and would look switched on
  while a processor that does not know it ignores it. The same shape as a Guard Rule (YJ-Q048), for the same reason.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `DecodingRuleCharsetRuleTest`
<!-- /generated -->

#### DR-I11 · A CHARSET_PENALTY rule lowers blocked characters in the answer text only
- **Applies to**: a rule of kind `CHARSET_PENALTY`, whose site is `ANSWER_TEXT`
- **Rule**: its params are one or more character sets and a strength (DR-I5). While the model writes the answer text, a
  token whose bytes would write a character of any of the sets is penalized, masked or measured by the strength.
  It never acts in the reasoning or in a tool call, SQL included. A context character is exempt. The context
  characters a request carries are capped; past the cap the request carries the rule without them. A token that holds
  only the start of a character is penalized when every character it can still lead to belongs to a blocked set, so
  the model is never pushed into half a character.
- **Why**: a self-served model drifts into a script the user did not use. A mask over the whole output would also make a
  value the data holds (a company name in Han characters) impossible to write in a tool call, silently, so the rule
  acts only where the user reads the drift and spares what the user or the data already wrote. A set of characters
  is exact where a span would cut a name. A set that is a whole script is decided by the first byte of a character;
  a set cut inside a script (traditional against simplified) is not, so the first token of a character is judged by
  what can follow it. Where the output starts is the call's own fact: assumed wrong, the rule would act inside the
  reasoning, or never open.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/llm/DecodingRuleXargs.java`
- **Tests**: none
<!-- /generated -->

#### DR-I12 · A TEMPLATE_GRAMMAR rule keeps the holes of an answer template to the hole grammar
- **Applies to**: a rule of kind `TEMPLATE_GRAMMAR`, whose site is `TEMPLATE`
- **Rule**: its param is a strength (DR-I5); a Version holds one. While the model writes a hole's expression:
  - a name is a table, a result column the call's context showed (a tool result's columns), a function the grammar
    calls, a keyword, or `True`, `False`, `None`
  - after a dot only `iloc`, the aggregations and the operations on rows quvi knows by name follow, and `iloc` does not
    follow a bare table: a row is picked from a column. After an operation on rows the rest of its hole is left alone
  - a quoted key right after `[` is a result column the context showed
  - an aggregation takes nothing inside its `()`, and nothing is taken from one value: no dot, `[` or `(` after it
  - no slice, list or dict, and no `if`, `else`, `and` or `or` where a value is due
  - calls open one inside another at most four deep
  
  Without any result column in the context, names and keys are left alone and the rest is kept. The same
  holds when the context may show only part of the columns: a tool result was cut, or earlier results were summarized. Text
  around the holes, the conversion and the format spec are never acted on. The rule does not depend on where the
  output starts: a tool call begins after the reasoning in every format the processor reads.
- **Why**: a hole the grammar cannot read fails the whole call, and the agent then spends another call on a lint report
  that rarely leads it to the right fix; most of those failures are names the grammar has no meaning for. A column
  the context never showed cannot be filled, so keeping it out loses no correct answer. An operation on rows (`.loc`,
  `.idxmax`) is not in the grammar either, but quvi refuses it by name and says to do it in SQL. Kept out, a model wrote
  another value in its place and the hole was filled with a wrong answer nobody was told of; so it passes and fails
  aloud. Widening the grammar would widen this rule.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/llm/DecodingRuleXargs.java`
- **Tests**: `DecodingRuleCharsetRuleTest`
<!-- /generated -->

## 4. Contracts

#### DR-I9 · Whether a model server runs the decoding processor is learned by asking it, not from a setting
- **When**: a call would carry rules (DR-I3 rows 1–2 otherwise pass) and no answer is recorded for its provider type,
  URL and model; and on every LLM connection test
- **Evaluation**: first matching row, top to bottom

| # | Condition | record |
|---|---|---|
| 1 | the probe returns the processor's marker | runs the processor |
| 2 | the probe returns text without the marker | does not run it |
| 3 | the probe is refused with 400, 404, 413, 415 or 422 | does not run it |
| 4 | otherwise | nothing (a timeout, 5xx, authentication or rate limit says nothing of the processor); probe again a minute later at the earliest |

- **Also**:
  - the probe is a raw-prompt completion of a few tokens, so no chat template or reasoning parser touches the marker
  - after the marker the processor may add space-separated `key=value` fields: `plugin` (its version) and `hidden`
    (`yes` when it can read hidden states; otherwise why not — `nodir`, `runner`, `sharded`). The marker alone
    still means it runs; text after a marker without fields is the model's own and is not read
  - the probe body passes the provider entry's `body` adjustment as a Chat Completions body does (LLM-I10): an entry
    that drops the extra argument from real calls drops it from the probe too, so the probe never reports a processor
    the real calls cannot reach
  - the answer lives in process memory only, keyed by provider type, URL and model name; while there is none, rules
    are not sent and the probe starts in the background
  - a call that probes waits for it once, bounded by a short timeout; nothing else waits
- **Why**: the same reasons LLM-I11 learns image input by sending an image: the `vllm` label is not the backend
  (LLM-A7), a gateway may sit in between, and no model-list API reports processors. A setting would be a claim nobody
  checks, and in the provider key file it would mix a capability into a secrets file. The marker can only come back if
  the processor changed tokens on the real path, gateway included.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/LlmClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/DecodingProcessorSupport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmClient.java`
- **Tests**: none
<!-- /generated -->

#### DR-C1 · The request carries rules as one opaque string
- **Applies to**: the LLM request of an eligible call
- **Rule**: the rules, the values, the question spans, the tool and argument each rule acts in, the tool-call format, the
  SQL dialect and the digest travel as
  one versioned JSON string under one named extra argument. A model server without the decoding processor ignores it.
- **Why**: the model server accepts only flat extra arguments, and an opaque string lets the format evolve with a
  version number instead of a new argument per field.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### DR-C2 · Editing rules
- **Applies to**: creating, changing, disabling or deleting a rule
- **Evaluation**: first matching row, top to bottom

| # | Condition | write |
|---|---|---|
| 1 | the Version is active main or a frozen branch | no: reject |
| 2 | a param is not one the kind defines, or its value is outside the kind's range | no: reject |
| 3 | the target is not `*` **and** no active semantic column on this Version maps it | no: reject |
| 4 | another rule has the same (node, kind, site, target) | no: reject |
| 5 | otherwise | yes |

- **Also**:
  - rules on columns of the same name in different tables coexist as separate rules; that is how a name's other columns
    give their values (DR-I4 row 5).
  - The operator tools are the main door (UX-I20): they read the rules with whether each is sent or the DR-I4 row that leaves
    it out, and add, change, turn off and delete rules on the conversation's Branch, naming a rule by the column the
    agent knows it by (the Semantic Table and column, or `*`). The Agent screen is the other door, on the same core
    path; it shows each target's Column Profile collection status and, for an enabled rule
    that is left out, the reason. The rules can be narrowed to those left out (whatever the reason),
    those turned off, and by collection status. Both doors read it from the same selection that builds the request,
    so a rule either door shows as left out is one that is not handed out. Sent there means handed out (DR-C3) to a
    person who may read the values; whether a call then carries it is DR-I3, which only the side that makes the call can
    judge, so neither door says it. A rule is
    sent at the lowest strength among the names it sends, which its group can bring below the rule's own (DR-I4
    Also); where it differs the list and the operator tools show both the strength set and the strength sent.
  - The screen reads through the read tool the agent has: `ListDecodingRules` gives, beside the views shaped for the
    agent, the rows the screen's own requests give, for the same person on the same Version — the rules with their ids,
    targets and params, the columns a rule can target, the Column Profiles, a page of one profile's values and the
    profile of a column an unsaved rule would target. The values and the unsaved column's profile are read by those
    who write the Semantic Layer and by Universe Admin and System Admin, as on the screen; an Auditor reads the rest.
    No tool reads them for the screen alone.
  - The `*` rule says how many enabled rules with no strength of their own follow it and, when it is off, that
    those rules are not sent; a rule that follows an off `*` rule shows no strength. Turning the `*` rule off while any
    rule follows it first names those rules and asks; turning it on does not ask.
  - A rule written through the operator tools takes the person in the conversation as its Operator (CP-I3).
  - A `CHARSET_PENALTY` rule has no column and no Operator: its target is `*`, its params are the strength and the
    sets, and a Version holds one. A `TEMPLATE_GRAMMAR` rule likewise, with the strength alone, beside it on the same node. The rule tools name it by its kind, and the Agent screen shows it on the
    ORCHESTRATOR node with its sets and strength; a person who may change Decoding Rules edits and deletes it there.
  - The rule tools are on the MCP operator surface too, as every operator tool is (MSF-C2); a deployment that
    keeps them off hides them with Tool Policy. None of this is an external API.
- **Why**: the kind owns its params; a key it does not read would look like a setting that does nothing. A write has
  one core path, whichever door reaches it (UX-I1). A rule belongs to a node and changes how that node writes, so it is set with the node's prompt
  and wiring, the one job of making that node answer right (UX-I12). It is not Semantic Layer data.
  The `*` rule does not act alone: its switch decides whether the rules that follow it are sent, so whoever turns it is
  told that.

<!-- generated: spec-links — do not edit -->
- **Code**: `DecodingRulePayloadSource#withoutValues` · `DecodingRuleScreenViews` · `DecodingRuleService#normalizedParams` · `DecodingRuleService#requireMapped` · `DecodingRuleService#requireUnused` · `DecodingRuleService#requireWritableRule` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `DecodingRuleAnyOffAsksTest` · `DecodingRuleEditGateTest` · `DecodingRulePayloadSourceTest` · `DecodingRuleReadsAnswerCurationReadersTest` · `DecodingRuleScreenViewsTest`
<!-- /generated -->

#### DR-C3 · Enabled rules are handed to whoever makes the LLM call, as a resource any client can read
- **Applies to**: every connection to the data MCP server
- **Rule**: the handshake (`initialize`, `server/discover`) names one resource address in `_meta`, always and the same for
  every client. Reading it returns the rules enabled on the Version the connection reads, every kind, as JSON: for each
  kind its strength and what it needs, and for a kind that acts inside a tool call the tool and the argument it acts in.
  It carries no rule id and no Version. Nothing enabled is an empty object; a failure is an error without its cause, and
  the reader sends its calls without rules (DR-I7).
- **Also**:
  - a `VALUE_PENALTY` target's values are handed out only to a person who could query the whole column and see it
    unmasked: no Access Rule narrows or refuses that query for the person, and the column is not masked for them. What
    cannot be judged is not handed out. A target withheld this way counts as left out, so every rule of its group goes
    with it as DR-I4 row 5 says. A person whom Tool Policy denies the SQL-running tool gets no `VALUE_PENALTY` rule.
  - each read is recorded in the Audit Log with the kinds and the counts, never a value (DR-I8).
  - a client that carries no rules reads nothing and loses nothing else.
  - an agent with several data servers attached reads the rules of the first that names an address.
- **Why**: quvi-data makes no LLM call, so a rule acts only if the side that makes the call puts it on the request; without
  this hand-over a rule could be written, enabled and approved and never act. `_meta` and resources are the standard's own
  places, so any client can do it and no client is told apart. The handshake carries the address and not the rules
  because the values can be 20,000 and most models cannot carry them. The person's own reach bounds the values because
  this side of the hand-over is the person's client, not a model quvi-data called itself; a partial list would push the
  model off values that exist, so it is the whole column or nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnValueReach#readableInFull` · `McpDecodingRules#read` · `McpServerController#pointToDecodingRules`
- **Tests**: `ColumnValueReachTest` · `DecodingRulePayloadSourceTest` · `McpDecodingRulesTest`
<!-- /generated -->

## 5. Intended asymmetries (false-positive guard)

#### DR-A1 · Rules ride the Version axis; the values they use do not
- **Applies to**: a VALUE_PENALTY rule and its Column Profile
- **Rule**: the rule is authored and versioned (DR-I1); the values are observed and shared (CP-I1).
- **Why**: the same split as Code Mapping's definitions and auto codes (CM-I1), for the same reason.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DR-A2 · A person who reads a column in part gets no rule for it, not a narrower one
- **Applies to**: the values of a `VALUE_PENALTY` target
- **Rule**: they are never narrowed to the rows the asking user may read: the target's rule is handed out whole or not at
  all (DR-C3). The same question can therefore run with the rule for one person and without it for another.
- **Why**: the values were collected under an Operator (CP-I3) and leave quvi-data for the person's client, so what the
  person may not read must not go there; and a list cut to their rows would push the model off values the column holds
  (DR-I4). Losing the help is the smaller loss. A result the user sees still passes the user's Access Rules.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnValueReach#readableInFull`
- **Tests**: none
<!-- /generated -->

#### DR-A3 · Below mask, an out-of-set literal is still possible
- **Applies to**: VALUE_PENALTY below strength 10
- **Rule**: a literal outside the values can still be written and run.
- **Why**: the penalty shifts probability; it does not prove absence. Refusing to run such SQL is a check before
  execution, which this domain does not own.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DR-A4 · A rule names the physical column though the agent writes semantic names
- **Applies to**: a rule's target
- **Rule**: the target is a physical column of a physical table. The semantic name the SQL may use is resolved from
  the Version in use each time rules are sent, never stored on the rule.
- **Why**: what a column can hold belongs to the DB column; renaming its semantic column changes no value, so it must
  neither detach the rule nor orphan its Column Profile. Code Mapping anchors on the DB column for the same reason
  (CM-I8). Unlike a Column Hint the table is named too, because quvi-data writes the profiling statement itself; the table
  chooses which column gives the values, not where the rule acts (DR-A5).

<!-- generated: spec-links — do not edit -->
- **Code**: `DecodingRuleService#retarget` · `MappedSemanticColumns#semanticNames`
- **Tests**: `DecodingRuleVersionAxisTest`
<!-- /generated -->

#### DR-A5 · A rule acts by name; every same-named column in the Semantic Layer gives its values
- **Applies to**: a VALUE_PENALTY rule with a target
- **Rule**: the rule acts at every site of its names, whatever table the column there belongs to. The allowed values
  there are those of every active column of that name on the Version, each through its own rule (DR-I4 row 5 and the
  group). A same-named column in a table outside the Semantic Layer gives none: quvi-data does not know it, and at its sites
  values it holds are pushed off; at strength 10 they cannot be written.
- **Why**: Code Mapping keys on the DB column name the same way (CM-I8) and meets different code systems under one name
  by holding both in one mapping and leaving any registered code as written; the union of a group is the same answer
  for an allowed list. Telling the table apart at a site would need the decoding processor to resolve the table while
  the SQL is still being written, and it cannot: at a position before FROM (a searched CASE in the select list), for a
  column written without its table over several joined tables, or inside a CTE or a subquery. A payload format the
  processor does not know is refused with the whole call, not ignored. The system has had two other shapes. Leaving
  out every rule whose name another table's active semantic column used made a rule chosen for one table act on no
  table at all. Sending the target's values alone, one rule per name, masked a code of the same column name in
  another table that used another code system, and the agent wrote a code that matched no row.

<!-- generated: spec-links — do not edit -->
- **Code**: `DecodingRulePayloadSource#groupsByName` · `DecodingRulePayloadSource#namesOf`
- **Tests**: `DecodingRulePayloadSourceTest`
<!-- /generated -->

## 6. Out of scope

- Checking a written literal before execution and answering "that value does not exist" — not a decoding concern.
- Rewriting a literal after generation: no step does (CM-I13); the agent writes the code value it retrieved.
- Request-wide sampling settings (temperature, top-p) and structured output; they are the node's LLM override.
- Hosted model APIs.
- Collecting the values (`column_profile.md`).
- Counting how often a rule pushed a literal back in a turn: the decoding processor logs it on the model server, and
  quvi-data has no route that reads it back.
