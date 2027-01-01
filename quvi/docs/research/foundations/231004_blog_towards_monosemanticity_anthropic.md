# Towards Monosemanticity: Decomposing Language Models With Dictionary Learning

**Source** Transformer Circuits (Anthropic) · 2023-10-04 · [original](https://transformer-circuits.pub/2023/monosemantic-features/) · Trenton Bricken, Adly Templeton, Joshua Batson, Brian Chen, Adam Jermyn, Tom Conerly, Nick Turner, Cem Anil, Carson Denison, Amanda Askell, Robert Lasenby, Yifan Wu, Shauna Kravec, Nicholas Schiefer, Tim Maxwell, Nicholas Joseph, Zac Hatfield-Dodds, Alex Tamkin, Karina Nguyen, Brayden McLean, Josiah E Burke, Tristan Hume, Shan Carter, Tom Henighan, Chris Olah (Anthropic)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Polysemantic neurons are not the model's real unit of computation: a sparse autoencoder decomposes them into monosemantic features that each track one coherent concept.
- The move is an overcomplete dictionary — up to 131,072 features learned from a 512-neuron MLP under L1 sparsity, so dictionary size sets how fine-grained the extracted concepts are.
- Features are causal rather than merely correlational, and recur across random seeds — evidence they are properties of the model's function, not artifacts of the fit.

## Progression
This post is the starting point of Anthropic's interpretability progression. As the first large-scale attempt to experimentally verify the superposition hypothesis — the hypothesis that a model stores far more features in superposition than it has neurons — with a sparse autoencoder, it opened a practical path for mechanistic interpretability through a proof-of-concept on a small model. Later, [Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet](240521_blog_scaling_monosemanticity_anthropic.md) extends the same methodology to production-scale models, and [Interpretability: Understanding how AI models think](250815_anthropic_interpretability_understanding_how_ai_models_think.md) synthesizes these to present the full picture of understanding how AI models think.

- **prev** [Toy Models of Superposition](220914_Toy_Models_Of_Superposition.md) · 220914
- **next** [Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet](240521_blog_scaling_monosemanticity_anthropic.md) · 240521 — 1-layer toy SAE -> production Claude 3 Sonnet scaling (Progression origin sentence inserted; edge already present in catalog, idempotent)
- **next** [Natural Language Autoencoders Produce Unsupervised Explanations of LLM Activations](260507_blog_natural_language_autoencoders_anthropic.md) · 260507 — The SAE dictionary-learning starting point → a natural-language bottleneck
- **next** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **next** [Alignment Faking in Large Language Models](241218_Alignment_Faking_In_Large_Language_Models.md) · 241218
- **next** [Interpretability: Understanding how AI models think](250815_anthropic_interpretability_understanding_how_ai_models_think.md) · 250815
