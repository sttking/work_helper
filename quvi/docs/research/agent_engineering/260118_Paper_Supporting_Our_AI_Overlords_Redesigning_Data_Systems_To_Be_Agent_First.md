# Supporting Our AI Overlords: Redesigning Data Systems to be Agent-First

**Source** CIDR 2026 · 2026-01-18 · [original](https://www.vldb.org/cidrdb/papers/2026/p32-liu.pdf) · Shu Liu, Soujanya Ponnapalli, Shreya Shankar, Sepanta Zeighami, Alan Zhu, Shubham Agarwal, Ruiqi Chen, Samion Suwito, Shuo Yuan, Ion Stoica, Matei Zaharia, Alvin Cheung, Natacha Crooks, Joseph E. Gonzalez, Aditya G. Parameswaran (UC Berkeley)
**Difficulty** L2 · **Verdict** KEEP

## Abstract

A position paper arguing that **LLM agents will become the dominant workload for data systems**, and that this workload has a shape present-day systems were not built for. The paper names it **agentic speculation**: because an agent has reasoning capability but **no grounding** — no awareness of the underlying data or of the system storing it — it compensates by tirelessly working through candidate solutions, issuing far more requests than any human would. Most of those requests are not attempts at an answer but **exploratory metadata discovery** (table schemas, column statistics) interleaved with partial solutions and validation.

The authors characterize agentic speculation by four properties — **scale, heterogeneity, redundancy, and steerability** — and derive a research agenda from them: new query interfaces, new query processing techniques, and new agentic memory stores for an **agent-first data systems architecture**. Illustrative scenarios include an army of agents investigating why coffee-bean profits fell (enormous volumes of largely wasteful grounding queries for a single task) and an agent rescheduling a flight crew by **forking database state, running speculative updates, and rolling back branches**.

The axis is the *workload* an agent imposes on the substrate, not where the data lives — orthogonal to the integration-versus-federation question, and useful as the framing for why an agent's read pattern differs in kind from a human analyst's.

## Progression
Standalone in this category, on an axis no other document here occupies: not how to build an agent, but what an agent does to the data system underneath it. Its named object is *agentic speculation* — an agent has reasoning but no grounding, so it compensates with high-throughput exploratory querying, most of which is metadata discovery rather than an attempt at an answer. That makes the workload's shape (scale, heterogeneity, redundancy, steerability) the design input, where this category's harness lines take the agent's own loop as the design input instead. [「A Vision for Autonomous Data Agent Collaboration: From Query-by-Integration to Query-by-Collaboration」(260118)](../ontology/260118_Paper_Vision_Autonomous_Data_Agent_Collaboration_Query_By_Collaboration.md) shares the venue and the re-founding move but asks the orthogonal question — whether the substrate needs pre-integration at all, rather than what load it must absorb.

- **peer** [A Vision for Autonomous Data Agent Collaboration: From Query-by-Integration to Query-by-Collaboration](../ontology/260118_Paper_Vision_Autonomous_Data_Agent_Collaboration_Query_By_Collaboration.md) · 260118
