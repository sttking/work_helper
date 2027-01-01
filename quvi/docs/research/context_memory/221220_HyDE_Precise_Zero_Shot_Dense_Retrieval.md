# Precise Zero-Shot Dense Retrieval without Relevance Labels (HyDE)

**Source** arXiv · 2022-12-20 · [original](https://arxiv.org/abs/2212.10496) · Luyu Gao, Xueguang Ma, Jimmy Lin, Jamie Callan (Carnegie Mellon University; University of Waterloo)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper proposes **HyDE (Hypothetical Document Embeddings)**, which performs effective dense retrieval **without labels (zero-shot)**: instead of embedding the query directly, an LLM is asked to **generate a hypothetical document** that answers the query, and that document is embedded to compute similarity against real documents. The hypothetical document may be factually inaccurate, but it **contains patterns, terminology, and structure** similar to relevant documents, and an unsupervised encoder (Contriever) captures the pattern and retrieves the actually relevant ones. HyDE significantly outperforms the SOTA unsupervised retriever Contriever and reaches performance comparable to *fine-tuned* retrievers on several tasks. The paper's own explanation of why hallucination is tolerable is the load-bearing claim: the encoder is "a **lossy compressor**" whose "**dense bottleneck filter[s] out the incorrect details**", and the second step "grounds the generated document to the actual corpus." Relevance modelling is thereby *offloaded from the representation-learning model to an NLG model*, and generating an example **replaces explicit modelling of relevance scores** — which the conclusion turns into a question: "is numerical relevance just a statistical artifact of language understanding?"

## Progression
- **next** [Integrating Chain-of-Thought into Generative Retrieval: A Preliminary Study](260522_Paper_Integrating_Chain_Of_Thought_Generative_Retrieval.md) · 260522
- **see also** [Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks](../foundations/200522_Retrieval_Augmented_Generation_For_Knowledge_Intensive_NLP_Tasks.md) · 200522
