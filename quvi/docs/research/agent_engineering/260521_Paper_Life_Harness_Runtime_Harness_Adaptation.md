# Adapting the Interface, Not the Model: Runtime Harness Adaptation for Deterministic LLM Agents

**Source** arXiv preprint · 2026-05-21 · [original](https://arxiv.org/abs/2605.22166) · Tianshi Xu, Huifeng Wen, Meng Li (Peking University)
**Difficulty** L3 · **Verdict** CORE

## Abstract
The performance of an LLM agent is determined not only by the model but by the runtime harness that mediates observation, tool use, action execution, feedback interpretation, and trajectory control. While existing agent adaptation methods concentrate on modifying model parameters, failures in deterministic rule-governed domains often stem from a model-environment interface mismatch. This paper proposes Life-Harness — a lifecycle-aware runtime harness that improves a frozen LLM agent without changing model weights. It extracts recurring interaction failures from training trajectories and converts them into reusable interventions across four areas: environment contract, procedural skill, action realization, and trajectory regulation. Across 18 model backbones on 7 deterministic environments (tau-bench, tau2-bench, AgentBench), it achieves performance gains in 116 of 126 configurations (92%), with an average relative improvement of 88.5%. A harness evolved solely on Qwen3-4B-Instruct trajectories transfers successfully to 17 other models, demonstrating that the harness captures reusable environment-side structure rather than model-specific behavior.

## Progression
- **prev** [Harness Engineering](250801_Harness_Engineering.md) · 250801
- **next** [Ratchet: A Minimal Hygiene Recipe for Self-Evolving LLM Agents](260522_Paper_Ratchet_Minimal_Hygiene_Recipe_Self_Evolving_LLM_Agents.md) · 260522
- **next** [TTHE: Test-Time Harness Evolution](260709_Paper_TTHE_Test_Time_Harness_Evolution.md) · 260709 — adds population search plus a judge commit that persists across subsequent inputs
