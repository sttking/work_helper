# Are These Modules Worth Their Cost? A Paradigm-Level Accuracy-Cost Analysis of In-context Learning Text-to-SQL

**Source** arXiv preprint · 2026-08-28 · [original](https://arxiv.org/abs/2608.28432) · Jiayan Lin, Yujia Liu, Zijin Hong, Zheng Yuan et al. (Jinan University, Hong Kong PolyU)
**Difficulty** L3 · **Verdict** CORE

## Abstract

In-context-learning text-to-SQL has gained accuracy by wrapping ever more elaborate pipelines around the base generator, but papers report aggregate end-to-end numbers and never price the individual design choices. This study instantiates 17 paradigm-level configurations across five recurring modules of the ICL pipeline under one controlled implementation, and attributes each paradigm's marginal accuracy contribution and its incurred cost across four backbones of differing capability and reasoning style. Execution-feedback refinement is the only paradigm whose benefit holds universally at consistently low cost; most other modules help only under backbone-dependent conditions. Token accounting separates the two sides: input demand tracks pipeline structure, output demand tracks backbone generation behaviour. Stacking modules improves accuracy on most backbones though the composition of gains varies with capability. The headline budgeting result is that a fixed budget is often better spent on a more elaborate pipeline over a mid-tier backbone than on upgrading to a frontier model with a lean pipeline. The findings are distilled into a cost-aware tiered guideline that transfers to five further backbones without per-paradigm search.
