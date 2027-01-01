# Proximal Policy Optimization Algorithms

**Source** arXiv preprint · 2017-07-20 · [original](https://arxiv.org/abs/1707.06347) · John Schulman, Filip Wolski, Prafulla Dhariwal, Alec Radford, Oleg Klimov (OpenAI)
**Difficulty** L3 · **Verdict** CORE

## Abstract
A reinforcement-learning policy gradient algorithm that retains the performance of TRPO (Trust Region Policy Optimization) while drastically simplifying the implementation. It alternates between sampling and optimizing a surrogate objective function, and uses a clipped probability ratio to bound the size of each policy update. It shows superior sample efficiency over prior methods on Atari games and robotic control, and later became the core algorithm for LLM alignment via RLHF. ⚠️ *Precision note (source-verified): the paper's own claim is narrower — "On continuous control tasks, it performs better than the algorithms we compare against. On Atari, it performs significantly better (in terms of sample complexity) than A2C and **similarly to ACER** though it is much simpler."*

## Progression
- **prev** [Playing Atari with Deep Reinforcement Learning](131219_Playing_Atari_With_Deep_Reinforcement_Learning.md) · 131219
- **prev** [Mastering the game of Go with deep neural networks and tree search](160127_Mastering_The_Game_Of_Go_With_Deep_Neural_Networks_And_Tree_Search.md) · 160127
- **prev** [Deep Reinforcement Learning from Human Preferences](170612_Deep_Reinforcement_Learning_From_Human_Preferences.md) · 170612
- **next** [John Schulman: Reasoning, RLHF, & Plan for 2027 AGI](240515_john_schulman_reasoning_rlhf_plan_for_agi.md) · 240515
