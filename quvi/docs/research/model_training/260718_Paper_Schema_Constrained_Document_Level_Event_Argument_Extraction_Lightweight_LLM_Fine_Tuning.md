# Schema-Constrained Document-Level Event Argument Extraction with Lightweight LLM Fine-Tuning

**Source** ECML PKDD 2026 · 2026-07-18 · [original](https://arxiv.org/abs/2607.16808) · Roberto Pietrantuono¹, Antonio Guerriero², Pouya Sattari¹ — ¹**University of Naples Federico II**, ²**University of Salerno** (the record placed all three at Naples)
**Difficulty** L2 · **Verdict** KEEP

## Abstract
Event Argument Extraction (EAE) converts documents into structured event records by identifying argument spans and assigning them **schema-defined roles**. Document-level EAE is hard because of **long-range trigger–argument dependencies, cross-sentence context, and strict role constraints**, which produce boundary errors, role uncertainty, and schema inconsistency. The study asks whether **mid-sized open LLMs** can do schema-constrained EAE reliably at the document level on **MAVEN-ARG**. The approach combines: (i) **role-set injection in prompts** for schema compliance; (ii) **parameter-efficient supervised fine-tuning (LoRA) using the same JSON-only interface used at inference**; and (iii) **deterministic decoding with post-processing** that validates JSON, filters invalid roles, de-duplicates arguments, and aligns spans to the document window. Under the official MAVEN-ARG evaluator, fine-tuned mid-sized open models **outperform previously reported GPT baselines across mention, entity-coreference, and event-coreference evaluations**; the best model (**Phi-4, 14B**) reaches **42.39% F1 at the event-coreference level**. Code: https://github.com/dessertlab/EAE/

## Progression
