# Automated Benchmark Auditing for AI Agents and Large Language Models

**Source** arXiv preprint · 2026-05-25 · [original](https://arxiv.org/abs/2605.26079) · Junlin Wang, Federico Bianchi, Shang Zhu, Fan Nie, Yongchan Kwon, Bhuwan Dhingra, James Zou (affiliation not stated — based on the author roster, presumably Duke / Stanford affiliated)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Modern AI benchmarks operate at a complexity that traditional verification methods struggle to keep up with.
**Whereas 「Building Better AI Benchmarks: How Many Raters Are Enough (260331)」 addressed benchmark quality through the lens of *the number of human raters*, this paper automatically surfaces quality defects via agentic auditing (ABA) rather than human annotation, finding defects in 25.7%+ of tasks across 168 benchmarks and showing that filtering out defective tasks alone shifts the average performance on SWE-bench Verified and Terminal-Bench 2 by 9.9% and 9.6% respectively.**
Even tasks authored by domain experts hide implicit assumptions, incomplete environment specifications, and brittle grading logic, and these are hard to catch reliably with human annotation. This paper proposes Auto Benchmark Audit (ABA), an agentic framework that systematically audits individual benchmark tasks. ABA automatically surfaces defects such as hidden environment dependencies, specification gaps, and limited grading logic. Applied to 168 benchmarks across 9 domains, problematic tasks were found in more than 25.7% of the evaluation items. Filtering out defective tasks changes model ranking, and the average performance on SWE-bench Verified and Terminal-Bench 2 rises by 9.9% and 9.6% respectively.

## Progression
- **next** [Testing Agentic Workflows with Structural Coverage Criteria](260526_Testing_Agentic_Workflows_With_Structural_Coverage_Criteria.md) · 260526
- **next** [Stop Evaluating Models Like It's the 50s](260712_Blog_Stop_Evaluating_Models_Like_Its_The_50s_Psychometrics_IRT.md) · 260712 — IRT imports a principled psychometric toolkit onto the benchmark-auditing node; audits item quality + localizes mislabeled gold vs procedural auditing
- **peer** [ELT-Bench-Verified: Benchmark Quality Issues Underestimate AI Agent Capabilities](../nl2sql/260331_ELT_Bench_Verified_Benchmark_Quality_Issues_Underestimate_AI_Agent_Capabilities.md) · 260331
- **see also** [SPENCE: A Syntactic Probe for Detecting Contamination in NL2SQL Benchmarks](../nl2sql/260420_SPENCE_Syntactic_Probe_Contamination_NL2SQL_Benchmarks.md) · 260420 · [SALUS: Automated Auditing of NL-to-SQL Benchmarks through Weak Supervision of Multi-Agent Output](../nl2sql/261004_Paper_SALUS_Automated_Auditing_Of_NL_To_SQL_Benchmarks_Through_Weak_Supervision_Of_Multi_Agent_Output.md) · 261004
- **theoretical_motivation** [Why Tejal Patwardhan stopped underestimating the models - Episode 21](260616_Blog_Why_Tejal_Patwardhan_Stopped_Underestimating_The_Models.md) · 260616
