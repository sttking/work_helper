# Can AI Agents Answer Your Data Questions? A Benchmark for Data Agents

**Source** arXiv preprint · 2026-03-21 · [original](https://arxiv.org/abs/2603.20576) · Ruiying Ma†, Shreya Shankar†, Yiming Lin, Sepanta Zeighami, Aditya G. Parameswaran (**UC Berkeley**); Ruiqi Chen (**University of Washington**); Rajoshi Ghosh, Abhinav Gupta, Anushrut Gupta, Tanmai Gopal (**Hasura PromptQL**) — † equal contribution
**Difficulty** L3 · **Verdict** CORE
⚠️ **Four of ten authors are from Hasura PromptQL, and §3.4 is a case study of Hasura's own commercial product.** The paper is explicit about this ("a production data agent built by the Hasura PromptQL co-authors"), and the formative study draws on PromptQL's enterprise customers. This does not invalidate the benchmark — ground truth is deterministic and author-verified — but any citation of its PromptQL-beats-baseline result should carry the affiliation.

## Abstract

**[Whereas the NL-15 evaluation family up through SQLHD (251224)](251224_SQLHD_Hallucination_Detection_Metamorphic_Testing.md) analyzed single-SQL-output quality along various axes, DAB extends to an ELT-pipeline-aware evaluation axis with 54 queries across 12 datasets / 9 domains / 4 DBMS, establishing an industrial data-agent evaluation standard on which even frontier Gemini-3-Pro reaches only 38% pass@1.**

Across enterprises, users increasingly rely on AI agents to query data through natural language, yet building reliable data agents remains hard. This is because real data is distributed across multiple heterogeneous database systems, referenced inconsistently, and buried in unstructured text. Existing benchmarks address only individual pieces of this problem (e.g., translating natural-language questions into SQL queries, or answering questions over small tables provided in context) and do not evaluate the full pipeline of integrating, transforming, and analyzing data across multiple database systems. To address this gap, we present the Data Agent Benchmark (DAB), based on a formative study of enterprise data-agent workloads across 6 industries. DAB consists of 54 queries spanning 12 datasets, 9 domains, and 4 DBMS. On DAB, the best-performing frontier model (Gemini-3-Pro) achieved only 38% pass@1 accuracy; the paper provides benchmark results for 5 frontier LLMs, a failure-mode analysis, and takeaways for future data-agent development.

## Progression
- **prev** [SQLHD: Hallucination Detection via Two-Stage Metamorphic Testing](251224_SQLHD_Hallucination_Detection_Metamorphic_Testing.md) · 251224 — extends the NL-15 eval family
- **next** [SQLStructEval: Structural Evaluation of LLM Text-to-SQL Generation](260408_SQLStructEval_Structural_Evaluation_LLM_Text_to_SQL.md) · 260408
- **next** [Building a better data agent benchmark](260415_Blog_Building_A_Better_Data_Agent_Benchmark.md) · 260415
- **peer** [AvalancheBench: Evaluating Enterprise Data Agents Through Latent World Recovery](260522_Paper_AvalancheBench_Evaluating_Enterprise_Data_Agents_Latent_World_Recovery.md) · 260522 · [Evaluating LLMs in Database Scenarios: A Lifecycle Benchmark for Assessing Their Potential in Core Database Tasks](260804_Paper_Evaluating_LLMs_In_Database_Scenarios_A_Lifecycle_Benchmark.md) · 260804
