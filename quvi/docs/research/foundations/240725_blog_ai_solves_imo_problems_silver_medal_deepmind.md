# AI achieves silver-medal standard solving International Mathematical Olympiad problems

**Source** Google DeepMind · 2024-07-25 · [original](https://deepmind.google/discover/blog/ai-solves-imo-problems-at-silver-medal-level/) · AlphaProof & AlphaGeometry Teams (Google DeepMind)
**Difficulty** L3 · **Verdict** CORE

## Summary

- DeepMind's AlphaProof (algebra, number theory) and AlphaGeometry 2 (geometry) solved 4 of 6 IMO 2024 problems for 28/42 — silver-medal level, one point short of gold.
- The systems reason in the Lean formal language rather than natural language, so every proof step is machine-verified and hallucination is blocked at the source instead of filtered after.
- AlphaProof cracked the competition's hardest problem, which only 5 of 609 human contestants solved; both misses were combinatorics, the area that resists formalization.

## Progression
Two lines of the collection meet here. On the self-play side, [Mastering Chess and Shogi by Self-Play with a General Reinforcement Learning Algorithm](171205_Mastering_Chess_And_Shogi_By_Self_Play_With_A_General_RL_Algorithm.md) (2017) showed that RL against a *perfect* verifier — the game's own rules — reaches superhuman play in a closed formal domain; AlphaProof transplants that loop into mathematics by making the Lean type-checker the verifier, so "legal move" becomes "valid proof step". On the natural-language side, [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) (2022) opened reasoning as free-text intermediate steps, and [Let's Verify Step by Step](230531_Lets_Verify_Step_By_Step.md) (2023) then showed that supervising those steps beats scoring only the final answer — but its verifier is a *learned* process reward model, which can itself be wrong and costs 800K human step labels. AlphaProof's advance over both is to replace the learned verifier with a formal one: the reward becomes sound by construction, so self-play can run unsupervised all the way up to olympiad difficulty. Later work reads back on this contrast — [GSM-Symbolic: Understanding the Limitations of Mathematical Reasoning in Large Language Models](241007_GSM_Symbolic_Understanding_Limitations_Mathematical_Reasoning_LLMs.md) (2024) quantifies how brittle un-formalized LLM math reasoning remains, which is precisely the failure mode the formal path taken here sidesteps.

- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Let's Verify Step by Step](230531_Lets_Verify_Step_By_Step.md) · 230531
- **prev** [Mastering Chess and Shogi by Self-Play with a General Reinforcement Learning Algorithm](171205_Mastering_Chess_And_Shogi_By_Self_Play_With_A_General_RL_Algorithm.md) · 171205
- **next** [DeepSeek-R1: Incentivizing Reasoning Capability in LLMs via Reinforcement Learning](250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md) · 250122
- **next** [Scaling LLM Test-Time Compute Optimally can be More Effective than Scaling Model Parameters](240806_Scaling_LLM_Test_Time_Compute.md) · 240806
- **next** [GSM-Symbolic: Understanding the Limitations of Mathematical Reasoning in Large Language Models](241007_GSM_Symbolic_Understanding_Limitations_Mathematical_Reasoning_LLMs.md) · 241007
- **next** [Gemini Deep Think Achieves Gold-Medal Standard at IMO 2025](250721_blog_google_deep_think_imo_2025_gold_medal.md) · 250721
- **next** [AlphaGo at 10: How AI Innovation Is Paving the Path to AGI](260310_blog_alphago_at_10_how_ai_innovation_paving_path_to_agi.md) · 260310
- **next** [First Steps Toward Automated AI Research — Richard Socher, CEO Recursive AI](260730_Blog_First_Steps_Toward_Automated_AI_Research_Richard_Socher.md) · 260730 — sound-verifier-transplanted-into-one-domain generalized: build the simulator so the verifier exists at all
- **peer** [Grant Sanderson (@3blue1brown) – AI disproved a famous math conjecture. Now what?](260630_Blog_AI_Disproved_A_Famous_Math_Conjecture_Now_What_Grant_Sanderson.md) · 260630
