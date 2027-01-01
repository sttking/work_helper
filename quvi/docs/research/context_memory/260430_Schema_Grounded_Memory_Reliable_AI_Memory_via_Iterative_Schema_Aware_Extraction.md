# From Unstructured Recall to Schema-Grounded Memory: Reliable AI Memory via Iterative, Schema-Aware Extraction

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.27906) · Alex Petrov, Alexander Gusak, Denis Mukha, Dima Korolev (**all xmemory** — the paper evaluates the authors' own product)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**As the next step in the line where 「Memanto」(260423) proposed a universal memory layer with 13 typed categories, this paper strengthens the typed schema with a 3-stage decomposition + validation gate at the ingestion stage, reaching object-level extraction accuracy 90.42% and end-to-end memory-task F1 97.10% against a 80–87% field of memory systems.** ⚠️ Read the two headline numbers differently: the **F1 gap is decisive** (+9.9pt over the best memory system), but the **extraction gap is marginal** — 90.42% is only +1.2pt over Gemini 3.1 Pro's 89.24%, and xmemory *without* the LLM judge (86.61%) actually loses to it.

Most current LLM agent memory systems reduce to retrieval — they store text chunks and, at query time, have the LLM reason over prose again. This approach fails to satisfy production requirements such as exact facts, latest state, update/delete, aggregation, relations, negative queries, and explicit unknowns. This paper proposes schema-grounded memory — it predefines via a schema what to store and what to ignore, decomposes ingestion into the 3 stages of object detection → field detection → value extraction, and places a validation gate at each stage. By moving the interpretation burden from read to write, a query becomes a "constrained query over verified records." On the extraction benchmark it surpasses the baseline of 80–87% with object-level accuracy 90.42% and memory task F1 97.10%.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [Hierarchical Long-Term Semantic Memory for LinkedIn's Hiring Agent](260429_HLTM_Hierarchical_Long_Term_Semantic_Memory_LinkedIn_Hiring_Agent.md) · 260429 — LLM-5 production/typed semantic-memory line
- **prev** [Memanto: Typed Semantic Memory with Information-Theoretic Retrieval for Long-Horizon Agents](260423_Memanto_Typed_Semantic_Memory_Information_Theoretic_Retrieval_Long_Horizon_Agents.md) · 260423
- **next** [CALMem: Application-Layer Dual Memory for Conversational AI](260520_Paper_CALMem_Application_Layer_Dual_Memory_Conversational_AI.md) · 260520
- **next** [ScrapMem: A Bio-inspired Framework for On-device Personalized Agent Memory via Optical Forgetting](260505_ScrapMem_Bio_inspired_On_device_Personalized_Agent_Memory_Optical_Forgetting.md) · 260505 — ScrapMem multimodal scrapbook+graph vs Schema-Grounded structured-record memory
- **peer** [Memora: A Harmonic Memory Representation Balancing Abstraction and Specificity](260629_Blog_Memora_A_Harmonic_Memory_Representation_Balancing_Abstraction_And_Specificity.md) · 260629 · [Memory-Orchestrated Semantic System (MOSS): An Auditable Agentic Memory Architecture](260705_Paper_MOSS_Memory_Orchestrated_Semantic_System_Auditable_Agentic_Memory.md) · 260705 · 「CatalogAgent: A Supervisor-mediated Self-Learning System Enabling Context Engineering for GenAI Models」 · 260715
