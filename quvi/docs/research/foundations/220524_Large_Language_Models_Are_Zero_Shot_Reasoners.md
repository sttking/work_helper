# Large Language Models are Zero-Shot Reasoners

**Source** NeurIPS 2022 · 2022-05-24 · [original](https://arxiv.org/abs/2205.11916) · Takeshi Kojima, Shixiang Shane Gu, Machel Reid, Yutaka Matsuo, Yusuke Iwasawa (The University of Tokyo, Google Brain)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This work demonstrates that large language models, without any few-shot examples, achieve dramatic performance gains across diverse reasoning benchmarks using only the single, simple prompt **"Let's think step by step"**.
**Unlike [Self-Consistency (220321)](220321_Self_Consistency_Improves_Chain_Of_Thought_Reasoning.md), which still sampled multiple paths on top of few-shot CoT examples, this paper removes example design entirely and elicits zero-shot reasoning with a single trigger-prompt line, raising MultiArith from 17.7% to 78.7%.**
This **Zero-shot Chain-of-Thought (Zero-shot-CoT)** technique requires no task-specific example design and works consistently across diverse domains — arithmetic (MultiArith 17.7%→78.7%, GSM8K 10.4%→40.7%), symbolic, logical, and commonsense reasoning. It suggests that the reasoning ability LLMs already inherently possess can be drawn out with the right prompt.

## Progression
- **prev** [STaR: Bootstrapping Reasoning With Reasoning](../model_training/220328_STaR_Bootstrapping_Reasoning_With_Reasoning.md) · 220328
- **prev** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Self-Consistency Improves Chain of Thought Reasoning in Language Models](220321_Self_Consistency_Improves_Chain_Of_Thought_Reasoning.md) · 220321
- **next** [ReAct: Synergizing Reasoning and Acting in Language Models](../agent_engineering/221006_ReAct_Reasoning_And_Acting.md) · 221006
- **next** [Tree of Thoughts: Deliberate Problem Solving with Large Language Models](230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) · 230517
- **next** [State of GPT](230523_andrej_karpathy_state_of_gpt.md) · 230523
- **next** [Learning to Reason with LLMs](240912_blog_learning_to_reason_with_llms_openai.md) · 240912
