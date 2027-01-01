# EvoScientist: Towards Multi-Agent Evolving AI Scientists for End-to-End Scientific Discovery

**Source** arXiv · 2026-03-09 · [original](https://arxiv.org/abs/2603.08127) · Yougang Lyu, Xi Zhang, Xinhao Yi, Yuyue Zhao, Shuyu Guo, Wenxiang Hu, Jan Piotrowski, Jakub Kaliski, Jacopo Urbani, Zaiqiao Meng, Lun Zhou, Xiaohui Yan (Huawei Technologies Co., Ltd.; Urbani also Vrije Universiteit Amsterdam)
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLM-powered AI scientist systems are performing end-to-end scientific discovery that includes idea generation and experiment execution, but most SOTA systems rely on **static hand-designed pipelines** and cannot adapt from accumulated interaction history. As a result they miss promising research directions, repeat failed experiments, and pursue infeasible ideas. EvoScientist is an evolving multi-agent AI scientist framework that continuously improves its research strategy through **persistent memory and self-evolution**. It consists of three specialized agents — the Researcher Agent (RA), Engineer Agent (EA), and Evolution Manager Agent (EMA) — and two persistent memory modules, ideation memory and experimentation memory. It outperforms seven open-source/commercial SOTA systems on novelty, feasibility, relevance, and clarity (with the caveat that relevance win rates dip to 36.67% against the strongest baseline) and lifts mean code-execution success 34.39% → 44.56%. Its end-to-end claim is that **all six** manuscripts it produced were accepted at ICAIS 2025.

## Progression
- **prev** [Agent Learning via Early Experience (ALEE)](../model_training/251001_agent_learning_early_experience.md) · 251001 — EvoScientist linkifies Agent Learning Early Experience as differentiation predecessor (early experience -> explicit EMA distillation)
