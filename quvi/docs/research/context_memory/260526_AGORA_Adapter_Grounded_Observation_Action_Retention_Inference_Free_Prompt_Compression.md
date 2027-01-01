# AGORA: Adapter-Grounded Observation-Action Retention for Inference-Free Prompt Compression in LLM Agents

**Source** arXiv preprint · 2026-05-26 · [original](https://arxiv.org/abs/2605.26596) · Haoran Zhang, Zhaohua Sun (corresponding: joshsun@hku.hk — **HKU**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Standard token-level prompt compression (an extractive approach that discards low-self-information tokens) is structurally unsuited to LLM **agents**. Tokens that have low self-information but are essential to the action — such as identifiers, brackets, and action verbs — get removed during compression, causing the generated action to be rejected by the environment. AGORA compresses at the **step (observation-action) granularity** rather than the token, and operates inference-free without per-step LLM calls. It consists of (1) a format-aware structural prompt parser, (2) an always-keep floor that preserves format- and recency-critical content, and (3) a 125M-parameter relevance scorer (~2ms per step) trained with counterfactual next-action-change labels. It yields 1.0–11.5× adaptive end-to-end compression at a single fixed keep ratio, and maintains ≥75% of uncompressed performance in 8 of 9 experimental cells.

## Progression
- **peer** [A Self-Evolving Framework for Efficient Terminal Agents via Observational Context Compression (TACO)](260421_TACO_Self_Evolving_Terminal_Agent_Compression.md) · 260421 · [Closing the Social-Semantic Gap: SPSD for Edge-Based Prompt Compression in Cloud LLM Inference](260610_Paper_Closing_The_Social_Semantic_Gap_SPSD_Edge_Based_Prompt_Compression.md) · 260610
