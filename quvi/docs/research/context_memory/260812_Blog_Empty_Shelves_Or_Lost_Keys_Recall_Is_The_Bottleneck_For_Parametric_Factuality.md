# Empty shelves or lost keys? Recall is the bottleneck for parametric factuality

**Source** Google Research · 2026-08-12 · [original](https://research.google/blog/empty-shelves-or-lost-keys-recall-is-the-bottleneck-for-parametric-factuality/) · Nitay Calderon and Gal Yona, Research Scientists (Google Research)
**Difficulty** L3 · **Verdict** KEEP

## Summary

- Frontier LLMs encode 95–98% of facts yet fail to directly recall 26–34% of them, so factual errors are lost keys, not empty shelves.
- Scaling fixes encoding and not recall: in the Gemma 3 family, encoding failures shrink with size while recall failures persist and become the larger share.
- Long-tail difficulty and the reversal curse are both recall failures — rare and reversed facts are encoded and recognizable, just not generable.

## Progression
This attaches to the **parametric-knowledge-reachability** line feeding **CE-13** (internalize vs. externalize) and **CE-7** (RAG self-awareness / abstention). The nearest priors are [「Thinking to Recall: How Reasoning Unlocks Parametric Knowledge in LLMs」](../foundations/260624_Blog_Thinking_To_Recall_How_Reasoning_Unlocks_Parametric_Knowledge_In_LLMs.md) — the same organization's direct predecessor, which asserted the storage-versus-recall distinction as a mechanism — [「Beyond Reasoning: RL Unlocks Parametric Knowledge in LLMs」](../model_training/260508_Paper_Beyond_Reasoning_RL_Unlocks_Parametric_Knowledge_LLMs.md), a training-time lever on the same phenomenon, and [「Navigating Unreliable Parametric and Contextual Knowledge: Explicit Knowledge Conflict Resolution for LLM Inference」](260618_Paper_Navigating_Unreliable_Parametric_And_Contextual_Knowledge_Explicit_Knowledge_Conflict_Resolution_For_LLM_Inference.md), which handles the conflict once both sources are unreliable.

The claim-level delta is a **measurement instrument** — WikiProfile, five knowledge profiles, 2,150 facts, 13 models, ~4.5M graded responses — that turns the predecessor's asserted distinction into population statistics, plus a genuinely new scaling claim: **recall failure is scale-resistant while encoding failure is not**. That is a real advance, but it is the next installment of the same organization's line on a well-populated progression (~5–6 members), so the incremental-extension rule caps it at **KEEP**.

- **prev** [Thinking to recall: How reasoning unlocks parametric knowledge in LLMs](../foundations/260624_Blog_Thinking_To_Recall_How_Reasoning_Unlocks_Parametric_Knowledge_In_LLMs.md) · 260624 — same org's direct predecessor asserting the storage-vs-recall distinction; this turns it into population statistics via WikiProfile
- **peer** [Beyond Reasoning: Reinforcement Learning Unlocks Parametric Knowledge in LLMs](../model_training/260508_Paper_Beyond_Reasoning_RL_Unlocks_Parametric_Knowledge_LLMs.md) · 260508 · [Navigating Unreliable Parametric and Contextual Knowledge: Explicit Knowledge Conflict Resolution for LLM Inference](260618_Paper_Navigating_Unreliable_Parametric_And_Contextual_Knowledge_Explicit_Knowledge_Conflict_Resolution_For_LLM_Inference.md) · 260618 · [Towards Mechanistically Understanding Why Memorized Knowledge Fails to Generalize in Large Language Model Finetuning](../model_training/260709_Paper_Towards_Mechanistically_Understanding_Why_Memorized_Knowledge_Fails_To_Generalize_In_Large_Language_Model_Finetuning.md) · 260709
- **see also** [The Sleeping Agent: What Gist-Based Context Compression Loses and Why](260812_Paper_The_Sleeping_Agent_What_Gist_Based_Context_Compression_Loses_And_Why.md) · 260812
