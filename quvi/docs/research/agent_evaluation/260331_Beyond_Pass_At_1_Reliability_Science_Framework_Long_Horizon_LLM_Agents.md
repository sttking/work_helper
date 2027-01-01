# Beyond pass@1: A Reliability Science Framework for Long-Horizon LLM Agents

**Source** arXiv preprint · 2026-03-31 · [original](https://arxiv.org/abs/2603.29231) · Aaditya Khanal, Yangyang Tao, Junxiu Zhou
**Difficulty** L4 · **Verdict** CORE

## Abstract

Existing benchmarks measure whether a single attempt succeeds (capability), but production deployment requires repeated, consistent success (reliability) on tasks of varying duration. This paper shows that as task duration grows, capability and reliability systematically diverge, and demonstrates that pass@1 on short tasks is structurally blind to this divergence. It introduces four reliability metrics — Reliability Decay Curve (RDC), Variance Amplification Factor (VAF), Graceful Degradation Score (GDS), Meltdown Onset Point (MOP) — and evaluates 10 models on 396 tasks across 23,392 episodes. Key findings: (1) domain-specific differences in reliability decay, (2) VAF as a signature of capability tier, (3) substantial divergence between capability and reliability rankings, (4) high meltdown rate in frontier models (up to 19%), (5) memory scaffolds worsen long-horizon performance across all models.

## Progression
- **next** [Ground Truth First: A Longitudinal Evaluation Instrument for Agent Memory, and the Tenure Crossover in Memory-Architecture Rankings](260724_Paper_Ground_Truth_First_Longitudinal_Evaluation_Instrument_For_Agent_Memory.md) · 260724 — carries the construct-validity critique from coding benchmarks into memory benchmarks
- **next** [Monitor Accuracy Isn't the Answer: A Decision-Value Framework for Evaluating AI Agent Restart Monitors](261027_Paper_Monitor_Accuracy_Isnt_The_Answer_A_Decision_Value_Framework_For_Evaluating_AI_Agent_Restart_Monitors.md) · 261027 — MOP flags meltdown and prescribes a context reset; this asks whether acting on such a flag raises success, and certifies restart/continue/abstain from logged traces
- **next** [Prefix Executability: Evaluating Tool-Using Agents Beyond Final Success](261029_Paper_Prefix_Executability_Evaluating_Tool_Using_Agents_Beyond_Final_Success.md) · 261029 — same capability-vs-reliability split read along the call sequence instead of task duration: PEC/FED/TER curves, and outcome rankings diverge from prefix rankings
- **peer** [Long-Horizon Autonomous Architecture Research with a Language-Model Agent: A Behavioural Case Study](260803_Paper_Long_Horizon_Autonomous_Architecture_Research_With_A_Language_Model_Agent.md) · 260803
