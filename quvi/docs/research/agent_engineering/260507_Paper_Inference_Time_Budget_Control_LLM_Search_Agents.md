# Inference-Time Budget Control for LLM Search Agents

**Source** arXiv · 2026-05-07 · [original](https://arxiv.org/abs/2605.05701) · Zhengru Fang, Senkang Forest Hu, Zhonghao Chang, Yu Guo, Yihang Tao, Hongyao Liu, Mengzhe Ruan, Jun Huang, Yuguang Fang
**Difficulty** L3 · **Verdict** CORE

## Abstract

An LLM search agent generates answers while calling multiple retrieval and decomposition tools, but call cost grows explosively, becoming the key bottleneck of inference cost·latency.
**Rather than taming cost on the serving side, this paper proposes budget control on the agent *side* — scoring each step's candidate actions with a Value-of-Information score and selecting only those with high information gain relative to cost — with consistent improvement across the entire budget range on 4 multi-hop QA benchmarks.**
The setting is a **dual budget** — hard limits on **both tool calls and generated tokens** — which is what makes the problem a control problem rather than a token-scaling one: "extra budget can create more branches, intermediate states, and low-yield actions."

This paper proposes a **two-stage approach** — (1) at search time, a controller assigns each feasible action (retrieval / decomposition / answer commitment) a task-level **Value-of-Information (VOI)** score, "defined as an operational estimate of **marginal task value per unit budget** under the current search state and remaining dual budget"; (2) after search, a *selective evidence-grounded finalizer* "compares the trajectory answer with a **refined candidate** and rewrites **only when the residual error appears to be a low-risk answer-form error**."

Across **four** multi-hop QA benchmarks, **three** LLM backbones and **four** budget levels, it "yields **positive aggregate gains** over **four audited baselines** under the same hard dual-budget protocol." ⚠️ The paper is explicit that this is not a dominance claim. Ablations show search-time control — especially the budget-dependent penalty — provides the main gain, while "answer-time control helps **mainly when the retrieval path is already adequate**." The controller is **training-free**.

## Progression
- **see also** [Do Agents Know What They Can't Do? Evaluating Feasibility Awareness in Tool-Using Agents](../agent_evaluation/260527_Do_Agents_Know_What_They_Cant_Do_Feasibility_Awareness_Tool_Using_Agents.md) · 260527 · [When Does Memory Help Multi-Trajectory Inference for Tool-Use LLM Agents?](../context_memory/260527_When_Does_Memory_Help_Multi_Trajectory_Inference_Tool_Use_LLM_Agents.md) · 260527
