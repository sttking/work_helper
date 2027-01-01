# On the Role of Reasoning Patterns in the Generalization Discrepancy of Long Chain-of-Thought Supervised Fine-Tuning

**Source** arXiv · 2026-04-02 · [original](https://arxiv.org/abs/2604.01702) · Zhaoyi Li^{1,2,3}*, Xiangyu Xi²*†, Zhengyu Chen², Wei Wang², Gangwei Jiang^{1,3}, Ranran Shen¹, Linqi Song³, Ying Wei⁴†, Defu Lian¹† — ¹**USTC**, ²**Meituan LongCat Team**, ³City University of Hong Kong, ⁴Zhejiang University (*equal contribution, †corresponding). The record carried no affiliations
**Difficulty** L2 · **Verdict** CORE

## Abstract

Analyzes the phenomenon that in SFT using Long Chain-of-Thought (CoT) trajectories, **lower training loss does not necessarily lead to better generalization**. It finds the paradox that a model trained on DeepSeek-R1-0528 data has lower training loss but worse benchmark performance. The analysis reveals that gpt-oss-120b's trajectories are **convergent and deductive**, whereas DeepSeek-R1-0528's trajectories are **divergent and branch-heavy**, so students "inherit inefficient exploration behaviors, often **getting trapped in redundant exploratory branches** that hinder them from reaching correct solutions." Filtering out frequently branching trajectories yields **up to 5.1% on AIME25, 5.5% on BeyondAIME, and 3.6% on average across five benchmarks** — the record cited only the first of the three.

**The controls are what make the result mean something, and the record omitted all of them.** The two teachers answer an **identical set of ~500K** challenging maths problems (from OpenR1-Math-220k, Big-Math-RL-Verified, NuminaMath), and a **rule-based verification pipeline keeps only trajectories that reach the correct final answer** — explicitly so that "any observed performance differences stem from the **intrinsic structural properties of the reasoning paths rather than factual correctness**." Trajectory length is capped at 32k tokens. Students are **four base models across three families and 7B–32B**: Qwen2.5-7B, Qwen2.5-32B, Llama3.1-8B, Qwen3-8B. So this is not one student on one dataset — it is a controlled comparison where correctness, problem set and length are all held fixed.

## Progression
- **next** [Reasoning-Trace Collapse: Evaluating the Loss of Explicit Reasoning During Fine-Tuning](260520_Reasoning_Trace_Collapse_Loss_Explicit_Reasoning_During_Fine_Tuning.md) · 260520
- **next** [Reasoning Fine-Tuning Induces Persistent Latent Policy States](../foundations/260720_Paper_Reasoning_Fine_Tuning_Induces_Persistent_Latent_Policy_States.md) · 260720
- **peer** [Learning to Adapt SFT Data for Better Reasoning Generalization](260526_Learning_To_Adapt_SFT_Data_For_Better_Reasoning_Generalization.md) · 260526 · [OraclePhys: A Systematic Framework for LLM Fine-Tuning on Structural Mechanics](260817_Paper_OraclePhys_A_Systematic_Framework_For_LLM_Fine_Tuning_On_Structural_Mechanics.md) · 260817
- **theoretical_motivation** [Rethinking Chain-of-Thought Supervision in Cross-Domain Text-to-SQL](../nl2sql/260718_Paper_Rethinking_Chain_Of_Thought_Supervision_Cross_Domain_Text_To_SQL.md) · 260718
