# RAG is dead, long live agentic retrieval

**Source** LlamaIndex · 2025-05-29 · [original](https://www.llamaindex.ai/blog/rag-is-dead-long-live-agentic-retrieval) · Sourabh Desai (LlamaIndex)
**Difficulty** L2 · **Verdict** CORE

## Summary

- LlamaIndex argues chunk-based RAG is past its prime and that retrieval should instead be routed by LLM classification at every layer.
- Inside one index, an `auto_routed` mode lets a lightweight agent pick among chunk search, metadata file lookup, and content-based file retrieval.
- Above it the Composite Retrieval API bundles purpose-specific knowledge bases and an agent routes by their descriptions — separate optimized indexes beat one homogeneous pool.

## Progression
Where [「Introducing Contextual Retrieval」(240919)](240919_Blog_introducing_contextual_retrieval_anthropic.md) repaired chunk-based RAG *from the inside* — prepending document-level context to each chunk so a single homogeneous vector store retrieves better — this post declares that layer past its prime and lifts the decision one level up: within an index a lightweight agent picks the retrieval *mode* (auto_routed), and above it a routing agent picks the *index* across purpose-specific knowledge bases. It is the origin of the collection's agentic-retrieval line (CE-4): [「Stop Saying RAG Is Dead」(250712)](250712_Stop_Saying_RAG_Is_Dead.md) answers its title six weeks later by insisting what died is the 2023-era naive implementation and not retrieval, and [「Rethinking RAG Architecture for the Age of Agents」(250911)](250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md) generalizes the mode/index routing into a full architecture redefinition.

- **prev** [Introducing Contextual Retrieval](240919_Blog_introducing_contextual_retrieval_anthropic.md) · 240919 — contextual retrieval repairs chunk RAG from inside a homogeneous store; this post lifts the decision to agent-routed mode/index selection
- **next** [Beyond RAG: Enterprise Search Meets Analytics Over Unstructured Data](260626_Blog_Beyond_RAG_Enterprise_Search_Meets_Analytics_Over_Unstructured_Data.md) · 260626 — agentic-retrieval / auto-routing predecessor
- **next** [Is Grep All You Need? How Agent Harnesses Reshape Agentic Search](../agent_engineering/260514_Paper_Is_Grep_All_You_Need_How_Agent_Harnesses_Reshape_Agentic_Search.md) · 260514
- **next** [Rethinking RAG Architecture for the Age of Agents](250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md) · 250911
- **next** [Doctor-RAG: Failure-Aware Repair for Agentic Retrieval-Augmented Generation](260401_Doctor_RAG_Failure_Aware_Repair_Agentic_RAG.md) · 260401
- **next** [Storage Is Not Memory: A Retrieval-Centered Architecture for Agent Recall](260506_Storage_Is_Not_Memory_Retrieval_Centered_Architecture_For_Agent_Recall.md) · 260506
- **next** [Integrating Chain-of-Thought into Generative Retrieval: A Preliminary Study](260522_Paper_Integrating_Chain_Of_Thought_Generative_Retrieval.md) · 260522
- **next** [DOTRAG: Retrieval-Time Reasoning Along Paths](260520_Paper_DOTRAG_Retrieval_Time_Reasoning_Along_Paths.md) · 260520
- **next** [Stop Saying RAG Is Dead](250712_Stop_Saying_RAG_Is_Dead.md) · 250712 — agentic-retrieval declaration -> RAG-validity rebuttal (what died is the 2023 naive implementation)
- **next** [VecTree-RAG: An Agentic Retrieval-Augmented Generation Framework Combining Vector and Tree Retrieval for Efficiency and Accuracy](260725_Paper_VecTree_RAG_Agentic_Vector_And_Tree_Retrieval.md) · 260725 — supplies the two-problem structure under the agentic-retrieval thesis
- **rival** [Dissecting Agentic RAG: A Component Ablation for Multi-Hop QA with a Local 7B Model](260619_Paper_Dissecting_Agentic_RAG_A_Component_Ablation_For_Multi_Hop_QA_With_A_Local_7B_Model.md) · 260619 — adaptive retrieval advocacy vs controlled reversal: fixed hybrid > adaptive routing on 7B
- **peer** [3x Faster Search: Parallel Test-Time Scaling with Instructed-Retriever-1](260604_Blog_3x_Faster_Search_Parallel_Test_Time_Scaling_Instructed_Retriever_1.md) · 260604 · 「Decoupling Search from Reasoning: A Vendor-Agnostic Grounding Architecture for LLM Agents」 · 260617 · [Noesis: Bidirectional Graph-RAG with Adaptive Parallelism and Cross-Knowledge-Base Semantic Discovery](260816_Paper_Noesis_Bidirectional_Graph_RAG_With_Adaptive_Parallelism_And_Cross_Knowledge_Base_Semantic_Discovery.md) · 260816
