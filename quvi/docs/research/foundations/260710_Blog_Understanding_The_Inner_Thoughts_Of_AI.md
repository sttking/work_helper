# Understanding the inner thoughts of AI

**Source** Google DeepMind (Neel Nanda) · 2026-07-10 · [original](https://www.youtube.com/watch?v=1DtMiRKg-cs) · Google DeepMind (Neel Nanda, Language Model Interpretability Team lead; host Hannah Fry)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Neural networks are grown, not designed, so interpretability is the biology of AI — reverse-engineering what training happened to learn, with the same irreducible noise.
- Nanda's field has retreated from the dream of complete understanding to pragmatic interpretability: the simplest technique that hits a concrete goal, as one layer of defense-in-depth.
- Chain of thought is a scratch pad rather than a faithful transcript and its readability is fragile; probes and sparse autoencoders cover what reading it cannot.

## Progression
This is the DeepMind-side companion to the Anthropic-camp overview in [「Interpretability: Understanding how AI models think」](250815_anthropic_interpretability_understanding_how_ai_models_think.md) — same genre (a researcher-led video explainer of interpretability for a general audience), but where the Anthropic video showcased **specific circuit-level findings** (the 6+9 addition circuit, poetry planning-ahead, sycophancy back-calculation), Nanda foregrounds the field's **methodological posture** — the retreat from complete understanding to goal-driven pragmatic interpretability and defense-in-depth. It draws directly on the tooling of Nanda's own team documented in 「Gemma Scope 2: helping the AI safety community deepen understanding of complex language model behavior」 (SAE/transcoder release) and on the mathematical foundations he co-authored in [「A Mathematical Framework for Transformer Circuits」](211222_A_Mathematical_Framework_For_Transformer_Circuits.md) and [「Toy Models of Superposition」](220914_Toy_Models_Of_Superposition.md) (the SAE prism analogy is superposition made intuitive). His claim that current models "don't seem very good at controlling their chain of thought" is the qualitative reading of the empirical result in [「Reasoning models struggle to control their chains of thought, and that's good」](260305_blog_reasoning_models_chain_of_thought_controllability_openai.md), and the fragility of CoT as a safety signal is exactly the concern quantified in 「Evaluating Chain-of-Thought Monitorability」.

- **prev** [A Mathematical Framework for Transformer Circuits](211222_A_Mathematical_Framework_For_Transformer_Circuits.md) · 211222 — Nanda co-authored mech-interp math foundation the pragmatic techniques build on
- **prev** [Toy Models of Superposition](220914_Toy_Models_Of_Superposition.md) · 220914
- **prev** [Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet](240521_blog_scaling_monosemanticity_anthropic.md) · 240521
- **prev** [Natural Language Autoencoders Produce Unsupervised Explanations of LLM Activations](260507_blog_natural_language_autoencoders_anthropic.md) · 260507
- **empirical_backup** [Reasoning models struggle to control their chains of thought, and that's good](260305_blog_reasoning_models_chain_of_thought_controllability_openai.md) · 260305
- **peer** [Interpretability: Understanding how AI models think](250815_anthropic_interpretability_understanding_how_ai_models_think.md) · 250815 · [The arrival of AGI — Shane Legg](251211_Blog_The_Arrival_Of_AGI_Shane_Legg.md) · 251211
- **see also** 251219 · 「Beyond the Black Box: Interpretability of Agentic AI Tool Use」 · 260507 · [When Activation Oracles Learn Not to Read: Concept-Specific Blind Spots in Fine-Tuned Oracles](260725_Paper_When_Activation_Oracles_Learn_Not_To_Read_Concept_Specific_Blind_Spots_In_Fine_Tuned_Oracles.md) · 260725
- **theoretical_motivation** [Retrieval is Enough: Training-Free Interpretability with a Tool-Using Agent](260717_Paper_Retrieval_Is_Enough_Training_Free_Interpretability_With_A_Tool_Using_Agent.md) · 260717
