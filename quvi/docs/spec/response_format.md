# Response Format — Business Intent

> ID prefix: RF
> Related: `llm_provider.md` §3 (owns RF wire detail),
>   `agent.md` (a node's context name → RF wiring).

## 1. Purpose / Why

quvi-data Agent nodes receive LLM output as JSON, either by telling the LLM the format in prompt prose
or by carrying a JSON schema in the provider's structured-output feature so decoding forces it. This
spec settles **what becomes a response format and what stays as guidance in the prompt**. Adopting RF
is a function not of how complex the judgment logic is but of **(a) whether format enforcement
(reliability) is needed and (b) how the deployment's provider bills the schema**. Token savings alone
are never grounds; their sign differs by provider. The answer for one node can change with the
deployment provider.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| uncounted | The provider does not count the schema in input tokens. |
| counted | The provider counts the schema in input tokens. |
| unmeasured | Not yet measured (RF-I3). |

### Actions

| Action | Meaning |
|---|---|
| enforce | Turn RF on for a node: its calls carry the JSON schema, forcing the output structure. |
| instruct | Put a format instruction ("answer in this JSON") in the prompt prose. Not enforced; relies on the LLM complying. |
| guide | Put judgment guidance in the prompt body: the output's *meaning* (relevance criteria, what values mean, refinement rules), not its form. |
| describe | Put meaning guidance in a schema field's `description`. |
| minimize | Keep the schema to the fewest fields, with sparing descriptions. |

### Other terms

- **response format** (hereafter **RF**): the provider feature that carries a JSON schema on an LLM
  call to force the output structure. In quvi-data, a single `{name, schema}` contract looked up and wired
  by the node's context name.
- **out-of-band schema**: the schema travels as a sibling field, not in the conversation turns
  (messages/contents), as on every provider. It does not mean zero input tokens.
- **guided decoding**: the schema is compiled to a grammar that masks logits during decoding so only
  valid JSON is produced (vLLM: XGrammar, Gemini: controlled generation, OpenAI: constrained decoding).
- **fail-soft parsing**: a lenient parser that falls back to a safe default on unparsable output JSON.

## 3. Invariants

#### RF-I1 · Form and meaning have separate owners
- **Applies to**: every node output read as JSON
- **Rule**: output structure (fields, types, enum, required, valid JSON or not) belongs to the RF
  schema; output meaning (what values mean, judgment rules, branch conditions) to guidance (RF-C2,
  RF-C3). This holds absolutely, whatever the provider.
- **Why**: a format stated in both prose and RF splits the truth when they diverge. Rules moved into
  RF are lost, because a schema cannot express them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/seed/prompts/metadata_label.system.prompt` · `quvi-data/src/main/resources/seed/response_formats.yaml`
- **Tests**: none
<!-- /generated -->

#### RF-I2 · A node with RF on carries no JSON format instruction in its prompt
- **When**: a node's output format is set
- **If all**:
  - the node has RF on
- **Then**: do not instruct; remove the prompt's format instruction block and keep only what guides
- **Otherwise**: instruct in the prompt. Exactly one of RF and the prose instruction owns format enforcement.
- **Why**: both bill the same format twice. Dropping the instruction without RF makes the LLM wrap
  output in a markdown fence that breaks a naive parser (measured). RF forces valid JSON, removing the
  fail-soft misclassification path. Provider-independent hygiene.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfigResolver#buildResponseFormat` · `quvi-data/src/main/resources/seed/prompts/schema_linking.system.prompt` · `quvi-data/src/main/resources/seed/prompts/utterance_rewrite.system.prompt`
- **Tests**: none
<!-- /generated -->

#### RF-I3 · Schema input-token billing differs by provider and is not generalized before measurement
- **Applies to**: any claim about what a schema costs in input tokens
- **Rule**: every provider sends the schema out-of-band, but whether it counts in input tokens is the
  provider's accounting. With the same guided decoding, uncounted (0) and counted (+71) providers
  coexist (measured). A provider stays unmeasured until measured.
- **Why**: "a sibling field, so free" held for one provider and was refuted on another. Mechanism and
  billing are separate axes.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/claude/ClaudeRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/ModelTokenCalibration.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiChatRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### RF-I4 · Token savings are never the sole ground for adopting RF
- **Applies to**: every decision to enforce a node's output
- **Rule**: the decision weighs (a) the need for format enforcement (reliability) and (b) the
  deployment provider's schema accounting together.
- **Why**: the sign is opposite across providers: uncounted, RF deletes the prose instruction for a net
  saving; counted, a net increase. On tokens alone the answer flips per deployment, and the difference
  is tens of tokens, negligible next to the thinking budget.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeType#toolCalling` · `quvi-data/src/main/resources/seed/response_formats.yaml`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### RF-C1 · Choosing between RF and prompt guidance
- **Applies to**: one node's output, under the deployment's provider
- **Evaluation**: first matching row, top to bottom

| # | Condition | enforce |
|---|---|---|
| 1 | the need is the output's meaning or judgment, not its shape | no; guide (RF-I1) |
| 2 | the provider is unmeasured | decide: as counted (rows 4–5) / as uncounted (rows 3, 6) |
| 3 | a shape guarantee (type, enum, required, valid JSON, no fence) is needed for reliability **and** the provider is uncounted | yes |
| 4 | a shape guarantee is needed for reliability **and** the provider is counted | weigh the reliability gain against the schema's tokens; when yes, minimize |
| 5 | the shape guarantee is not pressing (a simple format) **and** the provider is counted | no; instruct in prose |
| 6 | otherwise | decide: yes / no |

- **Also**: row 6 = shape guarantee not pressing, provider uncounted. A node needing both is
  judged by its shape need; its meaning is still guided. An enforcing node does not instruct (RF-I2).
- **See**: RF-I3 · RF-I4
- **Why**: shape is all RF can carry (conceptual axis, provider-independent); whether carrying it costs
  tokens is the provider's (economic axis): a gain or neutral when uncounted, added input when counted.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfigResolver#buildResponseFormat` · `NodeConfigResolver#buildStepConfig` · `quvi-data/src/main/resources/seed/response_formats.yaml`
- **Tests**: none
<!-- /generated -->

#### RF-C2 · A field's meaning is written in its schema description
- **When**: a node's RF schema is written
- **If all**:
  - what values mean, or how to generate them, matters to output quality
- **Then**: describe those fields in their `description`, not the prompt (RF-C3)
- **Otherwise**: minimize, with no description at all
- **Also**: rules about the prompt's own inputs (labels to avoid) stay there.
- **Why**: a `description` steers meaning, not form, on the field itself. Its cost is weighed like any
  schema cost (RF-C1).

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedManifest#readSeededResponseFormatSchema` · `quvi-data/src/main/resources/seed/prompts/en/metadata_label.system.prompt` · `quvi-data/src/main/resources/seed/prompts/metadata_label.system.prompt` · `quvi-data/src/main/resources/seed/response_formats.yaml`
- **Tests**: none
<!-- /generated -->

#### RF-C3 · One field's meaning guidance lives in one place
- **Applies to**: the meaning guidance for one output field
- **Rule**: in the schema `description` with RF (RF-C2), else the prompt body; never both.
- **Why**: with both, an editor fixes one side, nothing errors when they diverge, and nobody knows
  which the model followed; a counted provider also bills it twice. RF-I2's rule on the meaning axis.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/seed/prompts/context_compact.system.prompt` · `quvi-data/src/main/resources/seed/prompts/en/context_compact.system.prompt` · `quvi-data/src/main/resources/seed/response_formats.yaml`
- **Tests**: `AnalysisIntentFieldMeaningLivesInSchemaTest` · `LabelReviewFieldMeaningLivesInSchemaTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### RF-A1 · Description density differs across RFs on purpose
- **Applies to**: the set of RF schemas
- **Rule**: some RFs carry rich descriptions that steer meaning; others are minimal. Each node applies
  RF-C2: nodes whose quality depends on meaning guidance pay the tokens, nodes needing only shape
  minimize. Intent review does not report it as drift.
- **Why**: the economic axis applied per node, not inconsistency.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/seed/response_formats.yaml`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Provider-specific RF wire fields and URL normalization**: `llm_provider.md`. This spec states only
  that the schema goes out as a sibling field.
- **The node context name → RF wiring mechanism**: `agent.md`.
- **RF reuse**: nodes with the same output shape may share one RF; that wiring is the node side's.
- **Whether GPT/OpenAI and Claude count the schema**: unmeasured. Out-of-band is settled in code;
  counting is not asserted until measured (RF-I3).
- **Special tokens on the tool-calling path**: separate from RF (json_schema). RF adds no special token
  to the prompt.
- **Output parser leniency**: fence stripping and other recovery are implementation; this spec holds
  only that RF removes the dependence on them.
- **A grammar on the SQL the query agent writes**: guided decoding forces JSON shapes only. The in-house
  parser deliberately covers a subset of the SQL grammar, and a divergence from that subset is caught today
  by comparing parses (ADR 0115); the same subset used as a decoding constraint would make a construct
  silently unemittable, which nothing watches. A malformed statement already returns to self-correction
  without a DB round trip (`nl2sql_runtime.md`).

## Appendix

### Measurement basis (two utterances, real endpoints)

Minimal schema `{relevance:boolean, user_intent:string}`, no description; prose instruction × schema toggle.

| provider (model) | prose instruction | schema input tokens | net cost of RF |
|---|---|---|---|
| vLLM (Qwen3-Coder-30B AWQ) | +45 | 0 (out-of-band) | −45 |
| Gemini (gemini-3-flash-preview) | +46 | +71 (in promptTokenCount) | +25 |
| GPT/OpenAI | unmeasured | ? (wire out-of-band, settled) | ? |
| Claude (output_config.format, GA 4.5+) | unmeasured | ? (wire out-of-band, settled) | ? |

- Cross-check: schema cost is constant with or without prose, same in both utterances; not noise.
- Conformance (Gemini): prose only = clean; neither = broken by a markdown fence; schema only = clean,
  no fence. Dropping the instruction requires adding the schema (basis of RF-I2).
- Scale: tens of tokens, negligible next to ~240 thinking tokens per call.
- Method: real endpoints called with the quvi-data builder's wire reproduced line by line, usage summed;
  not JVM end-to-end, but providers bill on the wire alone, so the delta holds.

### Open questions

- **Do GPT/OpenAI and Claude count the schema?** Needs measurement (RF-I3).
- **RF-C1 row 2 — how is an unmeasured provider treated?** "As counted": minimize, or keep simple
  formats in prose, until measured. "As uncounted": adopt RF whenever a shape guarantee is needed.
- **RF-C1 row 6 — on an uncounted provider, is RF adopted when a shape guarantee is not pressing?**
  "Yes": RF is a token gain or neutral there. "No": only a needed guarantee makes a node an RF candidate.
