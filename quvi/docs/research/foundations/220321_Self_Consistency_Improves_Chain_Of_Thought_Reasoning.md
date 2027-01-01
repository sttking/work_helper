# Self-Consistency Improves Chain of Thought Reasoning in Language Models

**Source** ICLR 2023 · 2022-03-21 · [original](https://arxiv.org/abs/2203.11171) · Xuezhi Wang, Jason Wei, Dale Schuurmans, Quoc Le, Ed Chi, Sharan Narang, Aakanksha Chowdhery, Denny Zhou (Google Research, Brain Team)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Proposes **self-consistency**, a decoding strategy that improves the performance of chain-of-thought prompting.
**Going beyond the limit of [CoT (220128)](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md), which elicited reasoning with a single greedy reasoning chain, this paper raises GSM8K by +17.9% with a decoding strategy that samples diverse reasoning paths and then picks the most consistent answer by majority vote.**
Instead of greedy decoding, it **samples diverse reasoning paths** and performs a **majority vote** over the final answers to select the most consistent one. Complex reasoning problems generally admit multiple solution paths, and self-consistency exploits this intuition. It achieves performance gains of GSM8K +17.9%, SVAMP +11.0%, AQuA +12.2%, StrategyQA +6.4%, and ARC-challenge +3.9%.

## Progression
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **next** [Tree of Thoughts: Deliberate Problem Solving with Large Language Models](230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) · 230517
- **next** [Let's Verify Step by Step](230531_Lets_Verify_Step_By_Step.md) · 230531
- **next** [Large Language Models are Zero-Shot Reasoners](220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md) · 220524
- **next** [Scaling LLM Test-Time Compute Optimally can be More Effective than Scaling Model Parameters](240806_Scaling_LLM_Test_Time_Compute.md) · 240806
- **next** [Learning to Reason with LLMs](240912_blog_learning_to_reason_with_llms_openai.md) · 240912
- **next** [Beam Search, Self-Consistency, and the Limits of Inference-Time Scaling for Grammar-Constrained Text-to-SQL in Small Language Models](../nl2sql/260826_Paper_Beam_Search_Self_Consistency_And_The_Limits_Of_Inference_Time_Scaling_For_Grammar_Constrained_Text_To_SQL.md) · 260826 — the constrained-regime reversal of this line's sample+vote result — first nl2sql member to inherit the aggregation rule and report where it fails
- **next** [Does a Governed Confidence Score Know When a Text-to-SQL Answer Is Right? An Exploratory Study on BIRD and a Pre-registered Confirmation on Spider](../nl2sql/261012_Paper_Does_A_Governed_Confidence_Score_Know_When_A_Text_To_SQL_Answer_Is_Right.md) · 261012 — sample agreement as confidence; the frozen rule makes agreement with the shown answer the score itself
