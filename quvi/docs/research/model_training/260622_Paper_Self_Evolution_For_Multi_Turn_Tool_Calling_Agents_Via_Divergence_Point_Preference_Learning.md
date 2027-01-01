# Self-Evolution for Multi-Turn Tool-Calling Agents via Divergence-Point Preference Learning

**Source** arXiv preprint · 2026-06-22 · [original](https://arxiv.org/abs/2606.23112) · Jiaqiang Tang — **The Hong Kong University of Science and Technology (Guangzhou)**
**Difficulty** L3 · **Verdict** KEEP

## Abstract
A multi-turn tool-using agent must orchestrate long-horizon tool sequences while tracking dialogue state and policy constraints. Existing approaches often separate inference-time orchestration from parameter-level learning, leaving tool selection weakly structured and preference updates vulnerable to train–deployment prompt mismatch. For within-benchmark self-improvement, this paper proposes **ToolGraph** — combining a schema-derived topology, transition weights estimated from successful rollouts, and history-aware control for write preconditions and repeated search loops. It then **finds divergence points via state-based matching and prefix-based alignment to construct 161 preference pairs**, filters them with action-correctness annotation, and trains **DPO** under *the same ToolGraph context used at inference time*. Across 375 tau2-bench tasks, ToolGraph raised the weighted average reward from 0.304→0.338 (+11.2% relative), and ToolGraph+DPO to 0.355 (+16.8% over baseline), with the DPO gains concentrated in airline·retail. Fine-grained diagnostics showed that about half of telecom trajectories exhaust their step budget before executing an action, and that chosen reward positivity is the most useful checkpoint signal among the 16 DPO settings evaluated.

## Progression
- **prev** [Drowning in Routine: Signal Dilution in Multi-Turn Agent Training](260620_Paper_Drowning_In_Routine_Signal_Dilution_In_Multi_Turn_Agent_Training.md) · 260620 — Self-Evolution concentrates signal on decisive divergence step (Drowning theorizes the dilution)
- **prev** [Demystifying Reinforcement Learning for Long-Horizon Tool-Using Agents: A Comprehensive Recipe](260323_Demystifying_RL_Long_Horizon_Tool_Using_Agents.md) · 260323
