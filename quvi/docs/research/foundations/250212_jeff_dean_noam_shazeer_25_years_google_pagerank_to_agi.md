# Jeff Dean & Noam Shazeer — 25 years at Google: from PageRank to AGI

**Source** Dwarkesh Podcast · 2025-02-12 · [original](https://www.youtube.com/watch?v=v0gjI__RyCY) · Dwarkesh Patel (Dwarkesh Podcast)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Hardware-algorithm co-evolution has replaced Moore's Law: ML-specialized accelerators plus aggressive quantization keep compute-per-watt exponential even as transistor density stalls.
- Dean's next architecture is modular MoE — thousands to millions of independently upgradable experts on one shared backbone serving every Google product, sidestepping continual learning.
- Inference is radically underpriced relative to the human work it displaces, so spending far more compute at inference time is the Bitter Lesson's next round.

## Progression
Picking up from ["Decoding Google Gemini" (240911)](240911_jeff_dean_decoding_gemini_google_deepmind.md), where Jeff Dean explained the history of neural networks and the Gemini multimodal design, this post — five months later, together with Noam Shazeer — covers the design decisions of the TPU evolution (v1→v7), the modular MoE vision, the economics of inference scaling, and multi-DC training. In particular, the addition of Shazeer's perspective as a Transformer co-inventor deepens the internal architecture design and the future vision of MoE that 240911 could not cover.

- **prev** [Decoding Google Gemini — Jeff Dean](240911_jeff_dean_decoding_gemini_google_deepmind.md) · 240911
- **next** [Google's Jeff Dean on the Coming Transformations in AI](250512_jeff_dean_coming_transformations_ai_sequoia.md) · 250512
- **next** [Andrej Karpathy — "We're summoning ghosts, not building animals"](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) · 251017
- **next** [Ilya Sutskever – We're moving from the age of scaling to the age of research](251125_ilya_sutskever_age_of_scaling_to_age_of_research.md) · 251125
- **next** [Geoffrey Hinton and Jeff Dean in Conversation — Recorded Live at NeurIPS 2025](251204_geoffrey_hinton_jeff_dean_neurips_conversation.md) · 251204
- **next** [Jeff Dean Says AI's Biggest Opportunity Is Still Largely Untouched](251211_jeff_dean_ai_biggest_opportunity_laude_neurips.md) · 251211
- **next** [The AI Frontier: from Gemini 3 Deep Think distilling to Flash — Jeff Dean](260212_jeff_dean_ai_frontier_gemini_deep_think_distillation_latent_space.md) · 260212
- **next** [Dario Amodei — Near the End of the Exponential](260213_dario_amodei_near_end_of_exponential.md) · 260213
- **next** [The history and future of AI at Google, with Sundar Pichai](260407_blog_history_future_ai_google_sundar_pichai.md) · 260407
