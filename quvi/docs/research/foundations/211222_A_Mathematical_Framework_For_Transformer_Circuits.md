# A Mathematical Framework for Transformer Circuits

**Source** Transformer Circuits (Anthropic) · 2021-12-22 · [original](https://transformer-circuits.pub/2021/framework/index.html) · Nelson Elhage, Neel Nanda, Catherine Olsson, Tom Henighan, Nicholas Joseph, Ben Mann, Amanda Askell, Yuntao Bai, Anna Chen, Tom Conerly, Nova DasSarma, Dawn Drain, Deep Ganguli, Zac Hatfield-Dodds, Danny Hernandez, Andy Jones, Jackson Kernion, Liane Lovitt, Kamal Ndousse, Dario Amodei, Tom Brown, Jack Clark, Jared Kaplan, Sam McCandlish, Chris Olah (Anthropic)
**Difficulty** L4 · **Verdict** CORE

## Abstract
A foundational mechanistic-interpretability paper that presents a mathematical framework for decomposing a Transformer's internal computation into interpretable **circuits**. It reinterprets the residual stream as a central communication channel, separates the attention head's computation into QK (query-key) and OV (output-value) circuits, and discovers that in two-or-more-layer models attention heads form, through composition, **induction heads** — the core mechanism of in-context learning. This framework later became the mathematical foundation of all of Anthropic's interpretability research, including Superposition (2022), Scaling Monosemanticity (2024), and Circuit Tracing (2025).

## Progression
- **next** [Understanding the inner thoughts of AI](260710_Blog_Understanding_The_Inner_Thoughts_Of_AI.md) · 260710 — Nanda co-authored mech-interp math foundation the pragmatic techniques build on
- **next** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **next** [Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet](240521_blog_scaling_monosemanticity_anthropic.md) · 240521
