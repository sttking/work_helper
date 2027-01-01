# Efficient Multivector Retrieval with Token-Aware Clustering and Hierarchical Indexing

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.28142) · Silvio Martinico, Franco Maria Nardini, Cosimo Rulli, Rossano Venturini (ISTI-CNR / University of Pisa)
**Difficulty** L3 · **Verdict** CORE

## Abstract

ColBERT-family multivector retrieval directly compares token-level representations to achieve state-of-the-art effectiveness, but it has heavy resource requirements for cluster training, indexing, and retrieval. **Tachiom** = **T**oken-**A**ware **C**lustering and **H**ierarchical **I**ndexing for **O**ptimized **M**ultivector retrieval, built on a clustering algorithm the paper names separately as **Tac**. It exploits token-level structure to accelerate clustering, and — the architectural payoff the earlier summary omitted — the resulting scale "**enable[s] highly accurate document scoring using only centroids, avoiding expensive token-level computation**." It combines an **HNSW** graph over centroids with an optimized Product Quantization layout for final scoring. On Ms Marco-v1 and LoTTE it achieves up to **247× faster clustering** than k-means and up to **9.8× retrieval speedup over state-of-the-art systems** "while maintaining **comparable or superior** effectiveness."

⚠️ **Both headline multipliers are against the weakest comparator in their group.**
- **247×** is against **generic-AVX2 Faiss**; against **MKL-accelerated Faiss it is 84×**, and against FastKMeans-rs 230×. The paper reports all three; only the largest was recorded.
- **9.8×** is against **Warp**, and only at the *lowest* effectiveness cutoff — Warp and Igp fail to reach the higher cutoffs at all ("−" in Table 1 means "does not reach the effectiveness level"). Against **Emvb**, the strongest baseline that competes at every cutoff, the speedup is **up to 5.5×**. The paper's own range is **2.5×–9.8×**.

⚠️ **Effectiveness is understated, not overstated**: Tac delivers "**equal or superior** approximation quality at a fixed centroid budget", and Tachiom "**matches [Emvb's] peak effectiveness** despite employing **standard** PQ", whereas Emvb needs supervised **JMPQ** (which jointly trains centroids, PQ and the query encoder) or **OPQ** — so Tachiom gets there "without incurring their additional training overhead.

## Progression
- **rival** [Exploring Static Embedding Retrieval](260801_Blog_Exploring_Static_Embedding_Retrieval.md) · 260801 — makes ColBERT MaxSim cheap by centroid scoring, never asking whether the vectors must be contextual
- **see also** [On the Theoretical Limitations of Embedding-Based Retrieval](250828_Paper_On_The_Theoretical_Limitations_Of_Embedding_Based_Retrieval.md) · 250828 — multi-vector retrieval does much better than single vectors on LIMIT
