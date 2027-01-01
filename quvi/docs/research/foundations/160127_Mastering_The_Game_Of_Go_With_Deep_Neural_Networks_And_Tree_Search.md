# Mastering the game of Go with deep neural networks and tree search

**Source** Nature · 2016-01-27 · [original](https://www.nature.com/articles/nature16961) · David Silver, Aja Huang, Chris J. Maddison, Arthur Guez, Laurent Sifre, George van den Driessche, Julian Schrittwieser, Ioannis Antonoglou, Vede Panneershelvam, Marc Lanctot, Sander Dieleman, Dominik Grewe, John Nham, Nal Kalchbrenner, Ilya Sutskever, Timothy Lillicrap, Madeleine Leach, Koray Kavukcuoglu, Thore Graepel, Demis Hassabis (Google DeepMind)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Go, with ~10^170 possible board states, dwarfs chess (~10^47) and was a grand challenge that prior AI techniques could not bring to human-professional level. Proposes AlphaGo, which combines **deep neural networks and Monte Carlo tree search (MCTS)**. A policy network predicts the next move (initialized with SL, then strengthened with RL), and a value network evaluates the win rate of the current position. Integrating these two networks with MCTS achieved a 99.8% win rate against other Go programs and became the first program to **defeat European champion Fan Hui 5-0**. It later defeated Lee Sedol (9-dan) 4-1, creating a cultural watershed in AI history.

## Progression
- **prev** [Deep Residual Learning for Image Recognition](151210_Deep_Residual_Learning_For_Image_Recognition.md) · 151210
- **next** [Proximal Policy Optimization Algorithms](170720_Proximal_Policy_Optimization_Algorithms.md) · 170720
- **next** [Mastering Chess and Shogi by Self-Play with a General Reinforcement Learning Algorithm](171205_Mastering_Chess_And_Shogi_By_Self_Play_With_A_General_RL_Algorithm.md) · 171205
- **next** [Reward is Enough](210601_Reward_Is_Enough.md) · 210601
- **next** [AlphaGo at 10: How AI Innovation Is Paving the Path to AGI](260310_blog_alphago_at_10_how_ai_innovation_paving_path_to_agi.md) · 260310
- **next** [Eric Jang – Building AlphaGo from scratch](260515_Blog_Eric_Jang_Building_AlphaGo_From_Scratch.md) · 260515
