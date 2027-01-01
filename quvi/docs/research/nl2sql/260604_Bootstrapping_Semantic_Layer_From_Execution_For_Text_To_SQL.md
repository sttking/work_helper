# Bootstrapping Semantic Layer from Execution for Text-to-SQL

**Source** arXiv preprint · 2026-06-04 · [original](https://arxiv.org/abs/2606.05634) · Youngwon Lee, Jaejin Kim, Seung-won Hwang (Seoul National University)
**Difficulty** L3 · **Verdict** CORE
> ℹ️ **The earlier "full text unobtainable" note is resolved.** The document recorded *"the PDF body exceeds 10MB and fetch was blocked… best-effort summary based on the abstract."* The **ar5iv HTML render succeeds** (`https://ar5iv.labs.arxiv.org/html/2606.05634`, ~600 KB), giving 5 sections and appendices A–E. All numbers below come from it.
>
> ⚠️ **The evaluation is overwhelmingly clinical, which the document never said.** Two of three benchmarks are EHR data — **RealEHR** (closed, real hospital data, curated by medical professionals) and **EHRSQL** (public, MIMIC-based). "Expert domain with under-documented conventions" concretely means *clinical shorthand, institution-specific codes, and lab-test naming*.

## Abstract

In real-world text-to-SQL, a user's expression remains under-specified until it is grounded in "how the DB actually stores its values." Prior work tried to solve this by requiring a semantic layer to specify the grounding *in advance*, but such specifications are usually incomplete, especially in specialized domains where the domain conventions are undocumented. In a situation where multiple grounding hypotheses remain open for the same SQL fragment, this paper proposes **GATE (Grounding After Test from Execution)**. GATE bootstraps the missing grounding from execution feedback: leaving the grounding hypotheses open, it executes the *already-grounded part* to obtain an observation, confirms only the hypothesis that the observation supports as the grounding, and stores it as a memory entry (recording what was tested and how the open part should be written in SQL). These entries accumulate into an execution-grounded memory, and later stages reuse the supported grounding. Across real-world and controlled benchmarks, GATE consistently outperforms strong baselines, showing that **execution can act as a bootstrapping mechanism for reusable memory, beyond validation**.

## Progression
- **prev** [ValueNet: A Natural Language-to-SQL System that Learns from Database Information](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) · 200601
- **next** [Beyond the Harness: End-to-End Optimization of Context Artifacts for Enterprise Text-to-SQL](260824_Paper_Beyond_The_Harness_End_To_End_Optimization_Of_Context_Artifacts_For_Enterprise_Text_To_SQL.md) · 260824 — artifact-optimization vs GATE's execution-feedback grounding: same NL-AutoContext axis, different closing signal (task metric vs per-fragment observation)
- **rival** [Semantic Layers for Reliable LLM-Powered Data Analytics: A Paired Benchmark of Accuracy and Hallucination Across Three Frontier Models](260428_Paper_Semantic_Layers_Reliable_LLM_Powered_Data_Analytics_Paired_Benchmark.md) · 260428 — Injecting the semantic layer up front vs bootstrapping it after execution
- **peer** [DIVER: Robust Text-to-SQL with Dynamic Interactive Value Linking and Evidence Reasoning](260212_DIVER_Robust_Text_to_SQL_With_Dynamic_Value_Linking.md) · 260212 · [AgentSM: Semantic Memory for Agentic Text-to-SQL](260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md) · 260122
- **theoretical_motivation** [Introducing Cortex Sense: Grounded Context for the Data You Never Modeled](260630_Blog_Introducing_Cortex_Sense_Grounded_Context_Data_You_Never_Modeled.md) · 260630
