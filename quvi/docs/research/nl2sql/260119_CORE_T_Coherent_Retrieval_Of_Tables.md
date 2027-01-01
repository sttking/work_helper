# CORE-T: COherent REtrieval of Tables for Text-to-SQL

**Source** arXiv · 2026-01-19 · [original](https://arxiv.org/abs/2601.13111) · Hassan Soliman, Iryna Gurevych (**UKP Lab, TU Darmstadt & ATHENE**) · Vivek Gupta (**Arizona State University**) · Dan Roth (**University of Pennsylvania**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

In Text-to-SQL requiring multi-table joins, table retrieval in an **open-book setting** (a large pool mixing tables from many DBs) is a key bottleneck. **[AutoLink(251121)](251121_AutoLink_Autonomous_Schema_Exploration_For_Scalable_Schema_Linking.md) achieved 97.4% recall on large schemas via agent-based iterative exploration, but it did not address the scenario of retrieving from a table pool without DB identifiers in an open-book setting.** Existing methods either depend on DB identifiers or are costly, being MIP-based (Mixed-Integer Programming). **CORE-T** is a training-free framework that enriches tables with LLM-generated **purpose metadata**, precomputes a **table-compatibility cache**, and then selects an optimal table set via dense retrieval + a single-LLM-call coherence selection + additive adjustment. The paper's headline claims are table-selection F1 "**by up to 22.7 points**" (that maximum is on **Spider with the Qwen selector**, not BIRD), "**up to 42% fewer tables**", execution-accuracy gains of "**5.0 points on Bird and 6.9 points on MMQA**", and **4–5×** fewer tokens than LLM-intensive baselines.

## Progression
- **prev** [AutoLink: Autonomous Schema Exploration for Scalable Schema Linking](251121_AutoLink_Autonomous_Schema_Exploration_For_Scalable_Schema_Linking.md) · 251121
- **prev** [Schema-R1: A Reasoning Training Approach for Schema Linking](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) · 250613
- **prev** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929 — upstream relocation: Agentar assumes tables given, CORE-T improves the table-retrieval stage before generation
- **prev** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814 — CORE-T's coherent table retrieval is a direct rebuttal of Distillery's 'schema linking is dead' claim on large schemas
- **prev** [MMQA: Evaluating LLMs with Multi-Table Multi-Hop Complex Questions](250424_Paper_MMQA_Evaluating_LLMs_With_Multi_Table_Multi_Hop_Complex_Questions.md) · 250424 — CORE-T reports +6.9 execution accuracy on MMQA; joinability-aware table selection
- **next** [Retrieve Only Relevant Tables Whether Few or Many: Adaptive Table Retrieval Method](260520_Paper_Retrieve_Only_Relevant_Tables_Adaptive_Table_Retrieval.md) · 260520 — Specialized table retrieval: training-free coherence (CORE-T) → learned adaptive variable-k (ATR)
- **next** [EviLink: Multi-Path Schema Linking with Uncertainty-Guided Evidence Acquisition for Large-Scale Text-to-SQL](260528_EviLink_Multi_Path_Schema_Linking_Uncertainty_Guided_Evidence_Acquisition.md) · 260528
- **next** [GRAFT: Graph-Matched Retrieval and Fusion of Tables in Data Lakes](260714_Paper_GRAFT_Graph_Matched_Retrieval_And_Fusion_Of_Tables_In_Data_Lakes.md) · 260714 — set-level coherence as a learned log-det objective rather than an LLM compatibility judgment
- **rival** [Finding the Right Tables and Columns: A Benchmark and Corpus-Adaptive Embeddings for SQL Schema Retrieval](260714_Paper_Finding_The_Right_Tables_And_Columns_Benchmark_Corpus_Adaptive_Embeddings_SQL_Schema_Retrieval.md) · 260714 — trained corpus-adaptive retrieval vs training-free LLM coherence selection
