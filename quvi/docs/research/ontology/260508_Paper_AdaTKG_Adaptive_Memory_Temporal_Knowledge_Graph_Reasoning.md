# AdaTKG: Adaptive Memory for Temporal Knowledge Graph Reasoning

**Source** arXiv preprint · 2026-05-08 · [original](https://arxiv.org/abs/2605.07121) · Seunghan Lee, Jun Seo, Jaehoon Lee, Sungdong Yoo, Minjae Kim, Tae Yoon Lim, Dongwan Kang, Hwanil Choi, SoonYoung Lee, Wonbin Ahn — **code available** (linked from the abstract page). License CC BY-NC-ND 4.0
**Difficulty** L2 · **Verdict** KEEP

## Abstract

A Temporal Knowledge Graph (TKG) represents time-stamped relational facts to support reasoning about evolving events. Existing methods produce *static* entity-level representations derived from learned parameters. Following 「Not All Memories Age the Same(260422)」, which learned per-entity velocity-volatility-based decay rates, this paper models the entity as an **adaptive process** that is refined through the interactions it participates in. **AdaTKG** maintains a memory per entity and updates it on each observed interaction, with prediction improving as memory accumulates continuously. Memory updating uses a learnable exponential moving average governed by a **single shared scalar** rather than separate per-entity parameters, "**enabling AdaTKG to handle entities unseen during training**." "Extensive experiments confirm consistent gains over TKG baselines."

🔴 **The load-bearing design principle, stated in §5.1 and absent from this document**: "it is crucial that **memory is treated as an internal state, not as a learnable parameter**… the buffer `{m_e}` itself **carries no trainable weight**; instead, all learnable capacity resides in the **shared update rule**, which is parameterized in an **entity-agnostic** manner. Consequently, **AdaTKG's gain does not arise from per-entity knowledge stored in `m_e`**, but from the shared update rule learning to exploit **a new information channel that opens at inference time**." The paper is also explicit that EMA is incidental: "our focus is **not on the EMA operator itself** but on **endowing each entity with adaptivity** through a per-entity memory.

## Progression
- **next** [Strikingness-Aware Evaluation for Temporal Knowledge Graph Reasoning](260513_Paper_Strikingness_Aware_Evaluation_Temporal_Knowledge_Graph_Reasoning.md) · 260513
- **next** [Short-Term-to-Long-Term Memory Transfer for Knowledge Graphs under Partial Observability](260521_Short_Term_To_Long_Term_Memory_Transfer_Knowledge_Graphs_Partial_Observability.md) · 260521
