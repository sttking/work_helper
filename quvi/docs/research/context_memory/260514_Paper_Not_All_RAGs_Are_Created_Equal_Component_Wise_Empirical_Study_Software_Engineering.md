# Not All RAGs Are Created Equal: A Component-Wise Empirical Study for Software Engineering Tasks

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.14503) · Qiang Ke, Yanjie Zhao, Haoyu Wang (**Huazhong University of Science and Technology** — Hubei Key Laboratory of Distributed System Security); Hongjin Leng (Xiamen University Malaysia); Shengming Zhao (Fudan University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

RAG systems for software engineering tasks are published with a new retriever/generator combination every time, yet there is little controlled analysis of which component actually determines performance. This paper decomposes the RAG pipeline into 4 component categories and systematically evaluates **21+ models/methods** along each axis — 4 query processing, 7 retrieval (sparse/dense/hybrid), 4 context refinement, 6 generator. Through experiments on three tasks — code generation, summarization, repair — it confirms that **retriever-side components, in particular the choice of retrieval algorithm, often exert a more significant influence than the choice of generator**. BM25, a classic lexical retriever, showed robust performance across diverse tasks.

⚠️ **The paper explicitly refuses the tidy ranking** this summary once implied: "Our findings point **not to a simple hierarchy of components**, but to a complex interplay between task profiles and RAG pipeline design," and "no single RAG configuration is universally optimal."

**A second contribution the abstract-level summary missed entirely.** Beyond the study, the paper builds and open-sources an **LLM-driven adaptive RAG framework** (§3.3) that turns the empirical findings into a rule base and applies them automatically. Stage 1 profiles an unseen task from its natural-language description across four dimensions — **query modality** (text→code / code→text / code→code), **clarity**, **complexity**, **key information type** (semantic concepts vs structural patterns) — and Stage 2 selects the pipeline from rules keyed to those dimensions. The reasoning LLM is DeepSeek-V3. §5.2 validates it by simulation against three external SE studies (Move Method Refactoring, Test Generation, Library Code Generation), where it "recommended architectural choices perfectly aligning with the original authors' manual best practices" (Table 7) — including *overriding* its own default lexical preference in favour of dense retrieval for the two semantic-concept tasks. ⚠️ Note the validation compares *recommendations against published practice*, judged by the authors; no end-to-end accuracy is measured for the framework.

## Progression
- **prev** [RAG-Reflect: Agentic Retrieval-Augmented Generation with Reflections for Comment-Driven Code Maintenance on Stack Overflow](260424_RAG_Reflect_Agentic_RAG_Reflections_Comment_Driven_Code_Maintenance.md) · 260424
- **peer** [Correctness-Aware Repository Filtering Under Maximum Effective Context Window Constraints](260514_Paper_Correctness_Aware_Repository_Filtering_Maximum_Effective_Context_Window_Constraints.md) · 260514
