# Inference Economics of Enterprise Coding Agents: A Case Study of Cloud vs. On-Premise LLMs

**Source** arXiv preprint (cs.SE) · 2026-07-13 · [original](https://arxiv.org/abs/2607.13080) · Sheng-Wei Peng, Yi-Hsun Lin, Yi-Pei Lee (affiliations not stated in the source)
**Difficulty** L1 · **Verdict** CORE

## Abstract

This paper is a **longitudinal case study** of the economic trade-off between API-based frontier models and on-premise quantized open-weights models when both drive an enterprise **coding agent**. The cloud arm runs **Claude Opus 4.7/4.8 with prompt caching**; the on-premise arm runs a **GLM-5.1/5.2** configuration quantized to **NVFP4** on **NVIDIA Blackwell** hardware. The headline is that the self-hosting cost advantage is real but far narrower than the "why local" advocacy assumes, and it is bought at a measurable **quality tax**: prompt caching achieves a 99.3% hit rate and cuts realized API cost by 88.6% to an effective **$0.57 per million tokens**, while the on-premise amortized unit cost is **$2.83 per million tokens** under shared GPU allocation. On raw token TCO the local deployment still saves **40.1%** under favorable local (Taiwan-market, shared-allocation) conditions — but the quantized model's **Fix Commit Ratio (FCR)** is **74.9%** versus **45.9%** for the Claude configuration, i.e. **2.6×–4.9× higher repair odds** across difficulty tiers, plus non-monetary developer friction (slower commit cadence, debugging delays). The contribution is the *first measured* answer to the self-host-vs-API decision for coding agents, replacing advocacy with a break-even accounting that nets the defect penalty against the token saving.

## Progression
- **see also** [Agentic NL2SQL to Reduce Computational Costs](../nl2sql/251016_Agentic_NL2SQL_to_Reduce_Computational_Costs.md) · 251016 · [How Cortex AI Function Studio can help improve quality while reducing AI inference costs](260721_Blog_How_Cortex_AI_Function_Studio_Can_Help_Improve_Quality_While_Reducing_AI_Inference_Costs.md) · 260721
