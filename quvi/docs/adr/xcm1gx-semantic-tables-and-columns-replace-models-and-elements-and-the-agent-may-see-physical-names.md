# xcm1gx. Semantic tables and columns replace Models and Elements, and the agent may see physical names — Decision Record

> Date: 2026-11-14
> Decision: the Semantic Layer's units are called semantic table and semantic column (physical side: physical table,
>   physical column), in every identifier too. "The agent never sees physical names" (SL-I3) is withdrawn: the semantic
>   name stays primary and a different physical name is shown beside it as an alias. A Version setting, on by default and
>   changed only on a screen, refuses a statement that references a column or table outside the semantic schema.
> Rejected: keeping `Model`/`Element` — a vocabulary only quvi has, which every person and agent must learn (the
>   criterion of ADR 0001 §4); keeping physical names hidden — it was never a security requirement, was already broken
>   in many places, and the effort to keep it (mapping refusals back, blanking unmappable names, dropping the DB error)
>   made answers worse; a per-Universe opt-out of the exposure — no customer has asked, and one can be added then;
>   letting the agent or an external caller switch the refusal off — the agent must not be able to disable what fences it;
>   a forced `AS` on physical names to keep result headers semantic — it breaks grammar, so the header is the name as
>   written.
> 영향 도메인: ui_glossary · semantic_layer · sql_execution · access_shaping · federation · code_mapping · nl2sql_runtime ·
>   universe · ui_ux · query_breakdown · column_label_gate · semantic_layer_retrieval · test_infrastructure ·
>   follow_up_question · sql_eval · quvibot · mcp_server_forward · web_integration · and the vocabulary of every spec
> Relation: ADR [0001](0001-smq-deprecation.md) §4 gives the criterion. The load-name derivation of ADR
>   [0089](0089-federated-query-agent-authored-per-source-extraction.md) D3 and the namespace separation of ADR 0102 stand;
>   only D3's ground "the agent never sees physical names" is withdrawn. ADR
>   [0163](0163-name-shadowing-blocked-at-authoring-time.md) stands.

## 1. Context

The Semantic Layer is, in practice, a thin layer: it puts descriptions on tables and columns and now and then overrides a
name. Its spec makes the description the core value, and SL-I1 makes the original name the default and wrapping the
exception. Yet its units had names of their own, Model and Element, which people and agents had to learn. The seed
prompts had already stopped saying Model/Element and said `Table`.

SL-I3 said the NL2SQL agent sees no physical name anywhere, and QuviBot sees one only when an operator pastes a
name-mapping CSV. Its grounds (SL-I3, FED-I7's Why, CM-A3's Why) were "keep the value of the logical-name layer", not a
security requirement. An investigation of main `cc5e54ecf` found:

- physical names already reached the agent in many places: the "SQL as it ran" of a DB refusal (which NR-C12 requires),
  table labels in access refusals, compile errors of encryption wrapping, the Query Guard's nearest safe SQL, Code
  Mapping column hints, `SELECT *` headers, expression and join bodies written in physical names, and every QuviBot tool
  that shows SQL or a diff; the next turn's replay repeated all of them
- keeping the premise had a cost: the column-permission refusal mapped physical names back, left unmappable names
  blank, and dropped the DB's error text
- an EXCLUDED or DEPRECATED column was hidden only from the prompt. The manifest did not carry it, so nothing stopped it
  at run time: a statement naming its physical column returned its values, unmasked, with a PROXY condition in
  plaintext, and `SELECT *` returned it. The only defence was that the agent did not know the name
- the agent writing a physical name went wrong in other ways: a schema-less physical table name was not resolved to its
  semantic table, so it was not qualified; a column was picked by name across semantic tables; result headers and
  every feature keyed by the agent's first-pass vocabulary (Column Label, Analysis evidence, Statistics, Query
  Breakdown, Trajectory checks) split between two names

## 2. Decision

All decisions are 김하정's, 2026-11-14 (issue #3986, D1–D12 and D2a–D2k).

1. **Vocabulary (D6–D8).** Model → semantic table, Element → semantic column; the DB side is physical table, physical
   column. To agents a plain table or column means the semantic one; in specs and on screens the prefix is written
   wherever both readings are possible. Screens show `Semantic Table`, `Semantic Column`, `Physical Table`, `Physical
   Column` in every language. Derived terms follow: Semantic Table Owner, Semantic Table Map, and where only the
   semantic side is meant, Table top-K, Table selection, Table Coverage.
2. **Identifiers (D9, D10).** Java, DB, export keys, manifest keys, REST paths and response fields are renamed in the same
   change. Only import keeps accepting the old export keys. A renamed tool keeps its old name in `formerNames`; MCP and
   REST keep no compatibility. Stored values (open PR entry keys, Audit target text, text_store and chat JSON keys) are
   converted once by a startup migration, not by a changeset: data-only changesets are closed (DL-I3).
3. **Exposure (D1, D3, D12).** SL-I3 is withdrawn. The agent may see physical names. What it reads gives the semantic
   name first and the physical name as an alias only when it differs: a table as `schema.table` (the bare name in a
   multi-source Universe), a column as its physical column name. The alias is not put in `{table_list}`, and it is built
   from the narrowed manifest only, so a refused table or a restricted column shows no alias. There is no opt-out.
   Physical names of items in the semantic schema count as confirmed names for the follow-up question.
4. **Result header (D4).** The header is the name as written. No `AS` is added to a physical name; the `AS` already
   added to a bare semantic column name stays, since it is what keeps the header the written name.
5. **Ambiguous names (D5).** A schema-less table name that matches two tables of the same source is refused with a
   request to add the schema. This closes the empty-name exception of SL-I5 and the open question SX-I2.
6. **Refusing what is outside the semantic schema (D2, D2a–D2k).**
   - a per-Version setting decides whether a statement referencing a column outside the semantic schema (EXCLUDED,
     DEPRECATED, never imported) is refused; the product default is refuse, and existing deployments start at refuse
   - it applies to every statement except the DB browser's: the agent's and QuviBot's ExecuteSql, re-runs of Reports and
     Saved SQL, and Gold SQL execution
   - a table outside the Semantic Layer is refused by the same setting, except names the statement defines, federation
     load names and legitimate catalogs that are not the Semantic Layer (attachments and the like)
   - it is judged after the rewrite and before encryption wrapping and access shaping, with no exception; `SELECT *`
     and `t.*` expand to the physical columns of INCLUDED semantic columns
   - the refusal says only that the written name is not in the semantic schema, the same for EXCLUDED and for a typo, in
     a grade apart from a column-permission refusal
   - dialect pseudo-columns (`ROWNUM`, `LEVEL`, `ROWID` and the like) and niladic constants are not column references;
     the parser decides, not a list beside the check
   - a bare column found in no source's semantic columns and not defined by the statement is refused; one found in two
     or more is left to the DB
   - set to allow, such columns go out as the DB gives them, except that a Masking or encryption value left on an
     EXCLUDED semantic column is still applied; column permissions and table denial apply under either value
   - the setting is changed only on a screen, which confirms before switching to allow; no agent tool (QuviBot
     included) and no external API changes it
7. **The name-mapping CSV goes (D11).** With physical names in the tools, there is nothing for it to hand over.

## 3. Why

ADR 0001 retired SMQ on the question "how many must read and write this grammar, and can they bear it". Model and
Element fail the same question on a smaller scale: every operator, every QuviBot conversation, every seed text and every
reader of a spec had to translate between a quvi-only word and the table and column they already know. The layer itself
is thin enough that the plain words fit.

Hiding physical names protected the layer's value only in name. The value is the description and, now and then, a
clearer name; neither is lost when the agent also sees the original. The hiding was already broken where it mattered to
the agent, and where it was kept it cost answers. What it did protect, by accident, was the hidden column: a column the
agent did not know could not be queried. Exposure removes that accident, so the refusal of statements outside the
semantic schema is decided together with it and lands before it. The refusal is a setting because a customer whose Gold
or Reports use columns never imported needs a way out, and only a person on a screen may take it.

## 4. Consequences

- **`ui_glossary.md`** — semantic table, semantic column, physical table, physical column and the prefix rule;
  Model and Element are retired names; derived rows renamed.
- **`semantic_layer.md`** — SL-I3 rewritten (exposure, alias, result header); SL-I2 resolves physical table names and
  refuses an ambiguous one; SL-I5 keeps its empty-name exception at authoring and leaves the ambiguity to SL-I2;
  SL-A1 (columns bound by the statement's tables), SL-I9, SL-I13 row 2, SL-I52 rows 1 and 4, SL-C6, and the new SL-I69
  (the out-of-semantic-schema refusal) with the term semantic schema.
- **`sql_execution.md`** — SX-I1 places the semantic schema check; SX-I2 is closed by D5 and its open question is gone.
- **`access_shaping.md`** — AS-I14: a refusal names the semantic name with the physical alias when it differs, and the
  DB's error text returns. AS-I16 is unchanged in substance.
- **`federation.md`** — FED-I7's Why: load names still derive from semantic table names, and the namespace stays apart.
- **`code_mapping.md`** — CM-A3's Why. **`nl2sql_runtime.md`** — NR-C12 is legitimate, not an exception.
- **`universe.md`** — UNI-I9 lists the setting. **`ui_ux.md`** — UX-A13 places the switch.
- **`query_breakdown.md`**, **`column_label_gate.md`**, **`semantic_layer_retrieval.md`** — the first-pass analysis is
  normalized to semantic names; the Column Label cache is keyed by the origin column (QB-I6, QB-C9, CL-I5, CL-I11,
  SLR-C22).
- **`test_infrastructure.md`** — TI-I48's argument checks expand physical aliases. **`follow_up_question.md`** —
  FQ-I12. **`sql_eval.md`** — SE-I46's wording.
- **`quvibot.md`** — tools may carry physical names; no CSV. **`mcp_server_forward.md`**, **`web_integration.md`** —
  the returned SQL may show physical names; response fields renamed.
