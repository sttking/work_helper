# Continual Calibration: Coverage Can Collapse Before Accuracy in Lifelong LLM Fine-Tuning

**Source** arXiv preprint · 2026-04-27 · [original](https://arxiv.org/abs/2604.23987) · Ibne Farabi Shihab (corresponding, ishihab@iastate.edu), Sanjeda Akter, Anuj Sharma — Iowa State University (Dept. of Computer Science; Dept. of Civil, Construction & Environmental Engineering)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**Whereas [MSSR(260310)](260310_MSSR_Memory_Aware_Adaptive_Replay_Continual_LLM_Fine_Tuning.md)·Grow-Dont-Overwrite(260309)·Low-Rank-Reduces-Forgetting(260329) addressed forgetting-mitigation mechanisms, this work quantifies a new failure mode in which calibration collapses via coverage collapse during lifelong fine-tuning.**

LLM continual learning is typically evaluated by accuracy retention under sequential fine-tuning. This paper argues that this view is incomplete — because uncertainty reliability collapses faster and more steeply than top-1 performance. Measuring conformal coverage and calibration error across 3 model families and 8 task sequences (mostly classification and multiple-choice), coverage loss in the classification setting reached **3.4× ± 0.5×** the accuracy loss, and in the most extreme case coverage dropped from 0.92 → 0.61 while accuracy stayed within 3 points of the baseline. Standard continual-learning methods preserve accuracy but do not automatically preserve coverage. The authors propose **calibration replay**, a lightweight post-hoc procedure that refits the conformal threshold using a per-task held-out buffer, recovering coverage to within 2 points of nominal at buffer size m=200.

## Progression
- **prev** [MSSR: Memory-Aware Adaptive Replay for Continual LLM Fine-Tuning](260310_MSSR_Memory_Aware_Adaptive_Replay_Continual_LLM_Fine_Tuning.md) · 260310
- **next** [On-Policy Replay for Continual Supervised Fine-Tuning](260528_On_Policy_Replay_Continual_Supervised_Fine_Tuning.md) · 260528
