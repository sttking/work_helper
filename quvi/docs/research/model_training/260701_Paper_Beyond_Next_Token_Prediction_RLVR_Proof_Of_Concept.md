# Beyond Next-Token Prediction: An RLVR Proof of Concept for Tool-Use Agents on Atlassian Workflows

**Source** arXiv preprint · 2026-07-01 · [original](https://arxiv.org/abs/2607.01465) · Karthikeya Aditya Vissa\*, Sankalp Mane\*, Ananya Mantravadi, Harshit Rajgarhia, Abhishek Mukherji — all **Centific** (\* equal contribution). The record said affiliations were unlisted; they are on the title page
**Difficulty** L2 · **Verdict** KEEP

## Abstract
Large language models are trained to predict the next token, not to act inside a specific API. In niche enterprise SaaS workflows — where success means hitting the right endpoint with the right nested arguments in the right order — this objective mismatch surfaces as *silent* failures: dropped required fields, hallucinated tools, or early stops after a single read. The paper asks whether **Reinforcement Learning with Verifiable Rewards (RLVR)**, applied directly in the target environment, closes that gap. As a proof of concept the authors build five synthetic environments emulating the **Jira REST v3** and **Confluence v2** APIs at *schema fidelity*; rewards are computed **entirely from the tool-call trace** — no live API, no learned judge, no human label in the loop. Scoring prompted **Qwen3-1.7B** and **Qwen3.5-4B** on the same checkers that drive **GRPO** training, they report that on the four non-degenerate scenarios the RL-trained policy lifts average reward from a 4B-baseline range of **0.35–0.92 to 0.95–1.00**, with the largest single gain on Confluence page creation (**0.35 → 1.00**). It is positioned as a preliminary step toward outcome-optimised small models for niche enterprise APIs, with two foregrounded limitations.

## Progression
- **peer** [Synthesize and Reward — Reinforcement Learning for Multi-Step Tool Use in Live Environments](260602_Synthesize_And_Reward_RL_For_Multi_Step_Tool_Use_In_Live_Environments.md) · 260602
