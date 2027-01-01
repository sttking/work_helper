# OmniMem: Autoresearch-Guided Discovery of Lifelong Multimodal Agent Memory

**Source** arXiv preprint · 2026-04-01 · [original](https://arxiv.org/abs/2604.01007) · Jiaqi Liu, Zipeng Ling, Shi Qiu, Yanqing Liu, Siwei Han, Peng Xia, Haoqin Tu, Zeyu Zheng, Cihang Xie, Charles Fleming, Mingyu Ding, Huaxiu Yao
**Difficulty** L2 · **Verdict** CORE

## Abstract

AI agents increasingly operate over ever-longer time horizons, yet their ability to retain, organize, and recall multimodal experience remains a key bottleneck. Building effective lifelong memory requires exploring a vast design space spanning architecture, retrieval strategy, prompt engineering, and data pipeline — a space too large and too interconnected to be handled by manual exploration or traditional AutoML. This work deploys an autonomous research pipeline to discover OmniMem, a unified multimodal memory framework for lifelong AI agents. Starting from a naïve baseline (LoCoMo F1=0.117), the pipeline autonomously runs ~50 experiments across two benchmarks, diagnosing failure modes, proposing architectural modifications, and fixing data pipeline bugs — with no human in the inner loop. The resulting system achieves state-of-the-art on both benchmarks, improving F1 by +411% on LoCoMo (0.117→0.598) and +214% on Mem-Gallery (0.254→0.797). The most impactful discoveries are not hyperparameter tuning but bug fixes (+175%), architectural changes (+44%), and prompt engineering (+188%) — each of which exceeds the cumulative contribution of all hyperparameter tuning. We present a taxonomy of 6 discovery types and 4 properties that make multimodal memory particularly well-suited to autoresearch.

## Progression
