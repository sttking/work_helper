# The Context Gathering Decision Process: A POMDP Framework for Agentic Search

**Source** arXiv preprint · 2026-05-07 · [original](https://arxiv.org/abs/2605.07042) · Chinmaya Kausik (**University of Michigan**; work initiated as an intern at Netflix), Adith Swaminathan, Nathan Kallus (**Netflix**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLM agents are deployed in environments where the relevant state — codebases, enterprise DBs, conversation history — far exceeds the context window. On top of the context-strategy framework established by [Context Engineering Survey](251030_context_engineering.md), this paper adds a **POMDP formalization** that makes partial observability explicit. Without explicit infrastructure, an agent's working memory degrades into a lossy representation, causing repetitive looping and premature stopping. This paper formalizes the problem as a **Context Gathering Decision Process (CGDP)** — a special POMDP — and models LLM behavior as approximate Thompson Sampling within the CGDP. On top of that, it introduces (1) a predicate-based **persistent belief state** that bounds context while preserving multi-hop reasoning, and (2) a **programmatic exhaustion gate** that halts unproductive search while avoiding premature stopping. Across 4 methods × 3 QA domains, it verifies effects of multi-hop reasoning **up to** +11.4% and token savings **up to** −39% (with no performance loss). Both figures are the paper's own "up to" ceilings, not typical values — the per-cell results are below.

**The four methods are named, and each is mapped to a specific diagnosed failure** (§4.2): **IRCoT** (implicit belief state), **ReAct** (inefficient exploration), **MemGPT** (unreliable metacognition), **Iter-RetGen** (memoryless by design). The framework's claim is that these are four different symptoms of the same CGDP pathology.

## Progression
- **prev** [Context Engineering 2.0](251030_context_engineering.md) · 251030
- **next** [Contexting as Recommendation: Evolutionary Collaborative Filtering for Context Engineering](260515_Contexting_As_Recommendation_Evolutionary_Collaborative_Filtering_Context_Engineering.md) · 260515
- **next** [Neuro-Symbolic Meta-Policies for Temporal Knowledge-Graph Memory under Partial Observability](260720_Paper_Neuro_Symbolic_Meta_Policies_For_Temporal_Knowledge_Graph_Memory_Under_Partial_Observability.md) · 260720
- **rival** [3x Faster Search: Parallel Test-Time Scaling with Instructed-Retriever-1](260604_Blog_3x_Faster_Search_Parallel_Test_Time_Scaling_Instructed_Retriever_1.md) · 260604 — Parallel retrieval compute vs sequential belief-state accumulation
