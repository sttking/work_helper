# The AI Brick Wall — A Practical Limit For Scaling Dense Transformer Models, and How GPT-4 Will Break Past It

**Source** SemiAnalysis · 2023-01-24 · [original](https://newsletter.semianalysis.com/p/the-ai-brick-wall-a-practical-limit) · Dylan Patel (SemiAnalysis)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: partially paywalled — the gated remainder is unverified.

## Summary
- Patel argues dense transformer scaling is hitting a practical wall: FLOPS utilization tops out near 60%, and cost explodes nonlinearly past a trillion parameters.
- From a $1.50/GPU-hour A100 baseline he prices Chinchilla-optimal training at ~$300M for 1T parameters and ~$30B for 10T — where dense scaling stops being payable.
- The real wall is inference, not training, since a dense trillion-parameter model is memory-bandwidth-bound per token; so he predicts GPT-4 goes sparse via MoE.

## Progression
This post is a pioneering analysis that, as of January 2023, quantified the physical and economic limits of dense transformer scaling. It presents, together with a cost model, why the practical utilization ceiling of large-scale clusters is ~60%. The MoE prediction later proved correct in SemiAnalysis's GPT-4 architecture analysis published in July 2023, and the measured benchmarks in "MI300X vs H100 vs H200 Benchmark Part 1: Training" (241222) inherit this post's MFU framework. It is also the document that provided the theoretical foundation for the memory bandwidth bottleneck discussed in "Scaling, Memory Wall, and the Rise and Roadmap of HBM" (250812).

- **next** [DeepSeek, China, OpenAI, NVIDIA, xAI, TSMC, Stargate, and AI Megaclusters](250202_deepseek_china_nvidia_megaclusters_lex_fridman.md) · 250202
