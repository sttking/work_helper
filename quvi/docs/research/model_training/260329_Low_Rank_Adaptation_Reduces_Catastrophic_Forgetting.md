# Low-Rank Adaptation Reduces Catastrophic Forgetting in Sequential Transformer Encoder Fine-Tuning: Controlled Empirical Evidence and Frozen-Backbone Representation Probes

**Source** arXiv preprint · 2026-03-29 · [original](https://arxiv.org/abs/2603.27707) · Ashish Pandey
**Difficulty** L2 · **Verdict** CORE

## Abstract
**As the next step in the forgetting-mitigation progression (260305→260309→260310), this paper analyzes the mechanism by which low-rank adaptation reduces forgetting.**

Sequential fine-tuning of pretrained language encoders causes the catastrophic forgetting problem of overwriting prior capabilities, yet the forgetting behavior of parameter-efficient update methods has not been sufficiently characterized. This study shows that, in sequential training of RTE→MRPC→CoLA→SST-2 on BERT-base, full fine-tuning's average forgetting is 19.9%±4.8%, whereas standard LoRA (r=8, query/value) drops it dramatically to 0.6%±1.4% (p=0.002, Cohen's d=3.12). Through a frozen-backbone representation probe, it demonstrates that LoRA's stability stems chiefly from preserving a shared feature scaffold via backbone freezing. It also discovers a threshold phenomenon where forgetting drops sharply once roughly more than 95% of parameters are frozen.

## Progression
- **next** [Fine-Tuning Without Forgetting via Loss-Adaptive Learning Rates](260519_Paper_Fine_Tuning_Without_Forgetting_Via_Loss_Adaptive_Learning_Rates.md) · 260519
- **peer** [The Fine-Tuning Trap: Evaluating Negative Transfer and the Role of PEFT in Sub-1B Mathematical Reasoning](260605_The_Fine_Tuning_Trap_Negative_Transfer_PEFT_Sub_1B_Mathematical_Reasoning.md) · 260605
