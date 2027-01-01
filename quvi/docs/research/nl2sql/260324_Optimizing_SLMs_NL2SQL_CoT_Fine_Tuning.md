# Optimizing Small Language Models for NL2SQL via Chain-of-Thought Fine-Tuning

**Source** arXiv · 2026-03-24 · [original](https://arxiv.org/abs/2603.22942) · Anshul Solanki, Koushik Chakraborty, Navneet Kamboj, Sanchit Latawa
**Difficulty** L2 · **Verdict** CORE

## Abstract

NL2SQL remains a central challenge for enterprise data democratization. Large LLMs such as Gemini 2.5 show impressive zero-shot performance, but their high inference cost limits large-scale deployment. This paper explores the effect of NL2SQL fine-tuning on both large and small language models and uncovers a **counter-intuitive scaling phenomenon**. Fine-tuning a large model (Gemini 2.5 Flash/Lite) on a standard dataset yields marginal returns and causes overfitting on complex queries, whereas a small model (Qwen) shows a meaningful performance gain. Fine-tuning improved the small-model baseline from 36% to 45%, and adding Chain-of-Thought (CoT) reasoning to the dataset raised accuracy to **54.5%**. While it does not reach large-model accuracy, it shows that — together with cost savings and reduced inference latency — it approaches a production-grade level that meets business-critical performance.

## Progression
- **next** [Schema on the Inside: A Two-Phase Fine-Tuning Method for High-Efficiency Text-to-SQL at Scale](260325_Schema_On_The_Inside_Two_Phase_Fine_Tuning_Text_to_SQL.md) · 260325
- **next** [Value-grounded schema-graph reasoning for auditable Text-to-SQL in electronic medical records](261127_Paper_Value_Grounded_Schema_Graph_Reasoning_For_Auditable_Text_To_SQL_In_Electronic_Medical_Records.md) · 261127 — CoT traces distilled into a small model raised its accuracy there; here explicit CoT costs a 1.5B student accuracy until value-grounded evidence is added
- **next** [From ICL to SFT: Rethinking Workload-Adapted Enterprise NL-to-SQL with Fine-Tuned SLMs](../model_training/261212_Paper_From_ICL_To_SFT_Rethinking_Workload_Adapted_Enterprise_NL_To_SQL_With_Fine_Tuned_SLMs.md) · 261212 — fine-tunes a small NL2SQL model with no workload log and no ICL arm; this pits a QLoRA SLM against retrieved few-shot Gemini 2.5-flash per database
- **rival** [Rethinking Chain-of-Thought Supervision in Cross-Domain Text-to-SQL](260718_Paper_Rethinking_Chain_Of_Thought_Supervision_Cross_Domain_Text_To_SQL.md) · 260718 — pro-CoT-distillation vs help-or-hinder audit
- **rival** [Your Fine-Tuned Model Is Tech Debt: A 50x ROI House of Cards](../model_training/260820_Blog_Your_Fine_Tuned_Model_Is_Tech_Debt_A_50x_ROI_House_Of_Cards.md) · 260820 — that paper calls a tuned SLM production-grade because of cost and latency savings; this says per-message cost was the wrong ledger and the latency gain was immaterial
- **peer** [Learning When to Reason for Text-to-SQL via SFT and DPO](260617_Paper_Learning_When_To_Reason_For_Text_To_SQL_Via_SFT_And_DPO.md) · 260617
