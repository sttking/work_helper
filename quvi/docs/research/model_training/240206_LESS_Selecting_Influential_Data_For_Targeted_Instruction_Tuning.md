# LESS: Selecting Influential Data for Targeted Instruction Tuning

**Source** ICML 2024 · 2024-02-06 · [original](https://arxiv.org/abs/2402.04333) · Mengzhou Xia, Sadhika Malladi, Suchin Gururangan, Sanjeev Arora, Danqi Chen (Princeton University, University of Washington)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**On the foundation laid by [Self-Instruct (221220)](221220_Self_Instruct_Aligning_LMs_With_Self_Generated_Instructions.md) — which auto-generated 52K instructions for $600 of API cost, sharply lowering the cost of producing instruction-tuning data — LESS pushes the MT(paper)-4 progression one step further by making the selection stage efficient, so that selecting just 5% from the large generated pool surpasses training on the full set.**

This paper proposes **LESS** (**Low-rank gradiEnt Similarity Search**), an algorithm that efficiently selects the training data relevant to developing a specific capability from a large instruction-tuning dataset. Instead of using the full dataset, it constructs **gradient-based low-dimensional features** and selects data based on similarity to a few few-shot demonstrations. Key finding: training on just the selected 5% **"can often outperform"** training on the full data — concretely, in **5 of 9 task×model combinations** — and shows strong transferability across model sizes and families. This challenges the conventional wisdom that "more data is always better," without claiming a universal win.

## Progression
- **prev** [Self-Instruct: Aligning Language Models with Self-Generated Instructions](221220_Self_Instruct_Aligning_LMs_With_Self_Generated_Instructions.md) · 221220
- **next** [The Hierarchy of Needs for Training Dataset Development](241015_blog_hierarchy_of_needs_training_dataset_development.md) · 241015
- **next** [SUPERNOVA: Eliciting General Reasoning in LLMs with Reinforcement Learning on Natural Instructions](260409_SUPERNOVA_Eliciting_General_Reasoning_LLMs_Reinforcement_Learning_Natural_Instructions.md) · 260409
- **next** [Analyzing the Effect of Noise in LLM Fine-tuning](260414_Analyzing_Effect_Of_Noise_In_LLM_Fine_Tuning.md) · 260414
- **next** [Unified Data Selection for LLM Reasoning](260521_Paper_Unified_Data_Selection_LLM_Reasoning.md) · 260521 — Unified Data Selection replaces LESS gradient-influence with single-forward-pass entropy
- **next** [Magpie: Alignment Data Synthesis from Scratch](240612_Magpie_Alignment_Data_Synthesis_From_Scratch.md) · 240612 — LESS selects from existing data; Magpie generates it from scratch (LESS can further select Magpie output)
- **next** [Let Training Guide Selection: Online Synthetic Data Filtering via Real-Anchored Utility](260924_Paper_Let_Training_Guide_Selection_Online_Synthetic_Data_Filtering_Via_Real_Anchored_Utility.md) · 260924 — gradient-alignment selection moved from an offline pass against a held-out target set to online filtering anchored on real training gradients
