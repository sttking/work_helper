# From Local to Global: A Graph RAG Approach to Query-Focused Summarization

**Source** arXiv · 2024-04-24 · [original](https://arxiv.org/abs/2404.16130) · Darren Edge*, Ha Trinh* (Microsoft Research), Newman Cheng, Joshua Bradley, Steven Truitt (Microsoft Strategic Missions and Technologies), Alex Chao, Apurva Mody (Microsoft Office of the CTO), Dasha Metropolitansky, Robert Osazuwa Ness, Jonathan Larson (Microsoft Research)
**Difficulty** L2 · **Verdict** CORE

## Abstract

[Retrieval-Augmented Generation (RAG) (200522)](../foundations/200522_Retrieval_Augmented_Generation_For_Knowledge_Intensive_NLP_Tasks.md) is a technique that retrieves relevant information from external documents to augment an LLM's answers, but it fundamentally fails on **global queries** (queries over the entire corpus) such as "What are the main themes in this dataset?" -- because this is a query-focused summarization (QFS) task rather than explicit retrieval. This paper proposes **GraphRAG**, which builds an entity knowledge graph with an LLM, detects communities with the Leiden algorithm, pre-generates a summary of each community, and synthesizes the final answer in a map-reduce manner. On million-token-scale datasets it achieves a 72~83% win rate over conventional naive RAG in both comprehensiveness and diversity.

## Progression
- **prev** [Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks](../foundations/200522_Retrieval_Augmented_Generation_For_Knowledge_Intensive_NLP_Tasks.md) · 200522
- **prev** [RAGAS: Automated Evaluation of Retrieval Augmented Generation](230926_RAGAS_Automated_Evaluation_Retrieval_Augmented_Generation.md) · 230926
- **next** [Principled Context Engineering for RAG: Statistical Guarantees via Conformal Prediction](251122_Principled_Context_Engineering_RAG_Conformal_Prediction.md) · 251122
- **next** [Field-Theoretic Memory for AI Agents: Continuous Dynamics for Context Preservation](260131_Field_Theoretic_Memory_For_AI_Agents.md) · 260131
- **next** [From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents](260310_blog_microsoft_research_plugmem_rethinking_memory.md) · 260310
- **next** [GraphRAG: Improving global search via dynamic community selection](../ontology/241115_GraphRAG_Improving_Global_Search_Dynamic_Community_Selection.md) · 241115
- **next** [Zep: A Temporal Knowledge Graph Architecture for Agent Memory](250120_Paper_Zep_Temporal_Knowledge_Graph_Architecture_Agent_Memory.md) · 250120 — Zep makes GraphRAG's batch-built atemporal community graph incrementally updatable + bi-temporal, no recomputation (differentiation table)
- **next** [AI on Your Lakehouse: Context Comes in Shapes, Not Queries — Zach Blumenfeld, Neo4j](../ontology/260723_Blog_AI_On_Your_Lakehouse_Context_Comes_In_Shapes_Not_Queries_Zach_Blumenfeld_Neo4j.md) · 260723 — same Leiden clustering and global-vs-local framing with the LLM extraction and community-summarization stages removed, trading label quality for reproducibility and cost
- **rival** [RAPTOR: Recursive Abstractive Processing for Tree-Organized Retrieval](240131_RAPTOR_Recursive_Abstractive_Processing_Tree_Organized_Retrieval.md) · 240131 — two structures for global queries RAG flat retrieval cannot answer: summary tree vs entity-relation graph
