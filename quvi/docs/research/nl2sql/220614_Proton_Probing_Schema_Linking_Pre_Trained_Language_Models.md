# Proton: Probing Schema Linking Information from Pre-trained Language Models for Text-to-SQL Parsing

**Source** KDD 2022 · 2022-06-28 · [original](https://arxiv.org/abs/2206.14017) · Lihan Wang, Bowen Qin, Min Yang (**Shenzhen Institute of Advanced Technology, CAS**) · Binyuan Hui, Bowen Li, Binhua Li, Jian Sun, Fei Huang, Luo Si, Yongbin Li (**Alibaba Group**) · Bailin Wang (**MIT**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

In text-to-SQL, schema linking is the key step of accurately recognizing column/table mentions for an unseen DB, but it traditionally relied on rule-based string matching and thus failed when surface forms differed.
**Going one step beyond [RASAT (220514)](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md), which explicitly injected relational structure into the PLM, Proton proves via unsupervised probing that schema linking information is already implicitly embedded in the PLM's hidden states.**
Proton discovers that schema linking information is already embedded in the hidden states of a pre-trained language model (PLM) and proposes a framework that extracts it via **Poincare distance-based unsupervised probing**. Without additional parameters, the probed relations are supplied to a graph-based parser **alongside — not instead of — the conventional handcrafted rule relations**: *"The induced relations, along with the commonly-used heuristic relations extracted with handcrafted rules, are then utilized by a graph-based text-to-SQL parser."* It claims new SOTA on **three benchmarks: Spider, Spider-SYN, and Spider-DK** (SParC and CoSQL are not evaluated). This finding shows a PLM implicitly encodes schema-question correspondence that rule-based matching cannot reach.

## Progression
This paper is the closing of the **NL-PreLLM-Graph** progression — at the point the graph-encoding era is winding down, it sums up the era's significance with a *probing* proof that PLMs implicitly learn schema linking. Same-line peers (chronological):
- [IRNet (190520)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) — origin
- [IGSQL (201105)](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) — context-dependent
- [LGESQL (210601)](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) — line graph edge
- [SADGA (211101)](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) — dual graph cross-aggregation
- [RASAT (220514)](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) — relational seq2seq integration

This paper's conclusion ("schema linking is implicitly present in the PLM") leads into the claim of [Distillery (240814)](240814_Distillery_Death_of_Schema_Linking.md) (NL-9 Order 4) that "schema linking is unnecessary for LLMs."

- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **prev** [IGSQL: Database Schema Interaction Graph Based Neural Model for Context-Dependent Text-to-SQL Generation](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) · 201105
- **prev** [LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) · 210602
- **prev** [SADGA: Structure-Aware Dual Graph Aggregation Network for Text-to-SQL](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) · 211101
- **prev** [RASAT: Integrating Relational Structures into Pretrained Seq2Seq Model for Text-to-SQL](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) · 220514
- **prev** [RAT-SQL: Relation-Aware Schema Encoding and Linking for Text-to-SQL Parsers](191110_RAT_SQL_Relation_Aware_Schema_Encoding_And_Linking.md) · 191110
- **prev** [GraPPa: Grammar-Augmented Pre-Training for Table Semantic Parsing](200929_GraPPa_Grammar_Augmented_Pre_Training_Table_Semantic_Parsing.md) · 200929
- **next** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814
- **next** [AttnLink: Turning Attention into Schema Links for Text-to-SQL](260801_Paper_AttnLink_Turning_Attention_Into_Schema_Links_For_Text_To_SQL.md) · 260801 — reads attention directly instead of training a probe over representations
