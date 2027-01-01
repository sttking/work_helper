# Mastering the Game of Go without Human Knowledge

**Source** Nature · 2017-10-18 · [original](https://www.nature.com/articles/nature24270) · David Silver, Julian Schrittwieser, Karen Simonyan, Ioannis Antonoglou, Aja Huang, Arthur Guez, Thomas Hubert, Lucas Baker, Matthew Lai, Adrian Bolton, Yutian Chen, Timothy Lillicrap, Fan Hui, Laurent Sifre, George van den Driessche, Thore Graepel, Demis Hassabis (DeepMind)
**Difficulty** L4 · **Verdict** CORE

## Abstract
Presents **AlphaGo Zero**, which reaches superhuman level at Go through reinforcement learning (self-play) alone, with no domain knowledge beyond the rules of the game — no human data, no supervision. Unlike the original AlphaGo, which was trained by supervised learning on human game records (the KGS data-set) and then reinforced via self-play, AlphaGo Zero is a complete tabula rasa: starting from random moves, after **4.9 million self-play games** in ~3 days (20 residual blocks, 700,000 mini-batches of 2,048 positions) it defeats AlphaGo Lee (the exact version that beat Lee Sedol) **100–0** — evaluated at 72 hours, under the Seoul match's 2-hour time controls, on a single machine with 4 TPUs against AlphaGo Lee's 48 TPUs. A second, larger run (40 residual blocks, ~40 days, **29 million self-play games**, 3.1M mini-batches) surpasses every prior version. ⚠️ *The doc previously said "supervised learning on 150,000 human game records" and "5 million self-play games" — this paper names no game count for AlphaGo's SL corpus (only "the KGS data-set"; the 2016 AlphaGo paper's figure is ~160k games / 30M positions), and the self-play count is 4.9M for the 3-day run.* The most dramatic demonstration of the Bitter Lesson: pure search and learning, with no injection of domain expertise, exceed human knowledge.

## Progression
- **next** [DeepSeek-R1: Incentivizing Reasoning Capability in LLMs via Reinforcement Learning](250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md) · 250122
- **next** [AlphaGo at 10: How AI Innovation Is Paving the Path to AGI](260310_blog_alphago_at_10_how_ai_innovation_paving_path_to_agi.md) · 260310
- **next** [Eric Jang – Building AlphaGo from scratch](260515_Blog_Eric_Jang_Building_AlphaGo_From_Scratch.md) · 260515
