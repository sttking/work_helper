# TRACER: Per-Tool Context Retention for LLM Agents via Consequence-Attributed Reinforcement Learning

**Source** arXiv preprint · 2026-08-29 · [original](https://arxiv.org/abs/2608.29363) · Ziqi Lin, Ye Wu, Mengying Yang, Xu Liu, Yizhou Liu, Qiang Ke, Qin Guo (affiliations not listed in the arXiv HTML)
**Difficulty** L3 · **Verdict** KEEP

## Abstract

Enterprise data agents chain many tool calls over multiple reasoning steps and routinely accumulate hundreds of thousands of context tokens per session. Existing compressors allocate a retention budget without asking what removing a particular tool output will cost downstream, so aggressive compression triggers tool re-invocations that eat the savings — the paper's **compression–consequence gap**. TRACER reframes compression as a sequential per-tool decision: a lightweight REINFORCE policy assigns query-conditioned retention ratios using only the information available at each compression event, under an objective that jointly counts task success, total token consumption, and post-compression tool re-invocations. Credit assignment is sharpened by a learned outcome model that compares the predicted consequence of the chosen retention ratio against fully retaining that tool output. On held-out production queries across three compressor backends, TRACER cuts total token consumption by 29–46% versus keeping all context at comparable or higher task success, and adds 15–18% savings over a static tool-type-conditional policy. The policy transfers across agent backbones and compressor architectures, and saves 18–25% on five held-out LOCA-bench environments.

