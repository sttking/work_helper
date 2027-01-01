# Reasoning models struggle to control their chains of thought, and that's good

**Source** OpenAI · 2026-03-05 · [original](https://openai.com/index/reasoning-models-chain-of-thought-controllability/) · Chen Yueh-Han\* (**NYU, MATS**), Robert McCarthy (**UCL, MATS**), Bruce W. Lee (**UPenn, MATS**), He He (NYU), Ian Kivlichan (OpenAI), Bowen Baker (OpenAI), Micah Carroll (OpenAI), Tomek Korbak\* (OpenAI) — a **MATS-mediated external/OpenAI collaboration**, not an OpenAI-internal paper
**Difficulty** L3 · **Verdict** CORE
- **Verified against**: **arXiv:2603.05706** — "Reasoning Models Struggle to Control their Chains of Thought" (40 pages). Code: `github.com/YuehHanChen/CoTControl`
- **Source access**: the blog is blocked, so this record rests on the paper only — the "13,000+ tasks" and "GPT-5.4 tracking" claims appear nowhere in it and remain unconfirmed.

## Summary
- Reasoning models can control their final output but barely their chain of thought: across 13 frontier models, CoT controllability spans 0.1%-36.1% against 36.8-69.3% output controllability.
- The gap is not a prompting artifact — it persists when models are given incentives rather than direct instructions to evade monitors, and adversarial prompt optimization does not elicit it either.
- The paper reads that failure as good news: models cannot deliberately obfuscate reasoning, so CoT stays a usable monitoring channel — a byproduct of current RL practice, not a guarantee.

## Progression
「Evaluating Chain-of-Thought Monitorability」(251219) evaluated the safety of CoT monitoring and analyzed reasoning obfuscation with 13 evals. [「Lukasz Kaiser — The Brain Behind OpenAI & Google」(251218)](251218_lukasz_kaiser_transformer_reasoning_models_openai.md) discussed reasoning models' CoT monitoring and parallel reasoning. This post introduces a new axis — CoT **controllability** — evaluating safety from a different angle than monitorability: whether a model can **deliberately manipulate** its own reasoning.

- **prev** [Alignment Faking in Large Language Models](241218_Alignment_Faking_In_Large_Language_Models.md) · 241218
- **prev** [Łukasz Kaiser — The Brain Behind OpenAI & Google: Transformers, Reasoning Models, and the Path Forward](251218_lukasz_kaiser_transformer_reasoning_models_openai.md) · 251218
- **theoretical_motivation** [Understanding the inner thoughts of AI](260710_Blog_Understanding_The_Inner_Thoughts_Of_AI.md) · 260710
