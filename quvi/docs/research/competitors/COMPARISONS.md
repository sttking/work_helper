# Comparisons — the product's position against named vendors

The one file in this unit where a sentence may set the product beside an outside vendor. A snapshot under
`competitors/<vendor>/` states the vendor's facts, the question they bear on and the product document that holds
the product's answer, and says nothing about the product itself ([AGENTS.md](AGENTS.md), *The Competitive read
bar*; enforced by `scripts/check_competitor_reads.py`). What a read turns up about the product's position goes here
or is dropped.

The product's own side of each comparison is owned by the document named under its heading — the product's
`README.md`, `docs/spec/` and `docs/adr/` in this repository — and wins wherever this file disagrees with it. This
file owns only the claims about the external landscape: which vendor sits where, and what follows from that.
`competitor-sync` keeps them true (`.claude/skills/competitor-sync/SKILL.md`, step 6).

## "No metric/dimension split"

The product's side: `docs/spec/semantic_layer.md`. The claim held here: which competitors bind a declared query
role, and what follows from owning a runtime.

QUVI **does not pre-classify** entries as metrics vs. dimensions. The catalog says *what columns and SQL expressions exist*; **role is decided at query time, not at the schema layer**. The same expression can land in SELECT, GROUP BY, or WHERE depending on the question — e.g. in "잔액이 100만원 이상인 고객", `잔액` (usually a metric) is a filter and `고객` (usually a dimension) is the select target.

**The field splits in two on this, and the dividing line is not lineage but the runtime.** Where a semantic runtime already stands between the agent and the data, the role is declared at schema time and **binding**: dbt requires a `type` on a dimension and an `agg` on a measure, Cube fails a grouped query that leaves a measure unaggregated, LookML's declaration decides which clause a field may occupy, and Denodo's metric views admit a metric only through `EVALUATE_METRIC` — never in `GROUP BY` or `WHERE`, and never joined to another view. Where none does, the same vocabulary is offered as **optional annotation** the author may skip — Snowflake's four classifications, Databricks' metric views, Wren's cube-only split. Google runs both at once, which is what removes lineage as the explanation: LookML binds and BigQuery's authored context does not classify at all, one vendor, one API, one model. So the entailment is that **binding follows from composing, and composing follows from owning a runtime to compose into** — a vendor that owns the engine can honour a declared role, and one that hands SQL to somebody else's DBMS cannot.

Two consequences worth stating rather than implying. The distinctive QUVI position is not that the role goes undeclared but that the catalog **declines to represent it at all**, so it cannot be honoured even where an author wants it — and it is not a two-way split being declined: filter fields, parameters and segments mean what these systems require is *a declared query role*, of which metric-vs-dimension is only the main axis.

The second consequence is where the refusal's real boundary sits, and it is narrower than the refusal's usual phrasing suggests. *"This measure must never be summed across time"* (dbt's `non_additive_dimension`) arrives dressed as role vocabulary — it is declared on a measure, in a modeling layer, beside the role declarations — and it is not role vocabulary. QUVI states that fact directly, on the semantic column, as a property of the value (see `docs/spec/semantic_layer.md`), and concedes nothing of the refusal in doing so: **what the refusal is about is the query role, not schema-time declaration as such.** A declaration survives the refusal when it passes two tests — its answer does not flip with the question being asked, and nothing on the query path consumes it. Additivity passes both; a measure/dimension label passes neither. So the position is narrower and more defensible than "we declare nothing": the catalog declines to tell the agent what a column is *for*, and remains free to record what is *true* of it. The price that survives is the one the remaining items carry — a column's query role is still absent, and the checks that would want it are still left to the model. That trade is held open to measurement rather than closed by principle: whether declaring the query roles would be more accurate than checks made after the SQL is written has not been measured on gold, and if it is, the declaration goes in.

## Raw-SQL agent on a curated catalog

The product's side: `docs/spec/nl2sql_runtime.md`. The claim held here: the composer-free path's external company.

- **Raw-SQL agent on a curated catalog**: agent writes raw SQL directly, no IR layer. Aligns with the "composer-free" path — Databricks Genie's rejection of error-prone text-to-SQL in favor of asset reuse (the product surface is now *Genie Agents*; "Genie Spaces" and "Next-Gen Genie" are retired vendor names a reader will not find in current docs).

## Semantic layer as schema linking

The product's side: `docs/spec/semantic_layer.md`. The claim held here: the description-rich-catalog peers.

- **Semantic layer as schema linking**: domain knowledge externalized into a description-rich catalog, not raw DDL. Aligns with Snowflake Cortex Analyst, Wren MDL, dbt MetricFlow — but without metric/dimension pre-classification.

## Agent-as-author over the same catalog

The product's side: `docs/spec/agent_ops.md`, `docs/spec/mcp_server_forward.md`, `docs/spec/sl_version.md`. The
claim held here: the nearest external equivalent to the dual contract.

- **Agent-as-author over the same catalog**: QuviBot's edit tools target the Semantic Layer the NL2SQL agent reads — a dual contract whose nearest external equivalents split into two mechanisms rather than one. **History-mining**: Snowflake Autopilot derives semantic models from query history — automation of authoring, a pattern QUVI does not follow — nothing is mined from query history, and what reaches the catalog or the gold set is a Suggestion an answering agent left from a conversation and a person applied. **Failure-attribution**: Alation diagnoses a wrong answer down to the metadata gap that caused it, corrects the metadata, and every agent reading that context improves — which is the QuviBot loop, driven by an observed failure rather than by mining. The second is the closer match on *what drives an edit*. On *who may edit and through what*, the nearest are three MCP servers that hand an outside agent what the vendor's own agent reads — the same move as the BOT surface of `docs/spec/mcp_server_forward.md`, none with the same safety contract. ThoughtSpot's Spotter Model tools offer the build-and-edit of the semantic model its composer reads; plan approval and save confirmation are instructions addressed to the calling agent (its server states it cannot tell a confirmed connection from an invented one), and an edit saves onto the model it opened. Google's MCP Toolbox offers create, update and delete of a Conversational Analytics data agent, whose context a SQL-writing agent reads, so it is the closer of the two on *what* is edited; the documented update writes the published context the live agent answers from, and the one server-side control is an operator switch (`readOnly`) that hides the write tools altogether. In both, an edit reaches the answering agent with no person between, where BOT's writes land on a working branch and merge stays a person's decision. Cube's MCP server is the closest on mechanism and parts at the merge: model-file writes land only on a personal dev branch entered through a mandatory `start_data_model_edit`, but committing and merging to the deploy branch are tools the same agent holds. Between the agent and production stand a confirmation on `merge_to_default_branch`, raised only by clients that honour its destructive annotation or support MCP elicitation (where a client declares elicitation the server publishes nothing until a person accepts the form, but the client chooses whether to declare it), a call-time refusal for roles limited to dev branches, and a refusal where the deploy branch takes changes only through a pull request; no tool reverts a merge. A direct commit to the deploy branch by `commit_data_model_changes` is refused unless the deployment turns it on, and where it does, a client without elicitation leaves the tool's own description as the only guard. So a deployment can require a person's pull request, but by default a full model editor's agent still merges. Beyond the role, an admin may disable either publishing tool for every user. Like Google's `readOnly`, that withdraws the tool outright rather than deciding an edit, and it reaches an already connected client within 24 hours at the latest. Note: QuviBot's editing is *operator-driven interactive*, not an autonomous loop.

## Production-usage → gold curation

The product's side: `docs/spec/suggestion.md`, `docs/spec/sql_eval.md`. The claim held here: the history-mining
comparison.

- **Production-usage → gold curation, with the machine's half cut to "it runs"**: gold enters only as a Suggestion the answering agent or the background reader Prospector leaves from a real conversation — question and gold SQL, possibly its own rewrite of what ran — and registers only when a person presses apply and every gold SQL in it runs on that branch; users' signals (saving the answer's SQL, using it as a report dataset) sit in an append-only ledger that only breaks ties among new Eval Cases. Partially addresses the "history mining for self-improvement" gap (cf. Snowflake Autopilot) — though it mines nothing: capture rides the answering agent's own conversation, or Prospector's read of one finished turn, rather than a query-history scan. The split is the citable part: the machine checks only that the gold runs, and whether it is right stays with a person.
