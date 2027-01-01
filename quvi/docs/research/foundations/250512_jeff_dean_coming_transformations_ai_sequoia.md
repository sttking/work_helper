# Google's Jeff Dean on the Coming Transformations in AI

**Source** Sequoia Capital (AI Ascent 2025) · 2025-05-12 · [original](https://www.youtube.com/watch?v=dq8MhTFCs80) · Bill Coughran (Sequoia Capital), Jeff Dean (Google DeepMind / Alphabet Chief Scientist)
**Difficulty** L2 · **Verdict** CORE

## Summary
- At Sequoia AI Ascent 2025 Jeff Dean argues today's regular MoE sparsity is only a starting point; the destination is irregular sparsity whose paths differ by orders of magnitude in compute.
- Paired with it is an organic model that manages itself — background distillation compressing regions and reclaiming memory like garbage collection — instead of periodic full retraining.
- Two further knobs: inference-only hardware still has orders of magnitude of efficiency left, and inference-time compute should be spent selectively by problem rather than uniformly.

## Progression
Whereas [Decoding Google Gemini (240911)](240911_jeff_dean_decoding_gemini_google_deepmind.md) explains the history of neural network scaling and the design philosophy of Gemini's multimodality, and [Jeff Dean & Noam Shazeer — 25 years at Google (250212)](250212_jeff_dean_noam_shazeer_25_years_google_pagerank_to_agi.md) covers TPU evolution and the inference economics of modular MoE, this talk has the same person, 8 months later, present a more radical vision of the future. In particular, the organic model architecture vision of "irregular sparsity + background distillation + memory garbage collection" is a concrete extension of the MoE vision mentioned in [Jeff Dean & Noam Shazeer — 25 years at Google](250212_jeff_dean_noam_shazeer_25_years_google_pagerank_to_agi.md), and it presents a goal of 10-1,000x inference hardware efficiency gains and a per-problem 10,000x differentiated compute allocation.

- **prev** [Decoding Google Gemini — Jeff Dean](240911_jeff_dean_decoding_gemini_google_deepmind.md) · 240911
- **prev** [Jeff Dean & Noam Shazeer — 25 years at Google: from PageRank to AGI](250212_jeff_dean_noam_shazeer_25_years_google_pagerank_to_agi.md) · 250212
- **next** [Ilya Sutskever – We're moving from the age of scaling to the age of research](251125_ilya_sutskever_age_of_scaling_to_age_of_research.md) · 251125
- **next** [Jeff Dean Says AI's Biggest Opportunity Is Still Largely Untouched](251211_jeff_dean_ai_biggest_opportunity_laude_neurips.md) · 251211
- **next** [The AI Frontier: from Gemini 3 Deep Think distilling to Flash — Jeff Dean](260212_jeff_dean_ai_frontier_gemini_deep_think_distillation_latent_space.md) · 260212
- **next** [The history and future of AI at Google, with Sundar Pichai](260407_blog_history_future_ai_google_sundar_pichai.md) · 260407
- **next** [Geoffrey Hinton and Jeff Dean in Conversation — Recorded Live at NeurIPS 2025](251204_geoffrey_hinton_jeff_dean_neurips_conversation.md) · 251204
