# Tree of Thoughts: Deliberate Problem Solving with Large Language Models

**Source** NeurIPS 2023 · 2023-05-17 · [original](https://arxiv.org/abs/2305.10601) · Shunyu Yao, Dian Yu, Jeffrey Zhao, Izhak Shafran, Thomas L. Griffiths, Yuan Cao, Karthik Narasimhan (Princeton University, Google DeepMind)
**Difficulty** L3 · **Verdict** STAR

## Abstract

**Building on the foundation in which [CoT(220128)](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md), [Self-Consistency(220321)](220321_Self_Consistency_Improves_Chain_Of_Thought_Reasoning.md), and [Zero-shot CoT(220524)](220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md) established the linear chain-of-thought as the standard for prompt-based reasoning, Tree of Thoughts extends the linear chain into a search tree and introduces self-evaluation + backtracking, opening a search-based reasoning paradigm with Game of 24 going from 4% → 74%.**

It proposes **Tree of Thoughts (ToT)**, a framework that shifts LLM reasoning from token-by-token left→right decisions to exploring **coherent units of text ("thoughts") as intermediate steps**. It lets the model consider multiple reasoning paths, self-evaluate each path, and **backtrack** when necessary. On Game of 24 it raises GPT-4 + CoT's 4% success rate **to 74%**, and shows meaningful improvements in creative writing and mini crosswords as well.

## Progression
- **prev** [ReAct: Synergizing Reasoning and Acting in Language Models](../agent_engineering/221006_ReAct_Reasoning_And_Acting.md) · 221006
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Self-Consistency Improves Chain of Thought Reasoning in Language Models](220321_Self_Consistency_Improves_Chain_Of_Thought_Reasoning.md) · 220321
- **prev** [Large Language Models are Zero-Shot Reasoners](220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md) · 220524
- **next** [State of GPT](230523_andrej_karpathy_state_of_gpt.md) · 230523
- **next** [Let's Verify Step by Step](230531_Lets_Verify_Step_By_Step.md) · 230531
- **next** [Scaling LLM Test-Time Compute Optimally can be More Effective than Scaling Model Parameters](240806_Scaling_LLM_Test_Time_Compute.md) · 240806
- **next** [Learning to Reason with LLMs](240912_blog_learning_to_reason_with_llms_openai.md) · 240912
- **next** [DeepSeek-R1: Incentivizing Reasoning Capability in LLMs via Reinforcement Learning](250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md) · 250122
- **next** [Loop, Think, & Generalize: Implicit Reasoning in Recurrent-Depth Transformers](260409_Loop_Think_Generalize_Implicit_Reasoning_Recurrent_Depth_Transformers.md) · 260409
