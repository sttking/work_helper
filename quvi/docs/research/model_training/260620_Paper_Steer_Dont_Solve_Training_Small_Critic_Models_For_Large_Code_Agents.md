# Steer, Don't Solve: Training Small Critic Models for Large Code Agents

**Source** arXiv preprint · 2026-06-20 · [original](https://arxiv.org/abs/2606.21811) · Shubham Gandhi, Yiqing Xie, Atharva Naik, Ruichen Zhu, Carolyn Rose (**Carnegie Mellon University**)
**Difficulty** L3 · **Verdict** CORE
- **Artifacts**: code `github.com/shubhamrgandhi/critic-training`; data and models on HuggingFace (`shubhamrgandhi/critic-training-for-code-agents`)

## Abstract

End-to-end code agent training is resource-intensive, and performance plateaus on the **strategy-level reasoning** needed to resolve code issues — because jointly optimizing code-level execution and strategy-level reasoning leaves the latter underdeveloped. Instead, this paper **freezes the agent and adds a critic model** to supply only that signal. Prior code critics are **post-hoc** (they score completed trajectories and so cannot redirect a wrong run); this critic instead provides **intra-trajectory feedback**, distilled by supervised fine-tuning from a Claude-Opus-4.6 teacher.

The results, stated at the paper's own precision — the local doc previously merged two distinct numbers:

- **Zero-shot transfer**: a critic trained on **CWM-32B trajectories alone** transfers to two *unseen* agents — **+3.0** on Qwen3-Next-80B-A3B and **+3.4** on Qwen3-32B, within 0.8 points of the +3.8 in-distribution gain on CWM-32B itself
- **With target-agent trajectories mixed into the corpus** (so those agents are no longer unseen), the gain rises to **+3.8 / +4.4 / +5.2** across the three agents
- **30–92× lower cost than the teacher critic** — this is the *critic's own inference cost per instance* ($0.003–0.010 vs. Claude-Opus-4.6's $0.15–0.96), **not** a training-compute comparison and not a comparison against RL post-training
- On **Qwen3-Next-80B-A3B** only, the guided system Pareto-dominates the unguided agent — better resolve rate (**25.2% vs 20.8%**) *and* lower total per-instance cost (**$0.04 vs $0.11**) — **because the critic shortens the agent's trajectories** enough to offset its own cost

⚠️ The paper's own upper bound is much higher than its method: using **Claude-Opus-4.6 itself** as the critic yields **+22.2 / +17.8 / +17.4**. The 8B trained critic recovers roughly a sixth of that. The paper's honest framing is "a practical **complement** to scaling agent training," not a replacement for it.

## Progression
