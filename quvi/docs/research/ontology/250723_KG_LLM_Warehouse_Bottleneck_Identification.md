# Leveraging Knowledge Graphs and LLM Reasoning to Identify Operational Bottlenecks for Warehouse Planning Assistance

**Source** arXiv · 2025-07-23 · [original](https://arxiv.org/abs/2507.17273) · Rishi Parekh, Saisubramaniam Gopalakrishnan, Zishan Ahmad, Anirudh Deodhar — all **Quantiphi** (Mumbai / Bengaluru, India)
**Difficulty** L2 · **Verdict** CORE

## Abstract
**After SayCan (2022-04) grounded an LLM's world knowledge in robot planning and TidyBot (2023-05) demonstrated domain-specific preference learning, this paper realizes the industrial application of "domain-knowledge grounding" by diagnosing operational bottlenecks in the concrete industrial domain of warehouse logistics through a Discrete Event Simulation (DES) → Knowledge Graph → LLM reasoning pipeline.**

It presents a framework that converts warehouse simulation data into a Knowledge Graph and has an LLM agent analyze it. It converts Discrete Event Simulation (DES) output into a semantically structured KG that captures the relationships between events and entities. The LLM agent generates sub-questions through iterative reasoning including self-correction, and builds Cypher queries to interact with the KG. It achieved a near-perfect pass rate in identifying operational inefficiencies caused by equipment failures and process anomalies, and even in complex investigation scenarios it discovers subtle cascading issues.

## Progression
- **peer** [Knowledge Graphs as the Missing Data Layer for LLM-Based Industrial Asset Operations](260526_Knowledge_Graphs_As_The_Missing_Data_Layer_For_LLM_Industrial_Asset_Operations.md) · 260526
