# Parser-Free Querying of Security Logs

**Source** arXiv preprint · 2026-05-21 · [original](https://arxiv.org/abs/2605.22027) · Evan Luo, Julien Piet, David Wagner (UC Berkeley)
**Difficulty** L1 · **Verdict** CORE

## Abstract

Security analysts routinely query system logs for threat detection and incident investigation, but each log source uses its own semi-structured format. The standard approach of building per-source parsers is powerful but requires continual engineering for every new format, while querying raw logs directly with tools like grep cannot express multi-line temporal queries. This paper proposes Sieve — a system that generates executable query code from an NL security question by leveraging lightweight log-format context, composed of a single LLM call + deterministic execution. Across 5 log types and 133 security queries, it reduced the error rate of complex temporal/cross-event queries by more than 3× versus manual analyst scripting, with the largest improvement on the multi-line correlation tasks central to active investigation.

## Progression
- **prev** [Beyond Static Pipelines: Learning Dynamic Workflows for Text-to-SQL (SquRL)](260217_Beyond_Static_Pipelines_SquRL.md) · 260217
