# A Table Is Worth 64 Tokens: Pixel-level Compression for Multi-Table Document Question Answering

**Source** arXiv preprint · 2026-08-27 · [original](https://arxiv.org/abs/2608.26949) · Iñigo Alonso, Mirella Lapata (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Answering questions over real-world documents requires processing long inputs that interleave text with tables. Optical context compression, which represents context as images, promises to reduce token cost, but its effect on table understanding remains unclear. We study pixel-level table compression for question answering over documents with multiple tables, evaluating five VLMs across two benchmarks and five visual-token budgets. Representing tables as images at native resolution matches text in both performance and efficiency, but downscaling them makes models compensate the loss in readability with longer, less effective reasoning traces that cancel the expected savings. Highly downscaled tables, however, preserve enough signal to identify whether they are relevant to a question. We exploit this asymmetry with a training-free, two-step method: the model first identifies the tables needed to answer a question from a pixel-compressed context, and then reasons over those at native resolution. On long documents, our method saves 41% of total tokens and gains 7 accuracy points over single-step QA with native resolution tables. It also uses 15% fewer tokens than the most efficient single-step compressed configuration, with no accuracy loss.

## Progression
- **prev** [OCR-Memory: Optical Context Retrieval for Long-Horizon Agent Memory](260429_OCR_Memory_Optical_Context_Retrieval_Long_Horizon_Agent_Memory.md) · 260429 — the line's origin traded tokens for pixels on agent memory; this is the first member to measure the trade on tables — native-resolution images match HTML at fewer tokens, downscaling breaks cell reading but not relevance identification
- **peer** [Enhancing Agent Retrieval with Structured Chart Extraction](260827_Blog_Enhancing_Agent_Retrieval_With_Structured_Chart_Extraction.md) · 260827
- **see also** [OptiSQL: Executable SQL Generation from Optical Tokens](../nl2sql/260120_OptiSQL_Executable_SQL_From_Optical_Tokens.md) · 260120
