# Ontology-Grounded Project Memory for Coding Agents

**Source** NeSy 2026 (Industry Track) · 2026-08-13 · [original](https://arxiv.org/abs/2608.13662) · James Adam (affiliation not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page + arXiv API metadata only (no PDF read). The abstract is verbatim. **Unverified**: the ontology's actual classes and relations, how records are admitted (agent-authored vs. human-authored), what MOOSE's neurosymbolic engine does beyond symbolic query, which vector-memory product was the baseline and how it was configured, the composition of the "neutral public corpus" of 835 records, the query counts behind each of the three question classes, and the design and outcome of the pre-registered live trial. Benchmark artifact: https://github.com/Trivyn/moosedev

## Abstract

"Coding agents have become the primary means of generating new code in many software projects, and the resulting velocity of changes makes keeping track of the reasons behind those changes challenging. This paper introduces MOOSEDev, a system designed to give coding agents structured, ontology-grounded project memory. The system captures architectural decisions, lessons, constraints, and rationales in a knowledge graph exposed to agents via a Model Context Protocol (MCP) interface. Records carry lifecycle status, provenance, and supersession links, queryable via MOOSE, a proprietary neurosymbolic engine that treats the symbolic layer as the primary reasoning substrate. We compared MOOSEDev against a production vector-memory tool on a neutral public corpus of 835 typed records. MOOSEDev returned the expected answer set essentially in full (0.98-1.00) on supersession, set-completeness, and negation questions, whereas the baseline's top-k retrieval surfaced between 6% and 27%. Conversely, relevance recall and token cost were largely equivalent between the two systems. We also describe a temporal commit-history bootstrap of our own codebase, a pre-registered live trial, and lessons learned."

## Progression
- **theoretical_motivation** 「DreamBench-SWE: A Multi-Session Memory-Hygiene Benchmark for Software Agents」 · 260821
