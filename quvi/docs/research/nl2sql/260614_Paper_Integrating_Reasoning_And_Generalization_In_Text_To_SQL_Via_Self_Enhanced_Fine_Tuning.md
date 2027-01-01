# Integrating Reasoning and Generalization in Text-to-SQL via Self-Enhanced Fine-Tuning

**Source** arXiv preprint · 2026-06-14 · [original](https://arxiv.org/abs/2606.15598) · Feng Lyu, Jinfeng Cen, Shucheng Li (Central South University); Sijing Duan (Tsinghua); Hao Wu (Nanjing); Weixu Zhang, Haolun Wu (McGill)
**Difficulty** L2 · **Verdict** KEEP
- **Artifacts**: source code and data at `https://anonymous.4open.science/r/CoTE-SQL`
> **Provenance.** This document previously recorded only the four abstract figures and deferred the rest ("see the table in the paper body"). The full text was available at `arxiv.org/html/2606.15598v1`; all seven tables, the ablation, the parameter sweeps, the efficiency comparison, and the human evaluation are now folded in — along with the **two backbone/baseline caveats the abstract's phrasing hides** (below).

## Abstract

CoTE-SQL is a self-enhanced fine-tuning technique that aims to capture both *reasoning depth* and *cross-DB generalization* in open-source-LLM-based Text-to-SQL. It addresses the problem that existing LLM-based approaches fail to balance strong reasoning against robust generalization along three axes — (i) a **self-enhanced reasoning trace** distilled from the LLM by self-bootstrapping without human annotation, (ii) **structured chain-of-thought prompting** combining modular decomposition + example retrieval, and (iii) **error-aware revision** based on SQL execution feedback. On Spider·BIRD it sets a new state-of-the-art among similarly sized open-source-LLM-based methods with BIRD 53.39% EX / 59.02 VES, and records Spider 79.60% EX / 77.19 VES, showing **especially large gains on complex queries**. The key contribution is the combination of self-enhancement + structured reasoning + execution-time feedback.

⚠️ **Two caveats the abstract's phrasing conceals, both verified against Table 1.** (1) **The two headline rows are different backbones.** BIRD 53.39/59.02 is **Qwen2.5-7B**; Spider 79.60/77.19 is **Llama-3.1-8B** — which is the paper's declared base model, and which scores only **49.54 EX / 55.25 VES on BIRD**. No single configuration achieves both headline numbers. (2) **On Spider it is not state-of-the-art.** The paper's own body says CoTE-SQL "outperforms all baselines **except PURPLE with Qwen2.5-7B**," which reaches **81.90 EX / 80.97 VES** — above CoTE-SQL's best Spider result. The SOTA claim is scoped to BIRD; the abstract's "and strong results on Spider" is doing that work, and the earlier revision of this document read past it.

## Progression
- **prev** [Knowledge Distillation with Structured Chain-of-Thought for Text-to-SQL (Struct-SQL)](251218_Struct_SQL_Knowledge_Distillation_Structured_CoT_Text_to_SQL.md) · 251218 — Shares structured CoT; the trace source moves from teacher distillation to self-bootstrapping
- **prev** [Synthesizing Text-to-SQL Data from Weak and Strong LLMs (SENSE)](240806_SENSE_Synthesizing_Text_to_SQL_Data_Weak_Strong_LLMs.md) · 240806 — The weak → strong self-improvement lineage, a self-SFT loop instead of data synthesis
- **peer** [Arctic Text2SQL: ExCoT for Execution-Guided Chain-of-Thought Optimization](250402_Arctic_Text2SQL_ExCoT.md) · 250402 · [ReSQL: Self-Improving Framework for Reasoning-Aware Text-to-SQL Dataset Generation](260702_Paper_ReSQL_Self_Improving_Framework_For_Reasoning_Aware_Text_To_SQL_Dataset_Generation.md) · 260702
