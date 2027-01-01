# Learning to Reason with LLMs

**Source** OpenAI · 2024-09-12 · [original](https://openai.com/index/learning-to-reason-with-llms/) · OpenAI
**Difficulty** L3 · **Verdict** CORE

## Summary
- OpenAI's o1 declares the reasoning-model paradigm: large-scale RL trains the model to generate a chain-of-thought internally before answering, instead of prompting eliciting one.
- Performance therefore scales on a second axis — test-time compute — so the same weights get better simply by being allowed to think longer at inference.
- The leap is large (AIME 2024 13.4% → 83.3% at cons@64, 89th-percentile Codeforces), yet o1 is not preferred on some natural-language tasks, so it is not a strict upgrade.

## Progression
This post is the branch point that completes the reasoning progression of the foundations collection. [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) showed that including intermediate reasoning steps in few-shot prompts makes reasoning ability emerge in large models, and [Self-Consistency Improves Chain of Thought Reasoning in Language Models](220321_Self_Consistency_Improves_Chain_Of_Thought_Reasoning.md) presented an early form of investing test-time compute by generating multiple reasoning paths and then selecting the answer by majority vote. [Large Language Models are Zero-Shot Reasoners](220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md) revealed that the single-line prompt "Let's think step by step" can elicit zero-shot reasoning, and [Tree of Thoughts: Deliberate Problem Solving with Large Language Models](230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) implemented LLM deliberate problem solving through tree search and backtracking. Whereas all four of these were approaches that "elicit reasoning through prompting," this post's o1 shifts the paradigm itself to an approach that "internalizes reasoning through RL training." Also, in [John Schulman: Reasoning, RLHF, & Plan for 2027 AGI](240515_john_schulman_reasoning_rlhf_plan_for_agi.md), the OpenAI co-founder foreshadowed the combination of long-horizon RL and reasoning, which materialized 4 months later as o1. That said, the narrative above is skewed toward the prompting branch; o1's RL training places directly upstream the *training branch* of [STaR: Bootstrapping Reasoning with Reasoning](../model_training/220328_STaR_Bootstrapping_Reasoning_With_Reasoning.md), which trains the model on self-generated rationales, and the *verification branch* of [Let's Verify Step by Step](230531_Lets_Verify_Step_By_Step.md), which uses step-level process reward — o1 is the point where the three branches of prompting·training·verification converge.

- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Tree of Thoughts: Deliberate Problem Solving with Large Language Models](230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) · 230517
- **prev** [Let's Verify Step by Step](230531_Lets_Verify_Step_By_Step.md) · 230531 — Process reward → the o1 verification branch
- **prev** [STaR: Bootstrapping Reasoning With Reasoning](../model_training/220328_STaR_Bootstrapping_Reasoning_With_Reasoning.md) · 220328 — Self-generated rationale → the o1 training branch
- **prev** [Self-Consistency Improves Chain of Thought Reasoning in Language Models](220321_Self_Consistency_Improves_Chain_Of_Thought_Reasoning.md) · 220321
- **prev** [Large Language Models are Zero-Shot Reasoners](220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md) · 220524
- **prev** [GPT-4 Technical Report](230315_GPT4_Technical_Report.md) · 230315
- **prev** [John Schulman: Reasoning, RLHF, & Plan for 2027 AGI](240515_john_schulman_reasoning_rlhf_plan_for_agi.md) · 240515
- **next** [DeepSeek-R1: Incentivizing Reasoning Capability in LLMs via Reinforcement Learning](250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md) · 250122
- **next** [Thinking to recall: How reasoning unlocks parametric knowledge in LLMs](260624_Blog_Thinking_To_Recall_How_Reasoning_Unlocks_Parametric_Knowledge_In_LLMs.md) · 260624 — Establishes test-time reasoning as a learnable capability — this piece dissects it narrowed to single-hop recall
