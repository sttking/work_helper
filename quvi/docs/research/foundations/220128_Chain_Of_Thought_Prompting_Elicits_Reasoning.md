# Chain-of-Thought Prompting Elicits Reasoning in Large Language Models

**Source** NeurIPS 2022 · 2022-01-28 · [original](https://arxiv.org/abs/2201.11903) · Jason Wei, Xuezhi Wang, Dale Schuurmans, Maarten Bosma, Brian Ichter, Fei Xia, Ed Chi, Quoc Le, Denny Zhou (Google Research, Brain Team)
**Difficulty** L4 · **Verdict** STAR

## Abstract

Shows that **chain-of-thought (CoT) prompting** — simply providing few-shot examples that include intermediate reasoning steps — greatly improves the complex reasoning abilities of large language models. It achieves consistent performance gains across arithmetic, commonsense, and symbolic reasoning benchmarks on three large language models (GPT-3 175B, LaMDA 137B, PaLM 540B). In particular, providing PaLM 540B with just 8 chain-of-thought examples achieves **56.9%** accuracy on the GSM8K math benchmark, surpassing the prior fine-tuned GPT-3 + verifier (55%).

## Progression
- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **prev** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **next** [ReAct: Synergizing Reasoning and Acting in Language Models](../agent_engineering/221006_ReAct_Reasoning_And_Acting.md) · 221006
- **next** [STaR: Bootstrapping Reasoning With Reasoning](../model_training/220328_STaR_Bootstrapping_Reasoning_With_Reasoning.md) · 220328
- **next** [Training language models to follow instructions with human feedback](220304_Training_Language_Models_To_Follow_Instructions_With_Human_Feedback.md) · 220304
- **next** [Self-Consistency Improves Chain of Thought Reasoning in Language Models](220321_Self_Consistency_Improves_Chain_Of_Thought_Reasoning.md) · 220321
- **next** [Large Language Models are Zero-Shot Reasoners](220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md) · 220524
- **next** [Emergent Abilities of Large Language Models](220615_Emergent_Abilities_Of_Large_Language_Models.md) · 220615
- **next** [Constitutional AI: Harmlessness from AI Feedback](221215_Constitutional_AI_Harmlessness_From_AI_Feedback.md) · 221215
- **next** [GPT-4 Technical Report](230315_GPT4_Technical_Report.md) · 230315
- **next** [Sparks of Artificial General Intelligence: Early Experiments with GPT-4](230322_Sparks_Of_AGI_Early_Experiments_GPT4.md) · 230322
- **next** [Tree of Thoughts: Deliberate Problem Solving with Large Language Models](230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) · 230517
- **next** [State of GPT](230523_andrej_karpathy_state_of_gpt.md) · 230523
- **next** [Let's Verify Step by Step](230531_Lets_Verify_Step_By_Step.md) · 230531
- **next** [AI achieves silver-medal standard solving International Mathematical Olympiad problems](240725_blog_ai_solves_imo_problems_silver_medal_deepmind.md) · 240725
- **next** [Scaling LLM Test-Time Compute Optimally can be More Effective than Scaling Model Parameters](240806_Scaling_LLM_Test_Time_Compute.md) · 240806
- **next** [Learning to Reason with LLMs](240912_blog_learning_to_reason_with_llms_openai.md) · 240912
- **next** [GSM-Symbolic: Understanding the Limitations of Mathematical Reasoning in Large Language Models](241007_GSM_Symbolic_Understanding_Limitations_Mathematical_Reasoning_LLMs.md) · 241007
- **next** [DeepSeek-R1: Incentivizing Reasoning Capability in LLMs via Reinforcement Learning](250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md) · 250122
- **next** [Thinking to recall: How reasoning unlocks parametric knowledge in LLMs](260624_Blog_Thinking_To_Recall_How_Reasoning_Unlocks_Parametric_Knowledge_In_LLMs.md) · 260624 — The starting point for CoT traces' performance effect — this piece dissects it mechanistically as computational buffer + priming
