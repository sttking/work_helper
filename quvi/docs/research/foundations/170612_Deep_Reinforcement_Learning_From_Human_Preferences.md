# Deep Reinforcement Learning from Human Preferences

**Source** NeurIPS 2017 · 2017-06-12 · [original](https://arxiv.org/abs/1706.03741) · Paul Christiano, Jan Leike, Tom B. Brown, Miljan Martic, Shane Legg, Dario Amodei (OpenAI, Google DeepMind)
**Difficulty** L4 · **Verdict** CORE

## Abstract

This paper proposes a framework that trains an RL agent without humans directly specifying a reward function, instead **learning a reward model from human preference comparisons**. The core structure has three stages: (1) the agent acts in the environment to generate trajectory segments, (2) a human compares two segments and selects the preferred one, and (3) a reward model is trained on this comparison data and used as the reward for RL. On Atari games and MuJoCo robot control, it achieves performance comparable to conventional RL while requesting human feedback on **less than 1% of the agent's environment interactions** ⚠️ (*corrected — this doc previously said "about 900 human comparison feedbacks" for the whole benchmark suite; 900 queries is specifically the Hopper **backflip** novel-behavior demo. MuJoCo used ~700 human queries per task, Atari ~5,500*). This paper is **the origin point of the RLHF (Reinforcement Learning from Human Feedback) paradigm**, and the theoretical origin of the alignment techniques that lead through InstructGPT (2022), ChatGPT (2022), and Constitutional AI (2022).

## Progression
- **next** [Training language models to follow instructions with human feedback](220304_Training_Language_Models_To_Follow_Instructions_With_Human_Feedback.md) · 220304
- **next** [Proximal Policy Optimization Algorithms](170720_Proximal_Policy_Optimization_Algorithms.md) · 170720
- **next** [Constitutional AI: Harmlessness from AI Feedback](221215_Constitutional_AI_Harmlessness_From_AI_Feedback.md) · 221215
- **next** [What's Next After RLHF? — Diogo Almeida, TypeSafe AI](260731_Blog_Whats_Next_After_RLHF_Diogo_Almeida.md) · 260731 — turns the alignment line's founding objective (learn a reward model from human preference) back on itself
