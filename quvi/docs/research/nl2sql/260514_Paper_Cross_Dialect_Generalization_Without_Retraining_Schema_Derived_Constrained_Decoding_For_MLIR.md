# Cross-Dialect Generalization Without Retraining: Benchmarks and Evaluation of Schema-Derived Constrained Decoding for MLIR

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2607.18254) · Plawan Kumar Rath
**Difficulty** L3 · **Verdict** KEEP
- **Code / benchmarks / Docker image**: https://github.com/plawanrath/slm-to-mlir-constrained-emitter
> **Category note.** This is NL-to-MLIR, not NL2SQL. It is filed under `nl2sql` by the [RESEARCH_THEMES.md](../RESEARCH_THEMES.md) §NL2SQL boundary clause for **sibling formal-target generation whose technique transfer is direct** — the paper's object is "one generator, many dialects of a formal target language, without per-dialect fine-tuning", which is QUVI's 16-dialect problem stated in a different surface syntax. Precedent peer: [SAGA: Schema-Aware Grounding for Agentic Text-to-SPARQL Generation](260716_Paper_SAGA_Schema_Aware_Grounding_Agentic_Text_To_SPARQL_Generation.md).

## Abstract
MLIR underlies modern ML compiler infrastructure (TensorFlow, JAX/StableHLO, PyTorch Inductor, IREE) yet appears only in trace amounts in code-LM pretraining corpora, and it is **extensible by design** — new dialects ship per application domain, so one fine-tuned model per dialect does not scale. The paper asks whether **inference-time priors derived mechanically from each dialect's own machine-readable spec** (the Operation Definition Specification, ODS) can *substitute for gradient-based adaptation*. It releases four NL-to-MLIR benchmarks across three dialects (MLIR-Spec-150, Linalg-Spec-30, StableHLO-Spec-30, StableHLO-Held-Out-200; 410 in-scope pairs plus a 25-program out-of-grammar stress set and a hand-authored n=30 functional reference set, Apache-2.0 with datasheets and Croissant metadata), then builds a **three-layer schema-derived constraint stack**. Porting from `arith+func+memref+linalg` to StableHLO required **no new constraint-layer code**. On dialects whose verifier semantics are dominated by *structural* constraints, the priors let a **1.7B model match or beat 15B–34B code LMs at 8–25× the per-generation speed**; on dialects where verifier semantics turn on *attribute values* rather than structure, the same baselines win — and the paper scopes those explicitly as **non-win cells**.

## Progression
- **prev** [PICARD: Parsing Incrementally for Constrained Auto-Regressive Decoding from Language Models](210910_PICARD_Constrained_Auto_Regressive_Decoding.md) · 210910
- **prev** [Reliable Answers for Recurring Questions: Boosting Text-to-SQL Accuracy with Template Constrained Decoding](260430_TeCoD_Template_Constrained_Decoding_for_Recurring_Text_to_SQL.md) · 260430
- **next** [UniQL: Towards Dialect-Universal Benchmarking for Text-to-SQL](260606_Paper_UniQL_Towards_Dialect_Universal_Benchmarking_For_Text_To_SQL.md) · 260606
- **next** [GRID: Grammar-Railed Decoding for Enterprise SQL Generation](260711_Paper_GRID_Grammar_Railed_Decoding_For_Enterprise_SQL_Generation.md) · 260711
- **next** [SAGA: Schema-Aware Grounding for Agentic Text-to-SPARQL Generation](260716_Paper_SAGA_Schema_Aware_Grounding_Agentic_Text_To_SPARQL_Generation.md) · 260716
- **next** [Decode-Time Grammars: Constrained LLM Generation over a Refinement Order of Grammar Fragments](260720_Paper_Decode_Time_Grammars_Constrained_LLM_Generation_Over_A_Refinement_Order_Of_Grammar_Fragments.md) · 260720
- **peer** [Improving Bash Generation in Small Language Models with Grammar-Constrained Decoding](../agent_engineering/260508_blog_nvidia_grammar_constrained_bash_generation_slm.md) · 260508
