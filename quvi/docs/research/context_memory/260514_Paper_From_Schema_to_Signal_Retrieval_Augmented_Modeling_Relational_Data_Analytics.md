# From Schema to Signal: Retrieval-Augmented Modeling for Relational Data Analytics

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.14464) · Lingze Zeng, Shaofeng Cai, Changshuo Liu (**National University of Singapore**), Zhongle Xie, Beng Chin Ooi (**Zhejiang University**), Yuncheng Wu (**Renmin University of China**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

The greatest difficulty in applying deep neural networks to relational database analytics is handling schema-level structural information (foreign keys, table hierarchy) and attribute-level semantics (column values, types) at the same time. This paper proposes the **Retrieval-Augmented Modeling (RAM)** framework to model relational data in a retrieval-augmented manner that combines graph structure and attribute semantics. The core idea is to treat a tuple's attributes like tokens and to construct contextual documents via random walks to extract semantic relationships between tuples. It introduces two augmentation techniques: **ATRA** (Intr**A**-Table Retrieval-Augment), which uses intra-table relevance as positive pairs for **self-supervised contrastive learning**, and **ETRA** (Int**E**r-Table Retrieval-Augment), which **adds new inter-table shortcut edges between semantically related tuples**. It outperforms 12 baselines across five real-world relational databases and 13 prediction tasks.

⚠️ **The paper's target is the rigidity of FK-defined structure, not its absence.** Its stated complaint about prior work is that it "rel[ies] **strictly on schema-defined graphs**, which overlook implicit semantic signals embedded in tuple attributes and **suffer from rigid connectivity**." Both augmentations exist to add links the schema does not contain — which is the opposite of the "ETRA follows FK join paths" reading recorded earlier.
