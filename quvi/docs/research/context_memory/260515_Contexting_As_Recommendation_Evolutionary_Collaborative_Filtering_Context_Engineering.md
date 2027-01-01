# Contexting as Recommendation: Evolutionary Collaborative Filtering for Context Engineering

**Source** arXiv preprint · 2026-05-15 · [original](https://arxiv.org/abs/2605.15721) · Jiachen Zhu, Zhuoying Ou, Congmin Zheng, Yuxiang Chen, Zeyu Zheng, Rong Shan, Lingyu Yang, Lionel Z. Wang, Weiwen Liu, Yong Yu, Weinan Zhang, Jianghao Lin
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper redefines context engineering from a global-optimization problem into an **instance-level personalization** problem. It rejects the premise that the same prompt/context strategy is optimal for all inputs, starting from the view that the optimal context differs for each query. It proposes **Neural Collaborative Context Engineering (NCCE)** to bootstrap diverse anchor contexts and, via the **Context-CF Co-Evolution** mechanism, forms a feedback loop in which a Neural Collaborative Filtering (NCF) model that learns instance-context preferences and the results of new context evaluations mutually reinforce each other. At inference, the trained model routes each input to the optimal context strategy, improving LLM accuracy.

## Progression
- **prev** [When "Better" Prompts Hurt: Evaluation-Driven Iteration for LLM Applications](260129_Paper_When_Better_Prompts_Hurt_Evaluation_Driven_Iteration.md) · 260129 — Better Prompts Hurt empirically shows no universal-best prompt exists; Contexting as Recommendation answers with instance-level context routing
- **prev** [The Context Gathering Decision Process: A POMDP Framework for Agentic Search](260507_Paper_Context_Gathering_Decision_Process_POMDP_Framework_Agentic_Search.md) · 260507
- **peer** [TextReg: Mitigating Prompt Distributional Overfitting via Regularized Text-Space Optimization](260520_Paper_TextReg_Mitigating_Prompt_Distributional_Overfitting_Regularized_Text_Space.md) · 260520 · [Reflective Context Learning: Studying the Optimization Primitives of Context Space](260403_Reflective_Context_Learning_Optimization_Primitives_Context_Space.md) · 260403
- **see also** [Decision-Aware Memory Cards: Counterfactual-Inspired Context Selection and Compression for Tool-Using LLM Agents](260606_Paper_Decision_Aware_Memory_Cards_Counterfactual_Inspired_Context_Selection_Compression.md) · 260606
