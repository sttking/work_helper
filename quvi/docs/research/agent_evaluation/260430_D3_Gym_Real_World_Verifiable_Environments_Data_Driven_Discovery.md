# D3-Gym: Constructing Real-World Verifiable Environments for Data-Driven Discovery

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.27977) · Hanane Nour Moussa, Yifei Li, Zhuoyang Li, Yankai Yang, Cheng Tang, Tianshu Zhang, Nesreen K. Ahmed, Ali Payani, Ziru Chen, Huan Sun
**Difficulty** L3 · **Verdict** CORE

## Abstract

D3-Gym is a dataset of 565 tasks automatically constructed from 239 scientific repositories across 4 disciplines — computational chemistry, bioinformatics, geographic information science, and psychology & cognitive neuroscience. Candidate tasks are drawn from **AutoSDT** (Li et al. 2025) and then filtered, executed and validated; the paper's core contribution is the automated synthesis of *task-specific* evaluation scripts, which scientific repos (unlike SWE repos with unit tests) almost never ship. The verification scripts showed 87.5% pass/fail agreement with human-annotated gold scripts. Rejection-sampling fine-tuning (RFT) on trajectories sampled from the environment lifts Qwen3-32B by 7.8 absolute points on ScienceAgentBench. The environment, workflow, trajectories, and trained models are released.

**Two qualifiers the headline numbers require:**
- **The +7.8 is `SR@3` (best of three runs), not average success rate.** Qwen3-32B under RFT-Self goes 19.6 → 27.4 SR@3; its *average* SR moves 14.7 → 18.9 (+4.2). Both are in the paper's Table 2; the larger is the abstract's headline.
- **87.5% accuracy is only 2.4 points above a degenerate baseline.** A direct-prompting baseline that rejects essentially every solution scores **85.1% accuracy at 0.0% recall / 100% specificity**. The real contribution is the recall recovery — 0.0% → **66.1%**, at 91.0% specificity. Quoted alone, 87.5% carries none of that, and it is not the number that shows the method works.

## Progression