# SemanticAgent: A Semantics-Aware Framework for Text-to-SQL Data Synthesis

**Source** arXiv preprint (cs.AI) · 2026-04-23 · [original](https://arxiv.org/abs/2604.21414) · Qiang Gao†, Zhenping Li†, Anqi Zhuo, Yingxiao Zhao, Ruifang Zhao, Weibo Geng, Xiaosong Li (Center of Information Research, **Academy of Military Science**, Beijing; Zhuo also USTB). †equal contribution
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/lizhenping/SemanticSQL-Agent
> **Provenance.** Written from the abstract ("Specific figures are not disclosed at the abstract level"); the full text is at `arxiv.org/html/2604.21414v1` with ten tables, a scaling study, and a four-item limitations paragraph. The abstract's "consistently outperforms … under semantic-quality evaluation" **does not survive the tables**.

## Abstract

**In the synthetic-data progression of ["OmniSQL" (250304)](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · ["EvolSQL" (260108)](260108_EvolSQL_Structure_Aware_Evolution.md) · ["RingSQL" (260109)](260109_RingSQL_Schema_Independent_Templates.md), this work attempts the next step with semantic-agent-based data synthesis.**

Existing text-to-SQL synthesis pipelines have a limitation: they conflate executability with semantic validity. Syntactic checks and execution-based validation cannot filter out queries that execute successfully but violate DB semantics. SemanticAgent restructures synthesis into three modules — analyzer, synthesizer, and verifier — turning validation into a traceable reasoning process via a three-stage protocol of semantic analysis → stepwise synthesis → diagnostic refinement. The synthetic data consistently outperforms existing synthesis methods on semantic-quality evaluation, and in particular leads to improved fine-tuning performance on semantically demanding downstream benchmarks.

## Progression
- **prev** [EvolSQL: Structure-Aware Evolution for Scalable Text-to-SQL Data Synthesis](260108_EvolSQL_Structure_Aware_Evolution.md) · 260108
- **prev** [RingSQL: Generating Synthetic Data with Schema-Independent Templates for Text-to-SQL Reasoning Models](260109_RingSQL_Schema_Independent_Templates.md) · 260109
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304 — SemanticAgent names OmniSQL (250304) as the origin of the synthesis progression in its Abstract (unlinked text mention)
- **next** [SQL-Zero: Self-Evolving Text-to-SQL](../model_training/260904_Paper_SQL_Zero_Self_Evolving_Text_To_SQL.md) · 260904 — semantics-aware synthesis; SQL-Zero drops annotated seeds entirely, execution is the only oracle
