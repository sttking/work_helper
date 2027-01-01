# RAGognizer: Hallucination-Aware Fine-Tuning via Detection Head Integration

**Source** arXiv preprint · 2026-04-17 · [original](https://arxiv.org/abs/2604.15945) · Fabian Ridder, Laurin Lessel, Malte Schilling — Computer Science Department, **University of Münster**, Germany (CC BY-SA 4.0)
**Difficulty** L3 · **Verdict** CORE

## Abstract

RAG augments LLM input with external information (recent and domain-specific knowledge), but the model still produces closed-domain hallucinations not supported by the retrieved context.
**Where [Self-RAG(231017)](231017_Self_RAG_Learning_To_Retrieve_Generate_Critique.md) inserted reflection tokens inline within the generation flow to self-critique, this paper redesigns the approach by separating detection from generation: it isolates hallucination detection as a direct training signal for a separate detection head and jointly optimizes it with the LM — token-level hallucination detection SOTA, with a substantial reduction in hallucination rate at generation time (without degrading language quality).**
Existing detection approaches treat hallucination as a post-hoc problem and rely on black-box consistency checks or probes on top of frozen internal representations. This paper shows that **internal-state-based hallucination detection can also be used as a direct training signal**. It proposes RAGognize (a naturally occurring closed-domain hallucination dataset with token-level annotations) and RAGognizer (which combines a lightweight detection head with the LLM to jointly optimize the LM and hallucination detection). This joint objective forces the model to improve the internal-state separability related to hallucination while generating well-formed, meaningful responses. It achieves token-level hallucination detection SOTA across multiple benchmarks and substantially reduces the hallucination rate at generation time — without degrading language quality or relevance.

## Progression
- **prev** [Self-RAG: Learning to Retrieve, Generate, and Critique through Self-Reflection](231017_Self_RAG_Learning_To_Retrieve_Generate_Critique.md) · 231017
- **next** [Ask Only When Needed: Proactive Retrieval from Memory and Skills for Experience-Driven Lifelong Learning](260422_ProactAgent_Ask_Only_When_Needed_Proactive_Retrieval.md) · 260422
- **next** [Trust or Abstain? A Self-Aware RAG Approach](260520_Paper_Trust_Or_Abstain_Self_Aware_RAG_SABER.md) · 260520
- **see also** [Navigating Unreliable Parametric and Contextual Knowledge: Explicit Knowledge Conflict Resolution for LLM Inference](260618_Paper_Navigating_Unreliable_Parametric_And_Contextual_Knowledge_Explicit_Knowledge_Conflict_Resolution_For_LLM_Inference.md) · 260618
