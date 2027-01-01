# Switch Transformers: Scaling to Trillion Parameter Models with Simple and Efficient Sparsity

**Source** JMLR 2022 · 2021-01-11 · [original](https://arxiv.org/abs/2101.03961) · William Fedus, Barret Zoph, Noam Shazeer (Google Brain)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Building on the MoE of [Outrageously Large Neural Networks](170123_Outrageously_Large_Neural_Networks_Sparsely_Gated_MoE.md) (2017) and the distributed-training infrastructure of [GShard](200630_GShard_Scaling_Giant_Models_Conditional_Computation.md) (2020), this paper **radically simplifies** MoE routing, raising its practicality a notch. The key innovations are (1) **simplifying the existing top-2 to top-1** — each token selects only a single expert, halving routing computation and communication; (2) **selective precision**: training only the interior of the MoE layer in FP32 and the rest in bfloat16, securing stability and efficiency at once; and (3) applying it to the T5 architecture to achieve **up to a 7x pre-training speedup with the same compute resources**, demonstrating that a 1.6T-parameter model is 4x faster than T5-XXL. It also confirms improvements in a multilingual setting spanning 101 languages.

## Progression
- **prev** [Outrageously Large Neural Networks: The Sparsely-Gated Mixture-of-Experts Layer](170123_Outrageously_Large_Neural_Networks_Sparsely_Gated_MoE.md) · 170123
- **prev** [GShard: Scaling Giant Models with Conditional Computation and Automatic Sharding](200630_GShard_Scaling_Giant_Models_Conditional_Computation.md) · 200630
