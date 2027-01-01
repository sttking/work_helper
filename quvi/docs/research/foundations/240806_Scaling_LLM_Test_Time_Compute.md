# Scaling LLM Test-Time Compute Optimally can be More Effective than Scaling Model Parameters

**Source** arXiv preprint (UC Berkeley, Google DeepMind) · 2024-08-06 · [original](https://arxiv.org/abs/2408.03314) · Charlie Snell, Jaehoon Lee, Kelvin Xu, Aviral Kumar (UC Berkeley, Google DeepMind)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Rather than scaling up model size to improve LLM performance, this work systematically demonstrates that **optimally allocating more compute at inference time** can be more effective. **Whereas [「Let's Verify Step by Step」(230531)](230531_Lets_Verify_Step_By_Step.md) proposed step-by-step verification via a process reward model, this paper systematically proves that optimal allocation of inference-time compute is more effective than scaling model size.** It analyzes two main approaches -- (1) search guided by a process-based verifier, and (2) improving the proposal distribution through iterative revision -- and shows that the optimal strategy varies with problem difficulty. The compute-optimal allocation strategy outperforms best-of-N using **up to 4× less test-time compute** (in the lower generation-budget regime), and a small model using optimized test-time compute **surpasses a 14× larger model — but only on easy/intermediate questions and only when the inference load is light (R ≪ 1)**. On the hardest questions, or under heavy inference load, scaling pretraining remains the better investment: the authors state explicitly that **"test-time and pretraining compute are not 1-to-1 exchangeable."** This presents the academic foundation for the paradigm shift from "scale the model" to "scale the inference" — with the conditions attached.

## Progression
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Tree of Thoughts: Deliberate Problem Solving with Large Language Models](230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) · 230517
- **prev** [Let's Verify Step by Step](230531_Lets_Verify_Step_By_Step.md) · 230531
- **prev** [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) · 200123
- **prev** [Self-Consistency Improves Chain of Thought Reasoning in Language Models](220321_Self_Consistency_Improves_Chain_Of_Thought_Reasoning.md) · 220321
- **prev** [AI achieves silver-medal standard solving International Mathematical Olympiad problems](240725_blog_ai_solves_imo_problems_silver_medal_deepmind.md) · 240725
- **next** [DeepSeek-R1: Incentivizing Reasoning Capability in LLMs via Reinforcement Learning](250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md) · 250122
- **next** [Decocted Experience Improves Test-Time Inference in LLM Agents](../context_memory/260406_Decocted_Experience_Improves_Test_Time_Inference_LLM_Agents.md) · 260406
- **next** [Scaling Test Time Compute to Multi-Agent Civilizations — Noam Brown](250619_noam_brown_scaling_test_time_compute_multi_agent.md) · 250619
- **next** the founding inference-compute-substitutes-for-parameters result, here exposed as a user-facing effort dial
