# Towards Researcher Agents for Knowledge-Graph Question Answering

**Source** TEXT2SPARQL Challenge / ESWC 2026 · 2026-08-07 · [original](https://arxiv.org/abs/2608.07700) · Tommaso Soru, Abdulsobur Oyewale (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The self-modification loop's mechanics, what distinguishes the nine agent versions, the tool-orchestration code's structure, the low-cost reasoning model's identity, and the two stronger backbones are reconstructed from the abstract and are **unverified**.

## Abstract

Translating a natural-language question into an executable SPARQL query requires **resolving lexical ambiguity**, **grounding surface terms in the target ontology**, and producing graph patterns that are syntactically valid and semantically faithful. The authors present an agentic text-to-SPARQL system that goes beyond static tool-using agents: a **researcher agent** that, after each round of inference on a validation set, **proposes and tests changes to its own prompts, rules, and tool-orchestration code**. The loop is instantiated on **DBpedia**, evolving **nine successive agent versions** driven by a low-cost reasoning model, with the best configuration then deployed on two stronger backbones. Three observations follow: (i) **self-improvement converges quickly** and then reaches **0.22 overall accuracy** on the 2025 DBpedia validation set; (ii) the bottleneck is consistently **basic-graph-pattern predicate selection**, not SPARQL syntax or modifiers; and (iii) several benchmark items appear to **penalise correct queries** because of property ambiguity in DBpedia — suggesting future Text-to-SPARQL benchmarks should be scored with a combination of machine-translation and information-retrieval metrics.

## Progression
- **rival** [Text-to-SPARQL Generation with Reinforcement Learning: A GRPO-based Approach on DBLP](../nl2sql/260520_Paper_Text_To_SPARQL_Generation_With_Reinforcement_Learning_GRPO_DBLP.md) · 260520 — Pure context-engineering counterpart to moving weights on the same task family
- **peer** [SAGA: Schema-Aware Grounding for Agentic Text-to-SPARQL Generation](../nl2sql/260716_Paper_SAGA_Schema_Aware_Grounding_Agentic_Text_To_SPARQL_Generation.md) · 260716 · [SPEAR: Code-Augmented Agentic Prompt Optimization](../agent_evaluation/260525_SPEAR_Code_Augmented_Agentic_Prompt_Optimization.md) · 260525
