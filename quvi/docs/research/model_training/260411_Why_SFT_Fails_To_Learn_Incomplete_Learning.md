# Why Supervised Fine-Tuning Fails to Learn: A Systematic Study of Incomplete Learning in Large Language Models

**Source** arXiv preprint · 2026-04-11 · [original](https://arxiv.org/abs/2604.10079) · Chao Xue*, Yao Wang* (*equal contribution), Mengqiao Liu, Di Liang†, Xingsheng Han, Peiyang Liu, Xianjie Wu, Chenyao Lu, Lei Jiang, Yu Lu, Haibo Shi, Shuang Liang, Minlong Peng, Flora D. Salim† (†corresponding)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**SFT is the standard method for adapting LLMs to downstream tasks, but even after convergence a failure mode persists in which the model cannot correctly reproduce some of its own training data.** The authors define this as the Incomplete Learning Phenomenon (ILP) and conduct the first systematic study of ILP in LLM fine-tuning. They formalize ILP as the failure to internalize supervised instances during the post-training stage, and demonstrate its universality across multiple model families, domains, and datasets. Through controlled analysis, they identify five recurring causes: (1) absence of prerequisite knowledge in the pre-trained model, (2) conflict between SFT supervision and pre-training knowledge, (3) inconsistency within the SFT data, (4) left-side forgetting during sequential fine-tuning, and (5) insufficient optimization for rare or complex patterns. They introduce a diagnosis-first framework that maps unlearned samples to these causes, and study mitigation strategies as causal interventions. Experiments on Qwen, LLaMA, and OLMo2 show that incomplete learning is widespread and heterogeneous, and that improvements in aggregate metrics can conceal a persistently unlearned subset.

## Progression
- **prev** [Replaying pre-training data improves fine-tuning](260305_Replaying_Pre_Training_Data_Improves_Fine_Tuning.md) · 260305
- **prev** [On Catastrophic Forgetting in Low-Rank Decomposition-Based Parameter-Efficient Fine-Tuning](260310_Catastrophic_Forgetting_Low_Rank_PEFT.md) · 260310
- **next** [Why Fine-Tuning Encourages Hallucinations and How to Fix It](260416_Why_Fine_Tuning_Encourages_Hallucinations_And_How_To_Fix_It.md) · 260416
- **next** [A Mechanistic Investigation of Supervised Fine Tuning](260512_Paper_Mechanistic_Investigation_Supervised_Fine_Tuning.md) · 260512
- **next** [Towards Mechanistically Understanding Why Memorized Knowledge Fails to Generalize in Large Language Model Finetuning](260709_Paper_Towards_Mechanistically_Understanding_Why_Memorized_Knowledge_Fails_To_Generalize_In_Large_Language_Model_Finetuning.md) · 260709 — Behavior-level SFT failure taxonomy given a mechanistic locus: representation present but mis-routed
- **see also** [A Close Look At World Model Recovery In Supervised Fine-Tuned LLM Planners](260602_A_Close_Look_At_World_Model_Recovery_In_Supervised_Fine_Tuned_LLM_Planners.md) · 260602 · [Attention Amnesia in Hybrid LLMs: When CoT Fine-Tuning Breaks Long-Range Recall, and How to Fix It](260609_Paper_Attention_Amnesia_In_Hybrid_LLMs_When_CoT_Fine_Tuning_Breaks_Long_Range_Recall.md) · 260609
