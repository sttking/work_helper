# Structures Facilitate Retrieve, Rerank, and Generate

**Source** arXiv preprint · 2026-06-02 · [original](https://arxiv.org/abs/2606.03247) · Yeqin Zhang, Haomin Fu, Xujie Zhang, Cam-Tu Nguyen — **Nanjing University** (State Key Laboratory for Novel Software Technology; School of Artificial Intelligence), China
**Difficulty** L2 · **Verdict** CORE
---

## Abstract

A document-grounded dialogue system (DGDS) answers domain-specific queries grounded in external documents. The existing retrieve-rerank-generate (Re2G) family treats a document as a **set of independent passages**, missing the structural relationships between passages (belonging to the same section, adjacent passages being grounded together). This paper proposes **SF-Re2G** (Structure-Facilitated Re2G), injecting document structure into all three stages — retrieval, reranking, and generation. The key observation is that the passages that serve as answer evidence often **cluster within the document**.

Two framings the abstract-level summary above misses. First, the *passage* itself is redefined: "we do not fix a passage length but exploit **nodes in the document graph** as passages" — each step in a procedure and **each cell in a table** is a passage, so passages are deliberately of unequal length. This answers the granularity dilemma the paper opens with (long passages carry noise, short ones lack matching context) by refusing to pick a length. Second, the structural intuition is geometric: a document's structure is a tree, and "the more semantically similar the two knowledge, the closer they are in the **hyperbolic space** formed by this document structure tree" — so multi-evidence answers draw on passages that are *near each other* in that space.

⚠️ **Calibration.** Every reference in the paper is from 2022 or earlier; the models are BERT-base (retriever), RoBERTa (reranker) and BART (generator). This is a pre-LLM DGDS pipeline paper posted as a 2026 preprint, not contemporary work.

---
