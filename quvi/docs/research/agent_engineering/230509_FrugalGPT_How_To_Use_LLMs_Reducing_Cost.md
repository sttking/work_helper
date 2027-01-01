# FrugalGPT: How to Use Large Language Models While Reducing Cost and Improving Performance

**Source** AAAI 2024 · 2023-05-09 · [original](https://arxiv.org/abs/2305.05176) · Lingjiao Chen, Matei Zaharia, James Zou (Stanford University)
**Difficulty** L2 · **Verdict** CORE
- **Code**: not stated in the paper

## Abstract
To address the high cost of LLM APIs, this paper explores three cost-reduction strategies: (1) prompt adaptation — reducing prompt length to cut per-token cost, (2) LLM approximation — approximating an expensive model with a cheaper one, (3) LLM cascade — learning which LLM combination to use per query. FrugalGPT focuses on the LLM cascade among these, achieving up to 98% cost reduction while maintaining GPT-4's performance, or a 4% accuracy improvement over GPT-4 at the same cost.

## Progression
This paper is the originating work on LLM cost optimization, systematizing the observation that "you don't need to use the strongest model for every query." It presents three strategies (prompt adaptation, LLM approximation, LLM cascade), and shows in particular that an LLM cascade (selectively calling, per query, the appropriate model among several) achieves 98% cost reduction while maintaining GPT-4 performance. The "model routing by query complexity" paradigm this paper established became the basis of subsequent research — RouteLLM (a learning-based router) and its successors. From an agent-builder perspective, it provides the theoretical basis for the decision of assigning different model tiers to each node (MetricExtraction, FilterExtraction, etc.) of an NL2SQL pipeline.

- **next** [RouteLLM: Learning to Route LLMs with Preference Data](240626_RouteLLM_Learning_To_Route_LLMs_Preference_Data.md) · 240626
- **next** [LLMflation — LLM Inference Cost is Going Down Fast](241112_blog_llmflation_inference_cost_going_down_fast.md) · 241112
- **next** [RPRA: Predicting an LLM-Judge for Efficient but Performant Inference](../agent_evaluation/260414_RPRA_Predicting_LLM_Judge_Efficient_Inference.md) · 260414
