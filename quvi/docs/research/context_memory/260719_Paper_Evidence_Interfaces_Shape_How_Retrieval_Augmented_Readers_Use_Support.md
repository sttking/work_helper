# Evidence Interfaces Shape How Retrieval-Augmented Readers Use Support

**Source** arXiv preprint · 2026-07-19 · [original](https://arxiv.org/abs/2607.17108) · Junchi Liao, Jiawen Deng, Fuji Ren
**Difficulty** L2 · **Verdict** KEEP

## Abstract
In multi-hop RAG evaluation, a top-k answer score can hide **two different failures**: the retrieval window may drop part of the support chain, or it may contain support **in a form the adapted reader does not use well**. The paper names this reader-facing form of retrieved evidence an **evidence interface**. Using three support-annotated multi-hop QA benchmarks, the authors compare *matched adapted readers* trained with raw context, retrieval windows, and gold-support diagnostic renderings, which lets them distinguish support-availability failures from residual reader-interface effects. Their central methodological claim: **top-k windows become interpretable only after checking whether the complete annotated support chain survives** — when it does, short ranked windows can match or improve over raw context; when it does not, missing support explains much of the loss. Gold-support-first improves matched readers; on **2Wiki** and **MuSiQue**, a support-supervised ranker raises coverage and recovers raw-context quality **at lower prompt cost**, while retaining gold headroom. Support-removal checks further show the gains rely on **exposed evidence, not answer priors**. The prescription: on support-annotated evaluations, top-k answer scores should be reported **together with complete-support coverage**.

## Progression
