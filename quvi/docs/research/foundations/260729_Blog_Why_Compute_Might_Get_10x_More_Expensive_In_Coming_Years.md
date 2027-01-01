# Why compute might get 10x more expensive in coming years

**Source** Dwarkesh Patel · 2026-07-29 · [original](https://www.dwarkesh.com/p/why-compute-might-get-10x-more-expensive) · Dwarkesh Patel (Dwarkesh Podcast)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: the argument below was reconstructed by structured extraction against the live page (headline claims, figures, and reasoning steps), not from a full transcription. Quantitative asides outside the questions posed may be missing; every number recorded here was returned by the source page. Confirmed *absent* from the piece: GPU depreciation schedules, HBM/DRAM pricing, and any token-price-vs-GPU-hour-price decomposition.

## Summary
- The consensus that compute gets cheaper is about to invert: revenue is 10x-ing a year against compute 3x-ing, and an accounting identity says something has to absorb the gap.
- Only three absorbers exist — margins, price, mix — and two are nearly spent: margins already went 40% to over 80%, and inference already went a quarter of compute to about half.
- Supply cannot take over, since the largest term in the 3x is wafer reallocation and it saturates at 86% of N3 in 2027 — after which price is set by displaced labor, not by cost.

## Progression
This extends the [Progression AF(blog)-COMPUTE](AGENTS.md) line — the compute/token economy — by **flipping its price vector**. Where [「DeepSeek, China, OpenAI, NVIDIA, xAI, TSMC, Stargate, and AI Megaclusters」](250202_deepseek_china_nvidia_megaclusters_lex_fridman.md) established the line's empirical baseline by decomposing a 27x price *drop*, and 「Dylan Patel — The Single Biggest Bottleneck to Scaling AI Compute」 gave the supply-side physical ceiling (CoWoS·HBM·EUV through 2030), and 「The Supply and Demand of AI Tokens — Dylan Patel Interview」 quantified the demand side and the margin expansion (low-30s → 72%+), this post is the first entry in the line to **name a price multiple and a mechanism for it going up**. It takes 260313's supply ceiling and 260423's margin trajectory as *inputs already spent* and asks what is left to absorb the demand — concluding that only price is. Its forcing function is demand-side — price set by displaced labor rather than by any supply ceiling — and it stands against [「LLMflation — LLM Inference Cost is Going Down Fast」](../agent_engineering/241112_blog_llmflation_inference_cost_going_down_fast.md)'s monotone-decline thesis. The scarcity question it raises at the end is the one [「What Remains Scarce After AGI」](260604_Blog_What_Remains_Scarce_After_AGI.md) treats directly.

- **rival** [LLMflation — LLM Inference Cost is Going Down Fast](../agent_engineering/241112_blog_llmflation_inference_cost_going_down_fast.md) · 241112 — Monotone inference-cost decline vs a 10-15x price rise; opposite price vectors on the same market
- **see also** [Alex Imas and Phil Trammell – What remains scarce after AGI?](260604_Blog_What_Remains_Scarce_After_AGI.md) · 260604
