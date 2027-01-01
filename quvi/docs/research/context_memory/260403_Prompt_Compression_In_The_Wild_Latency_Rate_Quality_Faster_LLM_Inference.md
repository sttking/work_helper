# Prompt Compression in the Wild: Measuring Latency, Rate Adherence, and Quality for Faster LLM Inference

**Source** arXiv · 2026-04-03 · [original](https://arxiv.org/abs/2604.02985) · Cornelius Kummer, Lena Jurkschat, Michael Färber, Sahar Vahdati — **ScaDS.AI Dresden/Leipzig, CIDS, TU Dresden** (funded by BMBF SCADS22B and the Saxon SMWK)
**Difficulty** L2 · **Verdict** CORE

## Abstract
It addresses the problem that, in RAG systems, the long retrieved context becomes a major bottleneck of LLM inference latency. It is the first study to systematically and at scale validate whether prompt compression offsets the preprocessing overhead and achieves real end-to-end speedup. It tested thousands of runs and 30,000 queries across several open-source LLMs and three GPU classes. It separately measures compression overhead and decoding latency while tracking output quality and memory usage. The abstract's headline: LLMLingua achieves **up to 18% end-to-end speedup** when prompt length, compression ratio and hardware capacity are well matched, quality "statistically unchanged" across summarization, code generation and QA; **memory cut by up to 75%**, with the largest gains beyond **~5k-token prompts**; workloads offloadable to commodity cards for **+0.3 s** latency; and an open-source profiler predicting the per-model/hardware break-even point.

⚠️ **The body is considerably more negative than the abstract, and the two disagree on one point that matters here.** §5: "In realistic scenarios involving **optimized inference frameworks**, we found **no substantial improvement** in end-to-end latency… Speed-ups greater than **1.3×** were only observed when using **non-optimized frameworks**, high-end GPUs such as the A100, or **very long prompts exceeding 10,000 tokens combined with compression rates above 4×." And on quality: "Response quality **varied significantly across tasks**: summarization and question answering remained robust under compression, whereas **code completion, synthetic tasks, and few-shot examples were sensitive or unsuitable**" — the opposite of the abstract's "unchanged … code generation."

## Progression
Rather than reducing inference cost by switching models according to query complexity, this paper validates, through large-scale experiments, the real-world utility of compressing the prompt itself to reduce decoding latency.

- **next** [Closing the Social-Semantic Gap: SPSD for Edge-Based Prompt Compression in Cloud LLM Inference](260610_Paper_Closing_The_Social_Semantic_Gap_SPSD_Edge_Based_Prompt_Compression.md) · 260610 — Earlier cloud-side prompt-compression latency/quality study
