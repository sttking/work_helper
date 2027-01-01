# Eric Jang – Building AlphaGo from scratch

**Source** Dwarkesh Podcast · 2026-05-15 · [original](https://www.dwarkesh.com/p/eric-jang) · Dwarkesh Patel (host) × Eric Jang (**currently on sabbatical, rebuilding AlphaGo**; former VP of AI at 1X Technologies; ex-Google DeepMind Robotics senior research scientist)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: ~2.5-hour video interview with a chalkboard (the visuals carry much of the derivation); a full transcript is on the page, and a blog version of the tutorial plus flashcards are linked from it.

## Summary
- Re-implementing AlphaGo shows the load-bearing move is training the policy on the refined distribution MCTS produces at each move, never on the raw game outcome.
- That pattern does not transfer to LLM RL: the action space is too large for a state to recur, and with no local value signal credit smears across a 100k-token trajectory.
- RL is information-inefficient in bits per FLOP, which is why soft distillation targets beat one-hot labels and why a non-zero initial pass rate is the whole game.

## Progression
This interview is a reflective re-implementation of the AlphaGo lineage, and its progression line within the catalog is clear. [Mastering the game of Go with deep neural networks and tree search](160127_Mastering_The_Game_Of_Go_With_Deep_Neural_Networks_And_Tree_Search.md) (160127, DeepMind Nature) introduced the original policy/value network + MCTS, and [Mastering the game of Go without human knowledge](171019_Mastering_The_Game_Of_Go_Without_Human_Knowledge.md) (171019, AlphaGo Zero) removed human data via tabula rasa self-play. Then [AlphaGo at 10: How AI Innovation Is Paving the Path to AGI](260310_blog_alphago_at_10_how_ai_innovation_paving_path_to_agi.md) (260310, Hassabis) gave a macroscopic account of the return of search × RL in frontier models, and [How to Build the Future: Demis Hassabis](260429_Blog_How_To_Build_The_Future_Demis_Hassabis.md) (260429) spelled out the direction of re-applying the AlphaGo MCTS idea to thinking mode / chain-of-thought in a "more general way". This interview is the **practitioner's view** of that progression — decomposing, through actual implementation, the comparison between LLM RL and board-game RL at the mechanic level, and answering from the board-game side the reliability and credit-assignment discussion raised in [Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) (230327, Ilya Sutskever).

- **prev** [Mastering the game of Go with deep neural networks and tree search](160127_Mastering_The_Game_Of_Go_With_Deep_Neural_Networks_And_Tree_Search.md) · 160127
- **prev** [Mastering the game of Go without human knowledge](171019_Mastering_The_Game_Of_Go_Without_Human_Knowledge.md) · 171018
- **prev** [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) · 230327
- **prev** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **prev** [Why the biggest AI models can't solve simple puzzles (LLMs Won't Lead to AGI)](240611_francois_chollet_why_llms_wont_lead_to_agi.md) · 240611
- **prev** [Accelerating Mathematical and Scientific Discovery with Gemini Deep Think](260211_blog_accelerating_mathematical_scientific_discovery_gemini_deep_think.md) · 260211
- **prev** [AlphaGo at 10: How AI Innovation Is Paving the Path to AGI](260310_blog_alphago_at_10_how_ai_innovation_paving_path_to_agi.md) · 260310
- **prev** [How to Build the Future: Demis Hassabis](260429_Blog_How_To_Build_The_Future_Demis_Hassabis.md) · 260429
- **prev** [Distribution Corrected Offline Data Distillation for Large Language Models](../model_training/260513_Paper_Distribution_Corrected_Offline_Data_Distillation_LLMs.md) · 260513 · [MinT: Managed Infrastructure for Training and Serving Millions of LLMs](../model_training/260513_Paper_MinT_Managed_Infrastructure_Training_Serving_Millions_LLMs.md) · 260513 — base-layer consistency check for model_training's RL lines: why classical MCTS-style RL does not port to LLM post-training
- **see also** ['The Karpathy Loop': Former OpenAI researcher's autonomous agents ran 700 experiments in 2 days—and gave a glimpse of where AI is heading](260317_blog_the_karpathy_loop_autonomous_agents_700_experiments.md) · 260317
