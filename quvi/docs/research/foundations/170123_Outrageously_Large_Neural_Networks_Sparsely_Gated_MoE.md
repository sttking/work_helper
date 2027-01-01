# Outrageously Large Neural Networks: The Sparsely-Gated Mixture-of-Experts Layer

**Source** ICLR 2017 · 2017-01-23 · [original](https://arxiv.org/abs/1701.06538) · Noam Shazeer, Azalia Mirhoseini, Krzysztof Maziarz, Andy Davis, Quoc Le, Geoffrey Hinton, Jeff Dean (Google Brain)
**Difficulty** L3 · **Verdict** CORE

## Abstract

The capacity of a neural network is limited by its number of parameters. Conditional computation — activating only part of the network on a per-example basis to dramatically increase model capacity without a proportional increase in compute cost — has been proposed in theory, but its practical implementation faced challenges on both the algorithmic and infrastructure sides. This paper introduces the **Sparsely-Gated Mixture-of-Experts (MoE) layer**, in which a layer composed of thousands of feed-forward subnetworks (experts) uses a trainable gating network to selectively activate only a few experts per example. Building models of **up to 137B parameters** on language modeling and machine translation tasks, it achieves a **more-than-1,000x increase in model capacity at minimal loss of compute efficiency** relative to prior best performance, setting a new SOTA.

## Progression
- **prev** [Dropout: A Simple Way to Prevent Neural Networks from Overfitting](140101_Dropout_A_Simple_Way_To_Prevent_Neural_Networks_From_Overfitting.md) · 140101
- **next** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **next** [Skill Weaving: Efficient LLM Improvement via Modular Skillpacks](../model_training/260521_SkillWeave_Efficient_LLM_Improvement_Via_Modular_Skillpacks.md) · 260521
- **next** [GShard: Scaling Giant Models with Conditional Computation and Automatic Sharding](200630_GShard_Scaling_Giant_Models_Conditional_Computation.md) · 200630
- **next** [Switch Transformers: Scaling to Trillion Parameter Models with Simple and Efficient Sparsity](210111_Switch_Transformers_Scaling_Trillion_Parameter_Models.md) · 210111
