# REALM: Retrieval-Augmented Language Model Pre-Training

**Source** arXiv · 2020-02-10 · [original](https://arxiv.org/abs/2002.08909) · Kelvin Guu, Kenton Lee, Zora Tung, Panupong Pasupat, Ming-Wei Chang (Google Research)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper proposes **REALM (Retrieval-Augmented Language Model)**, which combines a **latent knowledge retriever** into language model pre-training. Whereas conventional language models implicitly store world knowledge in model parameters, REALM learns from the pre-training stage onward to **retrieve and use an external corpus such as Wikipedia**, and on open-domain QA it achieves a **4-16% absolute accuracy improvement** over prior approaches. The retriever is trained by a purely performance-based signal with no relevance labels: a document is rewarded exactly when it "performs better than expected" against the model's own marginal. Four injected inductive biases carry the result — salient span masking, a null document, an exclusion rule against trivial retrievals, and an Inverse Cloze Task warm start — and an asynchronous MIPS index refresh makes learning the document encoder tractable at all. The cleanest claim in the paper is the ORQA comparison: identical size, fine-tuning setup, hyperparameters and data, so the gain is "purely due to better pre-training methods."

## Progression
- **next** [Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks](../foundations/200522_Retrieval_Augmented_Generation_For_Knowledge_Intensive_NLP_Tasks.md) · 200522
- **next** [Integrating Chain-of-Thought into Generative Retrieval: A Preliminary Study](260522_Paper_Integrating_Chain_Of_Thought_Generative_Retrieval.md) · 260522
