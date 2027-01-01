# Is Agent Memory a Database? Rethinking Data Foundations for Long-Term AI Agent Memory

**Source** arXiv preprint · 2026-05-25 · [original](https://arxiv.org/abs/2605.26252) · Abdelghny Orogat, Essam Mansour (affiliation not stated)
**Difficulty** L3 · **Verdict** KEEP

## Abstract

Long-running AI agents need persistent memory — for learning across sessions, reducing repeated context injection, and auditing past decisions. Yet current agent memory systems and the database paradigm treat memory as mere "storage" and localize correctness to the record, embedding, and edge levels. As a result, four recurring failure modes appear: unregulated growth, absence of semantic revision, capacity-based forgetting, and read-only retrieval. This paper defines long-term agent memory as a new data-management workload, argues that correctness is **a property of the state trajectory** rather than of individual records, and formalizes this as **Governed Evolving Memory (GEM)**. GEM replaces record-level operations with four state-level operators — ingestion · revision · forgetting · retrieval — and governs state evolution with six correctness conditions. It proves via three structural observations that no record-level system, under any storage model, can satisfy these conditions, and demonstrates the feasibility of the abstraction — and the gap to a native engine — with the property-graph backend prototype **MemState**.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **peer** [Storage Is Not Memory: A Retrieval-Centered Architecture for Agent Recall](260506_Storage_Is_Not_Memory_Retrieval_Centered_Architecture_For_Agent_Recall.md) · 260506
- **see also** [Cognitive Architectures for Language Agents (CoALA)](230905_Cognitive_Architectures_For_Language_Agents.md) · 230905 · [MEMTIER: Tiered Memory Architecture and Retrieval Bottleneck Analysis for Long-Running Autonomous AI Agents](260505_MEMTIER_Tiered_Memory_Architecture_Retrieval_Bottleneck_Long_Running_Agents.md) · 260505 · [MemTools: A Unified Research Framework for Interoperable Agent Memory](260723_Paper_MemTools_Unified_Research_Framework_For_Interoperable_Agent_Memory.md) · 260723
- **theoretical_motivation** [Oracle Agent Memory as an Enterprise Memory Substrate for Long-Horizon AI Agents](260714_Paper_Oracle_Agent_Memory_As_An_Enterprise_Memory_Substrate_For_Long_Horizon_AI_Agents.md) · 260714
