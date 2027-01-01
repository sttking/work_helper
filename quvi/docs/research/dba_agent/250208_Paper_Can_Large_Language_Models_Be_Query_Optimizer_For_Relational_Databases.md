# Can Large Language Models Be Query Optimizer for Relational Databases?

**Source** SIGMOD 2026 (PACMMOD 3(6), Article 306) · 2025-02-08 · [original](https://arxiv.org/abs/2502.05562) · Jie Tan, Kangfei Zhao, Rui Li, Hong Cheng, Helen Meng (The Chinese University of Hong Kong), Jeffrey Xu Yu (HKUST (Guangzhou)), Chengzhi Piao (Hong Kong Baptist University), Deli Zhao, Yu Rong (DAMO Academy, Alibaba Group / Hupan Lab)
**Difficulty** L3 · **Verdict** CORE
**Source access**: full text read in arXiv v1 and in the SIGMOD version of record ([10.1145/3769771](https://doi.org/10.1145/3769771)); the Abstract follows the latter, which adds the Lero baseline, end-to-end latency and large-JOB experiments that arXiv v1 lacks.

## Abstract

LLM-QO treats query optimization as **autoregressive generation**: a fine-tuned LLM emits the physical plan (join order plus the join operator at each step) directly, with no plan enumeration and no cost model. The plan is forced onto PostgreSQL through pg_hint_plan. Its data recipe, **QInstruct**, prompts with the SQL, per-column `[min, max, distinct]` statistics and a one-shot demonstration from the same query template. The target plan is written as a step-by-step "planning path" followed by a bracket sequence. Training plans come from several optimizers (PostgreSQL 12.4, Oracle 23.0) and are **chosen by measured runtime, not estimated cost**; the authors report that cost-selected plans made the model worse. Stage one (Qit) fine-tunes the model to imitate the fastest plan among those optimizers. Stage two (Qdpo) applies DPO to pairs of that fastest plan against any plan it beats by the threshold `t*/t_i < r0` (default `r0` = 0.95).

With Llama3-8B (LoRA), average execution time falls to **91.4%, 94.4% and 31.3% of PostgreSQL's** on IMDB, JOB-light and DSB. That beats Bao, HybridQO and Lero on the mean, and every in-distribution plan is valid. The scope is narrow: SPJ queries, three join operators plus SeqScan, one static database. Test queries share templates with the training queries. On unseen templates Qit still beats PostgreSQL, but Qdpo trained on those templates produces many invalid plans. Few-shot prompting without fine-tuning leaves 38.5% of DSB plans invalid. **End-to-end, counting inference time, Bao still wins on DSB**: 64% of DSB queries gain 2.62× just from disabling NestLoopJoin, a hint Bao already applies.

**Engine-bound**: the lever is PostgreSQL's hint grammar and operator set, and the model is trained per database instance. **Transfers**: picking teacher plans by measured runtime, and distilling several engines' optimizers into one model (adding DB2's plans fixed a template where DB2 was fastest).

## Progression
- **next** [SEFRQO: A Self-Evolving Fine-Tuned RAG-Based Query Optimizer](250824_Paper_SEFRQO_A_Self_Evolving_Fine_Tuned_RAG_Based_Query_Optimizer.md) · 250824 — same pg_hint_plan lever and runtime-chosen targets; SEFRQO replaces imitation plus DPO with GRPO on measured speedup and retrieves each query's best hint so far
- **next** [Gen-DBA: Generative Database Agents](260123_Paper_Gen_DBA_Generative_Database_Agents.md) · 260123 — same plan-as-generation framing forced through hints on JOB; Gen-DBA folds plan choice into one 4B generalist with cardinality estimation and layout behind a tool harness
- **see also** [ReGenSQL: A Hybrid Query Rewrite Framework with Genetic Improvement and Large Language Models](261202_Paper_ReGenSQL_A_Hybrid_Query_Rewrite_Framework_With_Genetic_Improvement_And_Large_Language_Models.md) · 261202
