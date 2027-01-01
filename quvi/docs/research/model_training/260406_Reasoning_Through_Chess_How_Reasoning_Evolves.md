# Reasoning Through Chess: How Reasoning Evolves from Data Through Fine-Tuning and Reinforcement Learning

**Source** arXiv preprint · 2026-04-06 · [original](https://arxiv.org/abs/2604.05134) · Lucas Dionisopoulos, Nicklas Majamaki, Prithviraj Ammanabrolu
**Difficulty** L2 · **Verdict** CORE

## Abstract

How can a language model develop reasoning on a task at which it is fundamentally weak? Using chess as the test domain, this paper analyzes the effect of theoretically designed datasets on language-model performance over the learning progression from SFT to RL. **Fine-tuning to predict the best move directly leads to effective RL and the best downstream performance, but produces unfaithful reasoning in the RL stage** (reasoning that does not match the selected move). In contrast, **multi-move trajectory training** achieves similar downstream performance while exhibiting faithful reasoning and more stable RL. RL induces a substantial positive shift in the move-quality distribution and, as a side effect, reduces the hallucination rate. The paper finds that several metrics of the SFT checkpoint (evaluation performance, hallucination rate, reasoning quality) serve as predictors of post-RL performance. With a 7B parameter model it achieves results that surpass existing open-source reasoning models.

## Progression
- **prev** [STaR: Bootstrapping Reasoning With Reasoning](220328_STaR_Bootstrapping_Reasoning_With_Reasoning.md) · 220328
- **peer** [Supervised Fine-Tuning versus Reinforcement Learning: A Study of Post-Training Methods for Large Language Models](260314_SFT_Vs_RL_Study_Post_Training_Methods.md) · 260314
