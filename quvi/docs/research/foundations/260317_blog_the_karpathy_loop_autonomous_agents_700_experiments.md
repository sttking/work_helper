# 'The Karpathy Loop': Former OpenAI researcher's autonomous agents ran 700 experiments in 2 days—and gave a glimpse of where AI is heading

**Source** Fortune (Jeremy Kahn) · 2026-03-17 · [original](https://fortune.com/2026/03/17/andrej-karpathy-loop-autonomous-ai-agents-future/) · Jeremy Kahn (Fortune)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Karpathy handed a coding agent one file and one metric to optimize a small LM's training; it ran 700 experiments over 2 days, found 20 optimizations, and cut training time 11% at larger scale.
- The "Karpathy Loop" generalizes that setup — one modifiable file, one objectively measurable metric, one fixed time limit — and differs from AutoML by searching open-endedly at code level.
- Karpathy: "All LLM frontier labs will do this. It's the final boss battle" — with the target being not one PhD student but an asynchronous agent swarm emulating a research community.

## Progression
Ever since Karpathy declared in [「Software 2.0」(171111)](171111_blog_software_2_0_andrej_karpathy.md) that learned weights replace explicit code, he concretized Software 3.0 (programming with prompts) + vibe coding + the autonomy slider in [「Software Is Changing (Again)」](250617_andrej_karpathy_software_is_changing_again.md) (2025-06), and warned of the nature of LLMs ("a probabilistic simulation of humans") and the inefficiency of RL in [「Andrej Karpathy — "We're summoning ghosts, not building animals"」](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) (2025-10). This article's autoresearch is the latest point on that evolutionary line — a concrete realization of expanding autonomy that runs vibe coding (humans instruct in English) → agentic engineering (humans orchestrate agents) → autoresearch (agents autonomously run the experiment loop). The Karpathy who cautioned in [「Software Is Changing (Again)」](250617_andrej_karpathy_software_is_changing_again.md) that "2025 is not the year of agents but the decade of agents" demonstrated, a year later, that agent autonomy works within the extremely constrained scope of a single file + a single metric. At the same time, the recursive-self-improvement discussion meets the context of [「Dario Amodei — Near the End of the Exponential」](260213_dario_amodei_near_end_of_exponential.md), which warned of the end of exponential scaling — if agents accelerate research itself, how far does that exponential extend?

- **prev** [Software 2.0](171111_blog_software_2_0_andrej_karpathy.md) · 171111
- **prev** [Software Is Changing (Again)](250617_andrej_karpathy_software_is_changing_again.md) · 250617
- **prev** [Andrej Karpathy — "We're summoning ghosts, not building animals"](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) · 251017
- **prev** [Dario Amodei — Near the End of the Exponential](260213_dario_amodei_near_end_of_exponential.md) · 260213
- **next** [Skill Issue: Andrej Karpathy on Code Agents, AutoResearch, and the Loopy Era of AI](260320_blog_karpathy_code_agents_auto_research_loopy_era_ai.md) · 260320
- **next** [First Steps Toward Automated AI Research — Richard Socher, CEO Recursive AI](260730_Blog_First_Steps_Toward_Automated_AI_Research_Richard_Socher.md) · 260730 — the minimal autoresearch framework realized and widened from AI research to science generally
- **peer** [Long-Horizon Autonomous Architecture Research with a Language-Model Agent: A Behavioural Case Study](../agent_evaluation/260803_Paper_Long_Horizon_Autonomous_Architecture_Research_With_A_Language_Model_Agent.md) · 260803
- **see also** [Eric Jang – Building AlphaGo from scratch](260515_Blog_Eric_Jang_Building_AlphaGo_From_Scratch.md) · 260515
- **theoretical_motivation** [An AI Agent Became the #1 Contributor in OpenAI's Hiring Challenge — Zhengyao Jiang, Weco](260716_Blog_AI_Agent_Became_1_Contributor_OpenAI_Hiring_Challenge_Aiden_Weco.md) · 260716
