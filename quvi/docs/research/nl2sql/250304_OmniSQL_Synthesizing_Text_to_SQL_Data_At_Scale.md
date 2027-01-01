# OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale

**Source** arXiv · 2025-03-04 · [original](https://arxiv.org/abs/2503.02240) · Haoyang Li, Shang Wu, Xiaokang Zhang, Xinmei Huang, Jing Zhang, Fuxin Jiang, Shuai Wang, Tieying Zhang, Jianjun Chen, Rui Shi, Hong Chen, Cuiping Li
**Difficulty** L2 · **Verdict** CORE

## Abstract
To address the scale and diversity limitations of existing Text-to-SQL training data, this paper proposes a large-scale synthesis framework. It generates **SynSQL-2.5M** — "the first million-scale text-to-SQL dataset", 2,544,390 samples over 16,583 synthetic DBs, each sample a ⟨database, SQL, question, CoT solution⟩ quadruple — and the **OmniSQL** models (7B/14B/32B) trained on it. Across **nine** evaluation datasets OmniSQL matches or surpasses leading closed- and open-source LLMs including GPT-4o and DeepSeek-V3 despite far smaller size. The motivation is explicitly deployment-shaped: prompting methods "depend on closed-source LLMs, which are expensive, raise privacy concerns, and lack customization," while fine-tuning methods generalize poorly for want of training-data coverage. Code, dataset, and models are all released.

## Progression
- **prev** [SQLCoder 2: Technical Insights for Fine-Tuning and Dataset Generation](240201_blog_defog_sqlcoder2_technical_details.md) · 240201
- **next** [AGRO-SQL: Agentic GRPO with High-Fidelity Data Synthesis](251229_AGRO_SQL_Agentic_GRPO_With_Data_Synthesis.md) · 251229
- **next** [BAR-SQL: Boundary-Aware NL2SQL](260115_BAR_SQL_Boundary_Aware_NL2SQL.md) · 260115
- **next** [Business Logic-Driven Text-to-SQL Data Synthesis](260120_Business_Logic_Driven_Text_to_SQL_Data_Synthesis.md) · 260120
- **next** [RingSQL: Generating Synthetic Data with Schema-Independent Templates for Text-to-SQL Reasoning Models](260109_RingSQL_Schema_Independent_Templates.md) · 260109
- **next** [RetrySQL: text-to-SQL training with retry data for self-correcting query generation](250703_RetrySQL_Text_to_SQL_Training_With_Retry_Data.md) · 250703 — clean SynSQL-2.5M synthesis vs deliberate error insertion for robustness
- **next** [SLM-SQL: An Exploration of Small Language Models for Text-to-SQL](250730_SLM_SQL_Exploration_Small_Language_Models_Text_to_SQL.md) · 250730 — same SynSQL-2.5M base, re-derived (Think-916K / Merge-Think-310K) for the 0.5-1.5B regime
- **next** [SQaLe: A Large Text-to-SQL Corpus Grounded in Real Schemas](251216_SQaLe_Large_Text_to_SQL_Corpus.md) · 251216 — SQaLe differentiates against OmniSQL/SynSQL-2.5M by name (real-schema realism vs synthetic-DB diversity, 8.2x schema count)
- **next** [EvolSQL: Structure-Aware Evolution for Scalable Text-to-SQL Data Synthesis](260108_EvolSQL_Structure_Aware_Evolution.md) · 260108 — EvolSQL benchmarks against OmniSQL-7B/SynSQL-2.5M by name, BIRD dev 65.1 vs 63.9 at 1/18 the data
- **next** [SemanticAgent: A Semantics-Aware Framework for Text-to-SQL Data Synthesis](260423_SemanticAgent_Semantics_Aware_Text_to_SQL_Data_Synthesis.md) · 260423 — SemanticAgent names OmniSQL (250304) as the origin of the synthesis progression in its Abstract (unlinked text mention)
- **next** [PaVeRL-SQL: Partial-Match Rewards and Verbal RL for Text-to-SQL](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) · 250907 — PaVeRL-SQL trains its CoT RL pipeline on an OmniSQL-7B base and uses it as baseline
- **next** [SQL-Zero: Self-Evolving Text-to-SQL](../model_training/260904_Paper_SQL_Zero_Self_Evolving_Text_To_SQL.md) · 260904 — synthetic text-to-SQL data at scale; SQL-Zero replaces the fixed generator with a GRPO-trained challenger co-evolving with the solver
- **next** [TSSDA: An Autonomous Agent for Constructing a Time-Series Text-to-SQL Benchmark](261101_Paper_TSSDA_Autonomous_Agent_Constructing_Time_Series_Text_to_SQL_Benchmark.md) · 261101 — OmniSQL's instruction-guided synthesis is the relational approach TSSDA calls not autonomous enough for time-series SQL
- **see also** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118
