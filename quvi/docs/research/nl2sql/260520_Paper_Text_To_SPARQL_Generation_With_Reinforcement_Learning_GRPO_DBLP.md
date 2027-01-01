# Text-to-SPARQL Generation with Reinforcement Learning: A GRPO-based Approach on DBLP

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.20066) · Jann Pfeifer, Debayan Banerjee, Ricardo Usbeck (**Leuphana University Lüneburg, Germany**)
**Difficulty** L3 · **Verdict** CORE

## Abstract
In knowledge graph QA, converting a natural-language question into an executable query usually requires a large model or full supervision based on gold query annotations. This paper examines whether reinforcement learning with outcome-based rewards can leverage a small instruction-tuned model for zero-shot Text-to-SPARQL generation in the scholarly domain. It applies Group-Relative Policy Optimization (GRPO) to Qwen3-1.7B on DBLP-QuAD, with prompts that combine the natural-language question and symbolic hints about entities/relations. Training relies on execution feedback, structural constraints, and answer-level rewards, and also compares a variant that adds gold-query-based shaping. GRPO substantially outperforms the zero-shot baseline; supervised DoRA fine-tuning achieves higher overall accuracy at the same model scale, but GRPO shows competitive results on generalization to hold-out templates.

## Progression
- **prev** [Extending Confidence-Based Text2Cypher with Grammar and Schema Aware Filtering](260511_Paper_Extending_Confidence_Based_Text2Cypher_Grammar_Schema_Aware_Filtering.md) · 260511
- **next** [ACE-SQL: Adaptive Co-Optimization via Empirical Credit Assignment for Text-to-SQL](260604_Paper_ACE_SQL_Adaptive_Co_Optimization_Empirical_Credit_Assignment_Text_To_SQL.md) · 260604
- **next** [MARS: Multi-hop Adaptive Retrieval and SPARQL Generation for KGQA](260716_Paper_MARS_Multi_Hop_Adaptive_Retrieval_And_SPARQL_Generation_For_KGQA.md) · 260716 — GRPO trains a small model to emit SPARQL; MARS gets SPARQL from frozen open-weight LLMs by controlling what per-hop retrieval puts in context
- **rival** [Towards Researcher Agents for Knowledge-Graph Question Answering](../ontology/260807_Paper_Towards_Researcher_Agents_For_Knowledge_Graph_Question_Answering.md) · 260807 — Pure context-engineering counterpart to moving weights on the same task family
- **peer** [SAGA: Schema-Aware Grounding for Agentic Text-to-SPARQL Generation](260716_Paper_SAGA_Schema_Aware_Grounding_Agentic_Text_To_SPARQL_Generation.md) · 260716
- **see also** [Cost-Aware Optimization for Agentic Query Execution](260602_Cost_Aware_Optimization_Agentic_Query_Execution.md) · 260602
