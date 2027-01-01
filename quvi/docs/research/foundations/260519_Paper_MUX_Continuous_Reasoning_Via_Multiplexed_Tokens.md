# MUX: Continuous Reasoning via Multiplexed Tokens

**Source** arXiv preprint · 2026-05-19 · [original](https://arxiv.org/abs/2607.18264) · Ayhan Suleymanzade, Halil Alperen Gozeten, Michael Bronstein, İsmail İlkan Ceylan, Jinwoo Kim
**Difficulty** L3 · **Verdict** CORE

## Abstract
Natural-language reasoning is **computationally bottlenecked**: each step conveys only a single subword, and many steps are spent *expressing* a thought rather than carrying out computation. **MUX** distills discrete reasoning into **continuous multiplexed latent tokens** — each latent token is trained to represent a **weighted linear superposition (multiplexing) of a span of discrete reasoning subwords**, where the superposition is **lossless by construction** and the span is **fully recoverable (demultiplexing)**. The paper proves that simple position-dependent weightings (e.g. geometric decay) support lossless multiplexing, which prevents shortcut behaviors from latent collapse, and shows multiplexed reasoning can perform **parallel exploration** in search problems. Across 32 settings over four models, MUX outperforms strong latent-reasoning baselines; probing shows the latent tokens encode faithful, interpretable reasoning.

## Progression
- **prev** [Toy Models of Superposition](220914_Toy_Models_Of_Superposition.md) · 220914
- **prev** [Loop, Think, & Generalize: Implicit Reasoning in Recurrent-Depth Transformers](260409_Loop_Think_Generalize_Implicit_Reasoning_Recurrent_Depth_Transformers.md) · 260409
