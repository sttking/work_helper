# Exploring Static Embedding Retrieval

**Source** LlamaIndex · 2026-08-01 · [original](https://www.llamaindex.ai/blog/exploring-static-embedding-retrieval) · Logan Markewich (LlamaIndex)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Late-interaction MaxSim scoring does not work over static embeddings, because MaxSim presumes contextualized token vectors and static vectors are by definition not contextual.
- A ~530k-parameter convolutional mixer bolted onto the frozen table recovers it — 0.5258 mean NDCG@10, 94% of MiniLM-L6 at roughly 100× the speed.
- Both obvious repairs fail: a MaxSim-native ColBERT teacher makes retrieval *worse*, and fine-tuning the 32M table barely moves the score.

## Progression
This attaches to `context_memory`'s retrieval-efficiency line where the static-embedding sub-thread meets the multivector / late-interaction sub-thread. The nearest prior is the same org's [「SemTools: Coding Agents」](250905_SemTools_Coding_Agents.md), which used model2vec static embeddings at query time with no index — but only *consumed* them, never asking what their per-token structure could support. On the multivector side, [「TACHIOM: Efficient Multivector Retrieval via Token-Aware Clustering and Hierarchical Indexing」](260430_TACHIOM_Efficient_Multivector_Retrieval_Token_Aware_Clustering_Hierarchical_Indexing.md) makes ColBERT-style MaxSim cheap by centroid-only scoring while never questioning whether the vectors must be contextual; [「AutoIndex: Learning Representation Programs for Retrieval」](260721_Paper_AutoIndex_Learning_Representation_Programs_For_Retrieval.md) sits on the same cost/quality axis from the learned-index side.

The claim-level delta is the **incompatibility claim** — "MaxSim assumes contextualized vectors and static embeddings are not contextual" — supported by two clean negative results that no corpus neighbour states. This is the same org's second static-embedding installment but a different claim rather than a repackaging, so no series cap applies; saturation is a sparse bridge (one direct neighbour on the static-embedding sub-thread, the adjacent multivector spot moderately covered).

- **prev** [SemTools: Are Coding Agents All You Need?](250905_SemTools_Coding_Agents.md) · 250905 — same org's first static-embedding entry — consumed model2vec vectors at query time without questioning their structure
- **rival** [Efficient Multivector Retrieval with Token-Aware Clustering and Hierarchical Indexing](260430_TACHIOM_Efficient_Multivector_Retrieval_Token_Aware_Clustering_Hierarchical_Indexing.md) · 260430 — makes ColBERT MaxSim cheap by centroid scoring, never asking whether the vectors must be contextual
- **peer** [AutoIndex: Learning Representation Programs for Retrieval](260721_Paper_AutoIndex_Learning_Representation_Programs_For_Retrieval.md) · 260721
