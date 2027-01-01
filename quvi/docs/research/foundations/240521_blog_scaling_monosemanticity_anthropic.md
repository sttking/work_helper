# Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet

**Source** Anthropic · 2024-05-21 · [original](https://transformer-circuits.pub/2024/scaling-monosemanticity/) · Adly Templeton, Tom Conerly, Jonathan Marcus, Jack Clark, Trenton Bricken et al. (Anthropic)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Anthropic scaled SAE interpretability from a 1-layer toy model to production Claude 3 Sonnet, training 1M/4M/34M-feature dictionaries on the middle-layer residual stream.
- Extracted features are genuinely abstract — the same one fires across languages, modalities and contexts — and include safety-relevant concepts: deception, sycophancy, bias, dangerous requests.
- Amplifying a feature steers behavior directly in representation space (Golden Gate Claude), but the headline 34M is a dictionary size, not a yield — 65% of it is dead.

## Progression
**This post is the production-scale terminus of a four-step Anthropic interpretability line: [A Mathematical Framework for Transformer Circuits](211222_A_Mathematical_Framework_For_Transformer_Circuits.md) formalized transformer internals as circuits but left MLPs unanalyzed "due to superposition"; [Toy Models of Superposition](220914_Toy_Models_Of_Superposition.md) then supplied the theory of why superposition forces polysemantic neurons, closing with the open question of whether it could be undone in a real network; [Towards Monosemanticity](231004_blog_towards_monosemanticity_anthropic.md) answered it affirmatively but only on a 1-layer toy Transformer's MLP activations, leaving production scaling unproven.** Whereas [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) explained the theoretical foundations of superposition, dictionary learning, and monosemantic feature extraction and discussed their feasibility, this post is the empirical breakthrough in which the same Anthropic interpretability team (including Trenton Bricken) applied that theory to a real production model. In particular, the claim raised in [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) — that "running dictionary learning to invert the superposition process reveals interpretable features" — was demonstrated at the 34M-feature scale, and the feature-universality hypothesis (finding the same feature across different models) was confirmed through cross-modal/cross-lingual activation.

- **prev** [Towards Monosemanticity: Decomposing Language Models With Dictionary Learning](231004_blog_towards_monosemanticity_anthropic.md) · 231004 — 1-layer toy SAE -> production Claude 3 Sonnet scaling (Progression origin sentence inserted; edge already present in catalog, idempotent)
- **prev** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **prev** [Toy Models of Superposition](220914_Toy_Models_Of_Superposition.md) · 220914
- **prev** [A Mathematical Framework for Transformer Circuits](211222_A_Mathematical_Framework_For_Transformer_Circuits.md) · 211222
- **next** [Natural Language Autoencoders Produce Unsupervised Explanations of LLM Activations](260507_blog_natural_language_autoencoders_anthropic.md) · 260507 — SAE's fixed feature dictionary → a natural-language bottleneck
- **next** [Alignment Faking in Large Language Models](241218_Alignment_Faking_In_Large_Language_Models.md) · 241218
- **next** [Building Anthropic | A conversation with our co-founders](241220_blog_building_anthropic_conversation_co_founders.md) · 241220
- **next** [Tracing the thoughts of a large language model](250327_blog_tracing_thoughts_of_language_model_anthropic.md) · 250327
- **next** [Interpretability: Understanding how AI models think](250815_anthropic_interpretability_understanding_how_ai_models_think.md) · 250815
- **next** [Andrej Karpathy — "We're summoning ghosts, not building animals"](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) · 251017
- **next** [Understanding the inner thoughts of AI](260710_Blog_Understanding_The_Inner_Thoughts_Of_AI.md) · 260710
- **next** [Inference-Time Steering for Cross-Lingual Factual Consistency in LLMs](260721_Paper_Inference_Time_Steering_For_Cross_Lingual_Factual_Consistency_In_LLMs.md) · 260721 — AF-Interp anchor: features are steerable; this retargets steering from concept/safety features to cross-lingual factual consistency
- **rival** [Retrieval is Enough: Training-Free Interpretability with a Tool-Using Agent](260717_Paper_Retrieval_Is_Enough_Training_Free_Interpretability_With_A_Tool_Using_Agent.md) · 260717 — contests the training-based branch: the advantage is dataset access, not training
- **see also** [John Schulman: Reasoning, RLHF, & Plan for 2027 AGI](240515_john_schulman_reasoning_rlhf_plan_for_agi.md) · 240515
