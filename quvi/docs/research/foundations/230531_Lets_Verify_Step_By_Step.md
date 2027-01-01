# Let's Verify Step by Step

**Source** ICLR 2024 (OpenAI) · 2023-05-31 · [original](https://arxiv.org/abs/2305.20050) · Hunter Lightman, Vineet Kosaraju, Yura Burda, Harri Edwards, Bowen Baker, Teddy Lee, Jan Leike, John Schulman, Ilya Sutskever, Karl Cobbe (OpenAI)
**Difficulty** L3 · **Verdict** STAR

## Abstract

To improve the reliability of LLMs in mathematical reasoning, this paper systematically compares **outcome supervision** (evaluating only the final answer) and **process supervision** (evaluating each intermediate reasoning step). **In the progression that ran from Chain-of-Thought (Wei et al., 2022) to Tree of Thoughts (Yao et al., 2023), focused on generating the reasoning process, this paper introduces a process reward model that individually verifies each step of the reasoning process, laying the empirical foundation for test-time compute scaling.** On the MATH benchmark, process supervision significantly outperforms outcome supervision, with the **process reward model (PRM)** achieving 78.2% accuracy. The paper demonstrates that active learning improves the efficiency of process supervision, and releases **PRM800K**, a dataset of 800,000 step-level human labels.

## Progression
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Tree of Thoughts: Deliberate Problem Solving with Large Language Models](230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) · 230517
- **prev** [Self-Consistency Improves Chain of Thought Reasoning in Language Models](220321_Self_Consistency_Improves_Chain_Of_Thought_Reasoning.md) · 220321
- **next** [AI achieves silver-medal standard solving International Mathematical Olympiad problems](240725_blog_ai_solves_imo_problems_silver_medal_deepmind.md) · 240725
- **next** [Scaling LLM Test-Time Compute Optimally can be More Effective than Scaling Model Parameters](240806_Scaling_LLM_Test_Time_Compute.md) · 240806
- **next** [GSM-Symbolic: Understanding the Limitations of Mathematical Reasoning in Large Language Models](241007_GSM_Symbolic_Understanding_Limitations_Mathematical_Reasoning_LLMs.md) · 241007
- **next** [DeepSeek-R1: Incentivizing Reasoning Capability in LLMs via Reinforcement Learning](250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md) · 250122
- **next** [Learning to Reason with LLMs](240912_blog_learning_to_reason_with_llms_openai.md) · 240912 — Process reward → the o1 verification branch
