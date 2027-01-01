# Polished but Unresolved: Identifying Late-Stage Pressure States in Long-Horizon Tool-Use Agents

**Source** EMNLP 2026 · 2026-09-01 · [original](https://arxiv.org/abs/2609.00823) · Haoyang Chen, Yi Liu, Jianzhi Shao, Xiaozhou Xu, Zhe Sun, Wei Hu (Nanjing University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

A long-horizon tool-use agent has to decide not only how to search and plan but when to stop. The paper names the failure at that boundary a *late-stage pressure state*: the agent is biased toward submitting a final answer that looks complete and polished while key constraints are still unresolved. A linear probe on hidden states shows the pressure state is identifiable internally. Activation interventions along the recovered pressure direction then move both the probe's pressure score and the agent's behaviour — whether it continues tool use or submits early — which makes the direction causal rather than merely correlated. Controlled context manipulations show the pressure is mitigated by constraint clarity and by action mapping. From this the authors build Probe-Sensed Pressure Relief (PSPR), a plugin that applies a lightweight relief direction under moderate pressure and switches to structured organization under high pressure risk; it consistently strengthens existing agent methods on multiple long-horizon benchmarks.
