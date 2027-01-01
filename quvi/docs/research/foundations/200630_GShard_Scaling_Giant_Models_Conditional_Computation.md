# GShard: Scaling Giant Models with Conditional Computation and Automatic Sharding

**Source** ICLR 2021 · 2020-06-30 · [original](https://arxiv.org/abs/2006.16668) · Dmitry Lepikhin, HyoukJoong Lee, Yuanzhong Xu, Dehao Chen, Orhan Firat, Yanping Huang, Maxim Krikun, Noam Shazeer, Zhifeng Chen (Google)
**Difficulty** L3 · **Verdict** CORE

## Abstract

The theoretical viability of MoE was demonstrated in [Outrageously Large Neural Networks](170123_Outrageously_Large_Neural_Networks_Sparsely_Gated_MoE.md) (2017), but actually **training and serving it stably** across thousands of accelerators was a separate engineering problem. Through a module composed of a lightweight parallel-annotation API and an XLA compiler extension, GShard makes it possible to express diverse parallel computation patterns with minimal changes to existing model code. Using this, it **trained a 600B-parameter** multilingual neural machine translation Transformer MoE model on **2,048 TPU v3** chips **in just 4 days**, setting a new SOTA on 100-languages → English translation.

## Progression
- **prev** [Outrageously Large Neural Networks: The Sparsely-Gated Mixture-of-Experts Layer](170123_Outrageously_Large_Neural_Networks_Sparsely_Gated_MoE.md) · 170123
- **next** [Switch Transformers: Scaling to Trillion Parameter Models with Simple and Efficient Sparsity](210111_Switch_Transformers_Scaling_Trillion_Parameter_Models.md) · 210111
