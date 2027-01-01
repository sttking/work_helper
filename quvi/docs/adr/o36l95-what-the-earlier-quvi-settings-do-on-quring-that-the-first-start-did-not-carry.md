# o36l95. What the earlier quvi settings do on quring when the first start did not carry them — Decision Record

> Date: 2026-12-19
> Decision: each setting the transition audit left as (c) gets (i) carry, (ii) make a place, or (iii) do not carry, in the order of §2.1. The five choices of §2.3 were made by the CTO (2026-12-19) on three standards: a value an operator set must not vanish; what worked must still work, so that nobody can tell the difference by the data; a write is a card a person confirms (UX-I20).
> Rejected: carrying every (c) row so that no earlier value is unused — a value with no consumer on quring (parallel tool calls, a node's model) would be copied and never read, and a temperature copied over a model family's own rule (LLM-A8) can make the call fail.
> Affects: `../spec/llm_provider.md` (LLM-I27) · `../spec/quring_identity.md` (PID-A1) · `../spec/quring_trigger.md` (PTG-A4) · `../spec/suggestion.md` (SG-I24) · `../spec/starter_question.md` (SQ-A8) · `../spec/chat_workspace.md` (CW-I22)

## 1. Context

- The first start over an earlier quvi (#11269) carries the LLM provider, models, default model, credentials and personal defaults. Its audit table, built from code and not from a database, left five rows as (c): not carried.
- The principle behind the audit: **a value an operator set must not vanish.** "Not carried" is acceptable only when the value is still in quvi-data and quring has a rule that replaces it, or when it has no consumer on quring.
- Nothing in v4 deletes these values. What can drop them is a write: `VersionSettingService` writes only the current setting keys, so an operator's next save of version settings drops the version JSON's `llm*` keys. The node overrides (`quvi_node_config.node_override`), the personal overrides (`quvi_user.llm_override`) and the `quvi_universe_config` columns are not rewritten by v4.
- **The audit table has two mistakes.** (1) The utterance harvest window is read in place by quring's `starter_harvest` skill, so it is (a), not (c); what a person sets up again is the scheduled trigger (SQ-A8). (2) Registered models "open to everyone" is not neutral: an earlier list that named people or one Universe becomes a model every person can choose.

## 2. Decision

### 2.1 Order

1. **Who may choose which model** — it opens a model to people the operator had not opened it to.
2. **MCP Server registrations** — people use them now.
3. **Chat screen words**, then the **chat surface floors** for the three surfaces quring has.
4. **A counts-only line for what is not carried** (LLM call parameters, node models), with no values, names or ids.
5. Nothing for the Conversation Trigger limits, and the Prospector and harvest items below.

### 2.2 Per item

| Setting | Choice | Earlier value stays in quvi-data? | Basis |
|---|---|---|---|
| `ALLOWED_LLM_MODELS` — a Universe's entry with no person list | (i) the models go into the `MODEL_ALLOWED` list of that Universe's quring Group (PID-I33), so a model not in it is closed to its members (LLM-I24) | yes (`quvi_text_store` and `quvi_universe_config.allowed_llm_models`); only Universe teardown deletes it | Groups only take away (PID-I31); today the import registers the model and everyone gets it |
| `ALLOWED_LLM_MODELS` — an entry that names people | (i) one quring Group per entry, its members those people and its `MODEL_ALLOWED` list that model; not registered-and-closed (it drops access people had) and not open to all (it is the leak) | yes | A keeps the operator's meaning; B drops access people had; C is the leak |
| MCP Server registrations (`quvi_mcp_server`) | (i) name and address of the enabled HTTP rows register once at the first start, never over a registration a person made; an `OAUTH` row has no credentials, so each person is shown the sign-in link (PID-I5); `WEBHOOK` and `STDIO` rows are not MCP servers on quring and stay in quvi-data. Each is registered asking before writes (the earlier registration had no such flag) | yes; no v4 code touches it | the registry holds no key or token (PID-I36); per-person grants are bound to quvi's own OAuth client and cannot move |
| Chat screen words (empty-screen heading, input hint, footnote) | (ii) a place per Universe, seeded from the six `quvi_universe_config` columns, built after the two rows above | yes | CW-I22: the words belong to the Universe; quring-web has fixed product words at those three spots |
| Chat surface floors (`chat_surface_floors`) | (i) for the surfaces quring has — SQL editor and steps, result export, image attachment — **per Universe**, as before; (iii) for the other ~35, which quring has no screen for | yes | quring's floor levels are the same five; only image attachment is a setting today (deployment-wide, the earlier one was per Universe) |
| LLM call parameters (temperature, thinking budget, verbosity, effort, parallel tool calls, top-p/k, streaming) | (iii) for thinking budget, verbosity, effort, parallel tool calls and streaming, with the counts-only line; (ii) for temperature and top-p/k: a place on the model registration | yes (version settings until the next save; the `quvi_universe_config.llm_*` columns) | thinking, effort and verbosity are decided by the model family and per conversation (LLM-A8, LLM-I17, LLM-I22); parallel tool calls and streaming have no consumer |
| A node's own model | (iii) | yes (`quvi_node_config.node_override`) | quring has no such node (LLM-I27) |
| Conversation Trigger limits | (iii) | yes (`quvi_universe_config`) | PTG-A4: one fixed limit replaces them, named to the person at the move (PTG-I12) |
| Prospector settings | (iii), and one log line counts the Universes that had it on, so an operator knows to set up the trigger | yes (`quvi_universe_config`, `quvi_user.prospector_overlay`) | SG-I24: it is work a person sets up as a trigger; the spec says nothing about the old on/off value |
| Utterance harvest window | (a) read in place — nothing to carry | yes | SQ-I38 |

### 2.3 The choices (CTO, 2026-12-19)

1. A person-list entry of the model restriction: **A** — one Group per entry. A model an earlier list narrowed must not open to everyone.
2. MCP import: registered **asking before writes**.
3. Chat words: **build** the place, after rows 1 and 2. Surface floors: **per Universe**, as before.
4. Temperature and top-p/k: **a per-model place** (ii).
5. Prospector: **log the count** of Universes that had it on.

## 3. Why

- A restriction that is not carried is worse than a setting that is not carried: the first widens who may use a paid model, the second only loses a tuning.
- A registration that cannot carry its credentials still saves the operator typing the name and address, and the sign-in link is the same step a person takes for any server.
- Parameters decided by model family would have been copied into the very calls the family rules exist to protect.

## 4. Consequences

- **`llm_provider.md`** — LLM-I27's Also changes when option 1 is built: the models a Universe opened are registered *and* the Group's list carries the restriction. A new rule for the call-parameter counts line.
- **`quring_identity.md`** — PID-A1 names the MCP import and the Group restriction as reads of the earlier tables, and the boundary test (`QuringTableBoundaryTest`) gets one reader each.
- **`quring_trigger.md`, `suggestion.md`, `starter_question.md`** — no change; the starter-question table in #11269 is corrected here.

The places (#11349 chat words — built, #11350 surface floors, #11351 model temperature and top-p/k) are built as separate issues. Carrying the earlier values at the first start — the model restriction, the MCP registrations, the places above and the counts line — is one piece of work, #11382 (with #11347, #11348, #11352 as its parts), in the order of §2.1. A changeset's version is given when its issue needs one.

## Appendix

### Changelog
- **2026-12-19** — §2.3 chosen by the CTO.
- **2026-12-19** — Written from #11283: a read of the code and specs only; no deployment database was read, so how many Universes carry non-default floors, words or person-list entries is not known.
- **2026-12-20** — Restored after PR #11360 withdrew the first-start import: the CTO's decision is that code that carries the earlier settings at the first start stays in the product, so a customer database that never ran quring and a test server take the same path (#11283, #11382). The carry is one rule, LLM-I27, written in #11382.
