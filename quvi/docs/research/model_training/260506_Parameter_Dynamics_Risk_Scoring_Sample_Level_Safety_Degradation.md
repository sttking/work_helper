# From Parameter Dynamics to Risk Scoring: Quantifying Sample-Level Safety Degradation in LLM Fine-tuning

**Source** arXiv preprint · 2026-05-06 · [original](https://arxiv.org/abs/2605.04572) · Xiao Wang, Yifei Zhang, YongKang Liu, Xiaocui Yang, Zihan Wang, Shi Feng, Daling Wang
**Difficulty** L3 · **Verdict** CORE

## Abstract

An LLM's safety alignment is highly fragile — safety behavior trained on millions of preference examples vanishes even after fine-tuning on a handful of benign samples.
**Whereas 「Dynamic Adversarial FT (260429)」 analyzed the reorganization of refusal geometry on the *model side*, this paper moves to the *data side*: it analyzes the dynamics by which benign FT drifts parameters in an unsafe direction and proposes SQSD, which scores each sample's contribution to safety degradation, showing strong transferability across architecture·scale·PEFT.** The authors analyze parameter dynamics to show how benign fine-tuning drifts parameters in an unsafe direction. Building on this, they propose **SQSD (Sample-Level Quantification of Safety Degradation)** — quantifying each training sample's contribution to safety degradation via risk scoring. Experiments confirm that SQSD effectively quantifies sample-level fine-tuning risk and exhibits strong transferability across model architecture, parameter scale, and parameter-efficient methods.

## Progression
