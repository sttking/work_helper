# World Models

**Source** NeurIPS 2018 · 2018-03-27 · [original](https://arxiv.org/abs/1803.10122) · David Ha, Jürgen Schmidhuber (Google Brain Tokyo, NNAISENSE / IDSIA / USI / SUPSI)
**Difficulty** L4 · **Verdict** CORE

## Abstract
A study showing that an RL agent can learn a compressed spatial-temporal representation of its environment to build an internal world model, and then learn a policy inside that model. The agent is decomposed into three components — Vision (V), Memory (M), and Controller (C): V learns the spatial representation, M handles temporal prediction, and C decides actions from the combined output of V+M. Key result: a policy the agent learns inside its own "dream" environment can be transferred to the real environment.

## Progression
- **prev** [Auto-Encoding Variational Bayes](131220_Auto_Encoding_Variational_Bayes.md) · 131220
- **next** [Yann LeCun's $1B Bet Against LLMs (Parts 1–2)](260530_Blog_Yann_LeCuns_1B_Bet_Against_LLMs.md) · 260530 — VAE + MDN-RNN latent world model and dream training — the headwater of the world-model lineage
- **next** [Notational Intelligence, Linus Lee | Compile 26](260629_Blog_Notational_Intelligence_Linus_Lee.md) · 260629
- **next** [A 7-hour marathon interview with Saining Xie: World Models, AMI Labs, Yann LeCun, Fei-Fei Li, and 42](260315_blog_saining_xie_world_models_ami_labs_representation_learning.md) · 260315
- **next** [AI Pioneer Jürgen Schmidhuber: AI Already Feels Pain, Loves, and Is Self-Aware](260715_Blog_Jurgen_Schmidhuber_AI_Feels_Pain_Loves_Self_Aware.md) · 260715 — the V-M-C world model + controller he describes verbally is his own 2018 paper
