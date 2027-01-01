# DuoRAT: Towards Simpler Text-to-SQL Models

**Source** NAACL 2021 · 2020-10-21 · [original](https://arxiv.org/abs/2010.11119) · Torsten Scholak, Raymond Li, Dzmitry Bahdanau, Harm de Vries, Chris Pal (ServiceNow Research / Mila / Polytechnique Montréal)
**Difficulty** L2 · **Verdict** CORE

## Abstract

A model that inherits RAT-SQL's relation-encoding idea while drastically simplifying the architecture. Whereas RAT-SQL is a complex structure combining a separate relation-aware self-attention and a grammar-based decoder, DuoRAT **directly integrates relation information into a Transformer encoder-decoder architecture**, greatly reducing implementation complexity. "Duo" plausibly refers to the fact that, "contrary to RAT-SQL, **both the encoder and the decoder are relation-aware transformers**" — the paper states that property but never glosses the name, so the reading is inference rather than quotation.

On Spider it reaches **68.7 ± 0.7 EM** on the original dev set and **69.9 ± 0.8** on the corrected one, against RAT-SQL's 69.7, while **training three times faster** ("roughly two days compared to six days").

⚠️ **But the simplification is the setup, not the result.** The paper's own abstract states the contribution as an ablation study: "Our experiments confirm the usefulness of some techniques and **point out the redundancy of others, including structural SQL features and features that link the question with the schema**." The stated aim is to "distill the essence of high-performing text-to-SQL systems" because "the high complexity of these models raises the barrier of entry and can slow down text-to-SQL research". It is a **negative-results paper** whose four ablation tables were absent from this document entirely. It did become the foundation for PICARD (2021), and §3.3's grammar-constraining result is visibly that idea's seed.

## Progression
- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **next** [Bridging Textual and Tabular Data for Cross-Domain Text-to-SQL Semantic Parsing (BRIDGE)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) · 201223
