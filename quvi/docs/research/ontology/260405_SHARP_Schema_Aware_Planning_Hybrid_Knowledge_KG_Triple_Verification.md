# Schema-Aware Planning and Hybrid Knowledge Toolset for Reliable Knowledge Graph Triple Verification

**Source** arXiv preprint · 2026-04-05 · [original](https://arxiv.org/abs/2604.04190) · Xinyan Ma, Xianhao Ou, Weihao Zhang, Shixin Jiang, Runxuan Liu (Harbin Institute of Technology), Dandan Tu (Huawei Technologies), Lei Chen (Beijing Normal University), Ming Liu, Bing Qin (Harbin Institute of Technology)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**As the next stage of the GraphRAG-efficiency progression from 「HELP (260224)」, SHARP addresses the enterprise KG-RAG agent.**

Knowledge Graphs are a core foundation of AI systems, but noise inevitably enters during automated construction, undermining data reliability. Existing triple-verification methods rely on graph embeddings or language models, suffering from a single-source bias that depends on only one of the KG's internal structural constraints or external semantic evidence, and they follow a static inference paradigm. As a result, performance degrades on complex or long-tail facts, and interpretability is limited.

This paper proposes SHARP (Schema-Hybrid Agent for Reliable Prediction). As a training-free autonomous agent, it reframes triple verification as a dynamic process of strategic planning, active investigation, and evidential reasoning. By combining a Memory-Augmented Mechanism with Schema-Aware Strategic Planning, it improves reasoning stability, and through an enhanced ReAct loop and a Hybrid Knowledge Toolset it dynamically integrates internal KG structure and external textual evidence to perform cross-verification. On FB15K-237 and Wikidata5M-Ind it achieves accuracy gains of 4.2% and 12.9% respectively over the prior SOTA, and it provides a transparent, fact-based evidence chain for each judgment.

## Progression
- **prev** [KG-Hopper: Empowering Compact Open LLMs with Knowledge Graph Reasoning via Reinforcement Learning](260322_KG_Hopper_Compact_Open_LLMs_Knowledge_Graph_Reasoning_RL.md) · 260322
- **prev** [OntoKG: Ontology-Oriented Knowledge Graph Construction with Intrinsic-Relational Routing](260403_OntoKG_Ontology_Oriented_KG_Construction_Intrinsic_Relational_Routing.md) · 260403
- **next** [GROUNDEDKG-RAG: Grounded Knowledge Graph Index for Long-document Question Answering](260406_GroundedKG_RAG_Grounded_Knowledge_Graph_Index_Long_Document_QA.md) · 260406
- **next** [EvoRAG: Making Knowledge Graph-based RAG Automatically Evolve through Feedback-driven Backpropagation](260417_EvoRAG_KG_RAG_Automatic_Evolve_Feedback_Backpropagation.md) · 260417
- **next** [Knowledge Graph Enhanced Memory-Augmented Retrieval for Long Context Modeling](260612_Paper_Knowledge_Graph_Enhanced_Memory_Augmented_Retrieval_For_Long_Context_Modeling.md) · 260612
- **rival** [AgentKGV: Agentic LLM-RAG Framework with Two-Stage Training for the Fact Verification of Knowledge Graphs](260710_Paper_AgentKGV_Agentic_LLM_RAG_Two_Stage_Training_KG_Fact_Verification.md) · 260710 — Same triple-verification task + agent scaffold; SHARP is training-free, AgentKGV trains the policy (SFT+GRPO).
- **peer** [SAGA: Schema-Aware Grounding for Agentic Text-to-SPARQL Generation](../nl2sql/260716_Paper_SAGA_Schema_Aware_Grounding_Agentic_Text_To_SPARQL_Generation.md) · 260716
