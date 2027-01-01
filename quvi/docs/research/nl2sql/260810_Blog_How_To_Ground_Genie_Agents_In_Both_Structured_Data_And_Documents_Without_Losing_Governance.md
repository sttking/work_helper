# How to ground Genie Agents in both structured data and documents without losing governance

**Source** Databricks · 2026-08-10 · [original](https://www.databricks.com/blog/how-ground-genie-agents-both-structured-data-and-documents-without-losing-governance) · Doyoung Jung (Databricks)
**Difficulty** L2 · **Verdict** KEEP

## Summary

- Genie Agents run with the end user's credentials, so Unity Catalog rather than the model is the security boundary and no prompt can widen it.
- Structured data is governed in four layers — object privileges, ABAC governed tags, row filters, and column masks as query-time SQL UDFs — with tag-then-policy replacing per-table masking.
- Unstructured knowledge is bounded by the Volume, the smallest grantable unit, which forces one audience per volume and therefore one agent per audience.

## Progression
This attaches to the "Enterprise platform strategy" Databricks Genie line in [nl2sql/AGENTS.md](AGENTS.md) and bridges it to NL-EntEval's permission-scoped-visibility tail. The nearest prior is [Introducing Genie One, Genie Agents, and Genie Ontology](260616_Blog_Introducing_Genie_One_Genie_Agents_And_Genie_Ontology.md) (inbound 11), which announced unstructured grounding without stating its permission consequence; the Unity-Catalog-as-enforcement-boundary thesis it rests on was already established on the platform side. As the *n*th Genie installment its governance thesis is same-org repetition, capping it at **KEEP**, and its one claim-level delta — volume granularity forcing per-audience agent fan-out, plus "validate by impersonation, not by policy inspection" — is a natural extension on a dense line (6+ Genie installments, two neighbours at double-digit inbound). It complements the enforcement-mechanism camp of [GRID](260711_Paper_GRID_Grammar_Railed_Decoding_For_Enterprise_SQL_Generation.md) and [PCC-SQL](260714_Paper_Policy_Conditioned_Constrained_Decoding_For_Column_Level_Access_Control_In_Text_To_SQL.md) by showing that the platform's answer sits at the **catalog**, not the decoder.

- **prev** [Introducing Genie One, Genie Agents, and Genie Ontology](260616_Blog_Introducing_Genie_One_Genie_Agents_And_Genie_Ontology.md) · 260616 — States the permission consequence of the unstructured grounding that post announced
- **rival** [Policy-Conditioned Constrained Decoding for Column-Level Access Control in Text-to-SQL](260714_Paper_Policy_Conditioned_Constrained_Decoding_For_Column_Level_Access_Control_In_Text_To_SQL.md) · 260714 — Enforcement at the catalog vs at the decoder
- **rival** [GRID: Grammar-Railed Decoding for Enterprise SQL Generation](260711_Paper_GRID_Grammar_Railed_Decoding_For_Enterprise_SQL_Generation.md) · 260711 — Platform-layer governance vs decoder-layer railing
