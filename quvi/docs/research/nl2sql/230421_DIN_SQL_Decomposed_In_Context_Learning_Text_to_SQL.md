# DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction

**Source** NeurIPS 2023 · 2023-04-21 · [original](https://arxiv.org/abs/2304.11015) · Mohammadreza Pourreza, Davood Rafiei (University of Alberta)
**Difficulty** L2 · **Verdict** CORE

## Abstract

The paper that established the **task decomposition** paradigm for LLM-based text-to-SQL. **It extends [RESDSQL(230212)](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md)'s fine-tuning-based separation of schema linking and skeleton parsing into a 4-module ICL decomposition, achieving Spider 79.9% → 85.3% (+5.4pp) with GPT-4 prompting alone and no training.** It decomposes SQL generation into four sub-modules — schema linking, difficulty classification, SQL generation, self-correction — achieving **85.3%** EX on Spider test with GPT-4, surpassing the prior SOTA (79.9%) by 5.4pp. It became the archetype of decomposition-based approaches such as DTS-SQL and CHASE-SQL.

## Progression
- **prev** [RESDSQL: Decoupling Schema Linking and Skeleton Parsing for Text-to-SQL](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) · 230212
- **prev** [Natural SQL: Making SQL Easier to Infer from Natural Language Specifications (NatSQL)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) · 210911 — DIN-SQL builds on NatSQL's simplified intermediate representation
- **next** [ZAS-SQL: Distilling Rules from Failures for Zero-Shot Text-to-SQL](260606_Paper_ZAS_SQL_Distilling_Rules_From_Failures_For_Zero_Shot_Text_To_SQL.md) · 260606 — few-shot baseline (Spider 85.3%) — a new prose edge from linkification
- **next** [C3: Zero-shot Text-to-SQL with ChatGPT](230714_C3_Zero_Shot_Text_to_SQL_With_ChatGPT.md) · 230714
- **next** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **next** [ACT-SQL: In-Context Learning for Text-to-SQL with Automatically-Generated Chain-of-Thought](231026_ACT_SQL_Auto_CoT_Text_to_SQL.md) · 231026
- **next** [PET-SQL: A Prompt-Enhanced Two-Round Refinement of Text-to-SQL with Cross-consistency](240313_PET_SQL_Prompt_Enhanced_Two_Round_Refinement_Text_to_SQL.md) · 240313
- **next** [SteinerSQL: Graph-Guided Mathematical Reasoning for Text-to-SQL Generation](250923_SteinerSQL_Graph_Guided_Mathematical_Reasoning.md) · 250923 — decomposition lineage: heuristic table selection -> mathematical decomposition + formally optimal table linkage
- **next** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830
- **next** [E-SQL: Direct Schema Linking via Question Enrichment in Text-to-SQL](240925_E_SQL_Direct_Schema_Linking_Question_Enrichment.md) · 240925 — differentiation: DIN-SQL separate schema-linking module vs E-SQL direct schema injection into the question
- **next** [Solid-SQL: Enhanced Schema-linking based In-context Learning for Robust Text-to-SQL](241217_Solid_SQL_Enhanced_Schema_Linking_ICL_Robust_Text_to_SQL.md) · 241217 — named in Solid-SQL differentiation table: decomposition without adversarial robustness
- **next** [MAC-SQL: A Multi-Agent Collaborative Framework for Text-to-SQL](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) · 231218 — NL-1: MAC-SQL splits DIN-SQL's 4 single-model modules into 3 independent agents
- **next** [The Dawn of Natural Language to SQL: Are We Fully Ready? (NL2SQL360)](240603_NL2SQL360_Dawn_Natural_Language_to_SQL.md) · 240603 — NL2SQL360 derives SuperSQL by combination search over methods DIN-SQL proposed as a single pipeline
- **next** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130 — Defog production guide positions itself against the Spider-accuracy era DIN-SQL established
- **next** [MAGIC: Generating Self-Correction Guideline for In-Context Text-to-SQL](240618_MAGIC_Generating_Self_Correction_Guideline_For_In_Context_Text_to_SQL.md) · 240618 — MAGIC auto-generates the self-correction guideline DIN-SQL hand-designed as a fixed prompt
- **next** [CHESS: Contextual Harnessing for Efficient SQL Synthesis](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md) · 240527 — CHESS differentiation: DIN-SQL's 4-module sequential decomposition vs CHESS's tool-based agent for large-scale DBs
- **peer** [Large Language Models are Versatile Decomposers: Decompose Evidence and Questions for Table-based Reasoning](230131_Paper_Large_Language_Models_Are_Versatile_Decomposers_Decompose_Evidence_And_Questions_For_Table_Based_Reasoning.md) · 230131
