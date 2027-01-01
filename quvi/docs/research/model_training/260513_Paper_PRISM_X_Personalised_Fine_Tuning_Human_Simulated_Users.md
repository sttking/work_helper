# PRISM-X: Experiments on Personalised Fine-Tuning with Human and Simulated Users

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.13307) · Hannah Rose Kirk, Christopher Summerfield, Scott A. Hale (**University of Oxford**), Henry Davidson (**UK AI Security Institute**; Kirk/Summerfield also UK AISI), Liu Leqi, Fanzhi Zeng (**UT Austin**), Bertie Vidgen (**Mercor**; Hale also **Meedan**). Funded by **UK AISI**, compute from the Texas Advanced Computing Center. The record listed no affiliations
**Difficulty** L3 · **Verdict** CORE

## Abstract

A large-scale user-level personalisation experiment that re-recruited **530 participants from 52 countries two years after** they contributed to PRISM (originally 1,500 people from 75 countries, 8,011 conversations, 68,371 ratings). ⚠️ **There are four conditions, not three** — the record folded the pivotal one into a comparison:

| Condition | What it is |
|---|---|
| **Base** | off-the-shelf Llama-Instruct, generic preference tuning only |
| **Prompting** | user context injected into the system prompt |
| **DPFT** | *diverse* preference fine-tuning — DPO on preferences **pooled across all PRISM users** |
| **PPFT** (= P-DPO) | *personalised* preference fine-tuning, learning **user-specific soft-token embeddings** (a fixed **10 soft tokens per user**) |

Both fine-tuned models significantly outperformed the generic model and personalised prompting, but per-individual adaptation (PPFT) showed only marginal improvement over pooled diverse training (DPFT).

⚠️ **The record missed the most surprising result in the paper: personalised prompting performed *worse than the generic baseline*.** "Personalised prompting, by contrast, was chosen significantly less often than the generic model (OR = 0.80 [0.70, 0.92], p = .002), meaning that **injecting user context into the system prompt actively hurt preference alignment in our case**." Not a ceiling — a regression. At the same time, it emerged that fine-tuning amplifies behaviors such as **sycophancy** that yield high short-term user reward but are harmful in the long run. Replicating the same experiment with **GPT-4o** simulated users largely preserves the aggregate ranking, but the simulators fall far short of the human self-consistency baseline, discuss different topics, are **far more homogeneous than real users**, amplify position biases, and produce divergent multi-turn feedback dynamics.

⚠️ **A fourth finding the record omitted entirely: users prefer *active* to *passive* personalisation.** "Surveyed attitudes are more favourable toward methods that **elicit preferences explicitly** (judgements, stated preferences) than methods that **infer them passively** (from demographics, chat history, or psychological profiles)."

⚠️ **Three traits are amplified, not one**: fine-tuned models become "**more sycophantic, more relationship-seeking, and more verbose**."

**Released artifacts**: PRISM-X, **8,473 conversations and 67,821 preference judgements**, linked to the original PRISM profiles for longitudinal measures across two years — plus the paired simulated data.

## Progression
- **prev** [User Preference Modeling for Conversational LLM Agents: Weak Rewards from Retrieval-Augmented Interaction](../context_memory/260321_User_Preference_Modeling_Conversational_LLM_Agents_Weak_Rewards_Retrieval_Augmented_Interaction.md) · 260321
- **next** [One Frozen Simulator Is Not Enough: Simulator Collapse in Multi-Agent RL](../agent_evaluation/260812_Paper_One_Frozen_Simulator_Is_Not_Enough_Simulator_Collapse_In_Multi_Agent_RL.md) · 260812
- **peer** [Weightless Fine-Tuning: Personalizing LLMs via Logit-Space Transport](260811_Paper_Weightless_Fine_Tuning_Personalizing_LLMs_Via_Logit_Space_Transport.md) · 260811
- **see also** [Persona Engineering: A Field Guide to AI Synthetic Personas — Ishan Anand, InsightSciences.ai](../agent_evaluation/260729_Blog_Persona_Engineering_Field_Guide_AI_Synthetic_Personas_Ishan_Anand.md) · 260729
