# Demystifying Reinforcement Learning Post-Training of Language Models

**Source** arXiv preprint · 2026-08-24 · [original](https://arxiv.org/abs/2608.24949) · Donovan Clay, Saket Gollapudi, Sankar Harilal, Min Jang, Jacob Morrison, Sewoong Oh, Natasha Jaques (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The abstract carries the four factors studied, the entropy lens, and both named findings. Per-experiment settings, model scales and figures are not visible. Website: https://minjang10.github.io/demystifying-rl-finetuning-web · Code: https://github.com/sankarh-1/demystifying-rl-finetuning

## Abstract

RL post-training has become a powerful framework for enhancing LLM reasoning, math and coding, yet **the principles behind classical RL remain a black box** for many practitioners. The paper **deconstructs the RL post-training algorithm step by step**, isolating the mechanics of **RL with Verifiable Rewards (RLVR)** in a **controlled and simplified environment**, and examines how outcomes are shaped by **the base model's prior distribution, the granularity of the reward signal, the diversity of the prompt distribution, and model scale**. It uses **the entropy of the policy's output distribution as a lens** to compare the distributions learned through **pretraining, SFT and RL post-training**, showing how each stage shapes model certainty. Two findings are highlighted: the effect of so-called **"spurious rewards" depends on the prompt distribution** used for post-training; and **RL post-training's success depends on whether the base model already places sufficient probability mass on the desired behavior** — linked explicitly to the classical RL notion of **exploration**. The paper is offered as **a primer** for the NLP community.

## Progression
- **peer** [Supervised Fine-Tuning versus Reinforcement Learning: A Study of Post-Training Methods for Large Language Models](260314_SFT_Vs_RL_Study_Post_Training_Methods.md) · 260314
