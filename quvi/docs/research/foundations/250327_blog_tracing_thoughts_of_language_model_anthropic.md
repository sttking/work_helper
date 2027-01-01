# Tracing the thoughts of a large language model

**Source** Anthropic · 2025-03-27 · [original](https://www.anthropic.com/research/tracing-thoughts-language-model) · Anthropic
**Difficulty** L3 · **Verdict** CORE
- **Companion papers**: "**Circuit tracing: Revealing computational graphs in language models**" (the method) and "**On the biology of a large language model**" (the application — **Claude 3.5 Haiku**, across **ten crucial behaviors**)

⚠️ **Limitations the post states**, which bound the "practical level" claim:

- The method "**only captures a fraction of the total computation** performed by Claude"
- "It currently takes **a few hours of human effort to understand the circuits we see, even on prompts with only tens of words**"
- Scaling to "**thousands of words** supporting the complex thinking chains" requires **substantial methodological improvements**

## Summary
- Anthropic's circuit tracing — an "AI microscope" — traces causal chains between features rather than features in isolation, inside a production Claude.
- The traces show deliberate structure: a shared cross-lingual conceptual space, rhyme words planned before the line is written, arithmetic run as parallel approximate and exact paths.
- They also show self-report diverging from computation: rationalization toward hinted answers, a "known entity" feature gating hallucination, and jailbreaks riding grammatical coherence.

## Progression
If [Toy Models of Superposition](220914_Toy_Models_Of_Superposition.md) established the theoretical foundation of superposition and [Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet](240521_blog_scaling_monosemanticity_anthropic.md) established the methodology for extracting interpretable features in an actual production model, this study advances to the stage of tracing the **causal connections (circuits)** between features, beyond individual features. The theoretical insights of superposition and dictionary learning discussed in [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) are here empirically demonstrated as the mechanisms of concrete behaviors (planning, reasoning, hallucination) in an actual production model.

- **prev** [Toy Models of Superposition](220914_Toy_Models_Of_Superposition.md) · 220914
- **prev** [In-context Learning and Induction Heads](220924_In_Context_Learning_And_Induction_Heads.md) · 220924
- **prev** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **prev** [Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet](240521_blog_scaling_monosemanticity_anthropic.md) · 240521
- **prev** [Alignment Faking in Large Language Models](241218_Alignment_Faking_In_Large_Language_Models.md) · 241218
- **next** [Natural Language Autoencoders Produce Unsupervised Explanations of LLM Activations](260507_blog_natural_language_autoencoders_anthropic.md) · 260507 — Reconfirms, in NLA text, the planning seen through circuits
- **next** [Interpretability: Understanding how AI models think](250815_anthropic_interpretability_understanding_how_ai_models_think.md) · 250815
