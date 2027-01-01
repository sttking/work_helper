# When Agents Look the Same: Quantifying Distillation-Induced Similarity in Tool-Use Behaviors

**Source** arXiv preprint (cs.CL) · 2026-04-23 · [original](https://arxiv.org/abs/2604.21255) · Chenghao Yang¹², Yuning Zhang¹², Zhoufutu Wen³†, Tao Gong¹²†, Jiaheng Liu⁴, Qi Chu¹², Nenghai Yu¹² (¹School of Cyber Science and Technology, **USTC**; ²Anhui Province Key Laboratory of Digital Security; ³**M-A-P**; ⁴**NJU**. †corresponding)
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/Syuchin/AgentEcho

## Abstract

Model distillation is the main driver of LLM agent progress, but it causes behavioral homogenization. Many agents share nearly identical reasoning steps and failure modes, raising the possibility that they are distilled echoes of a few dominant teachers. Existing metrics fail to distinguish mandatory behaviors essential to task success from non-mandatory patterns that reflect a model's autonomous preferences. This paper proposes two complementary metrics — Response Pattern Similarity (RPS, verbal alignment) and Action Graph Similarity (AGS), which models tool-use as a directed graph. Evaluating 18 models from 8 providers against Claude Sonnet 4.5 (thinking) on τ-Bench / τ²-Bench, within-family pairs are 5.9 pp higher in AGS than cross-family pairs, and Kimi-K2 (thinking) reaches 82.6%/94.7%, exceeding Anthropic's own Opus 4.1. In a controlled distillation experiment, AGS distinguishes teacher-specific convergence from general improvement, and RPS and AGS capture different behavioral dimensions (Pearson r = 0.491).

## Progression
