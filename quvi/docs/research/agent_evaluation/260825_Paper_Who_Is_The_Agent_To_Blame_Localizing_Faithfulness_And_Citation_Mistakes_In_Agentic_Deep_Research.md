# Who is the Agent to Blame? Localizing Faithfulness and Citation Mistakes in Agentic Deep Research

**Source** EMNLP 2026 · 2026-08-25 · [original](https://arxiv.org/abs/2608.24306) · Eran Hirsch, David Wan, Han Wang, Elias Stengel-Eskin, Mohit Bansal, Ido Dagan (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The abstract carries the method, the four-type taxonomy, the AI-Q attribution split and the intervention gain. The three DR systems are named only partially (AI-Q), and per-agent tables and the two interventions' identity are not visible. Code: https://github.com/eranhirs/who-is-the-agent-to-blame

## Abstract

Deep research (DR) systems produce long-form cited reports by **orchestrating multiple agents** that search and synthesize from the web. **Citations are the primary faithfulness mechanism**, yet current DR systems show **poor citation recall** — and improving it is hard because information passes through agents **like a telephone game**, with both content and citations corrupted along the way. The paper proposes an evaluation method that **pinpoints which agent introduced each error**, by **locally testing agent invocations for faithfulness and verifiability relative to their own inputs**. It adds a **four-type taxonomy**: **hallucination, uncited input reliance, uncited output, insufficient citations**. Applied to **three top-ranked open-source DR systems**, it yields actionable diagnostics: **almost every agent makes many mistakes, the exception being those that summarize a single document**; the **dominant error type varies systematically across agents**, with orchestrator mistakes **mostly citation-related**. In **AI-Q, 84.7% of final-report errors originate at the orchestrator** — roughly **31% hallucinations**, the rest citation mistakes. Guided by these diagnostics, **two simple interventions raise citation recall by 5% without degrading output quality**.

## Progression
- **prev** [DeepResearch Bench: A Comprehensive Benchmark for Deep Research Agents](250613_Paper_DeepResearch_Bench_Comprehensive_Benchmark_For_Deep_Research_Agents.md) · 250613 — scores the final report; this decomposes the error and attributes it to a producing agent
- **prev** [Holistic Evaluation and Failure Diagnosis of AI Agents](260514_Paper_Holistic_Evaluation_And_Failure_Diagnosis_Of_AI_Agents.md) · 260514 — localizes the faithfulness defect to a specific orchestrated agent rather than scoring spans of one trace
