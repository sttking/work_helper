# Notational Intelligence, Linus Lee | Compile 26

**Source** Linus Lee (Cursor Compile 26) · 2026-06-29 · [original](https://www.youtube.com/watch?v=rv_VS189aVI) · Linus Lee (Engineer, Thrive Capital) — talk at Cursor Compile 26
**Difficulty** L3 · **Verdict** CORE

## Summary
- Notation augments thinking as much as the machines we build: brain plus written symbols is a smarter system than the brain alone, because the representation carries the work.
- Good notation has four properties — abstraction, suggestiveness, natural transformations, and being graphical — which is why Leibniz's operable `dy/dx` beat Newton's compact dots.
- So use deep learning to invent notations rather than learn ours: an autoencoder with an image bottleneck, held to invariances, draws its own alphabet — a model is a simulator for anything.

## Progression
This is a *foundations/representation* piece that meets the collection's interpretability–representation cluster from the notation-design side. [「Natural Language Autoencoders Produce Unsupervised Explanations of LLM Activations」](260507_blog_natural_language_autoencoders_anthropic.md) is the empirical realization of Lee's central wish: it trains an autoencoder whose *natural-language* bottleneck produces a human-readable explanation (a notation) for otherwise-opaque model activations — literally "mechanizing the process of getting good notation" for internal features we lack words for, whereas Lee builds the same autoencoder-with-a-representational-bottleneck as a *toy* whose bottleneck is a learned *image* alphabet. [「Interpretability: Understanding how AI models think」](250815_anthropic_interpretability_understanding_how_ai_models_think.md) supplies the motivating problem Lee names explicitly — model internals (features, LoRA-like directions) are concepts we have no notation for; interpretability is the search for a notation to write them down. And Lee's closing "model as a simulator for anything" restates, and radicalizes, [「World Models」](180327_World_Models.md): where Ha & Schmidhuber learn a simulator of *the agent's own environment* to "dream" a policy inside it, Lee argues the same machinery can simulate worlds and representations that do not exist in ours at all.

- **prev** [World Models](180327_World_Models.md) · 180327
- **prev** [Natural Language Autoencoders Produce Unsupervised Explanations of LLM Activations](260507_blog_natural_language_autoencoders_anthropic.md) · 260507
- **see also** [A 7-hour marathon interview with Saining Xie: World Models, AMI Labs, Yann LeCun, Fei-Fei Li, and 42](260315_blog_saining_xie_world_models_ami_labs_representation_learning.md) · 260315 · [Interpretability: Understanding how AI models think](250815_anthropic_interpretability_understanding_how_ai_models_think.md) · 250815
