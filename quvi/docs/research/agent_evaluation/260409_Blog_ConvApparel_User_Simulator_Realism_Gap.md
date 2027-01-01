# ConvApparel: Measuring and bridging the realism gap in user simulators

**Source** Google Research · 2026-04-09 · [original](https://research.google/blog/convapparel-measuring-and-bridging-the-realism-gap-in-user-simulators/) · **Ofer Meshi and Sally Goldman** (Google Research) — blog byline; Krisztian Balog, Avi Caciularu, Guy Tennenholtz, Jihwan Jeong, Amir Globerson and Craig Boutilier are credited as paper co-authors in the acknowledgements
**Difficulty** L3 · **Verdict** CORE

## Summary

- User simulators are essential infrastructure for conversational-agent evaluation, yet whether they behave like real users is itself usually unverified.
- Google Research releases ConvApparel: 4,000+ human-AI apparel-shopping conversations, ~15,000 turns, per-turn self-reports, collected against both a helpful and a deliberately bad recommender.
- Measured on population alignment, a human-likeness discriminator and counterfactual adaptation, the realism gap proves measurable and hard to close; ICL/SFT beat prompt-based simulators.

## Progression
The user simulator is the hidden infrastructure of conversational-agent evaluation. Pattern-specific evaluation was established in [「Evaluating Agents: Pattern-Specific Scorers」(250122)](250122_Evaluating_Agents_Pattern_Specific_Scorers.md), but **the realism of the simulator itself** remained an evaluation gap. ConvApparel quantifies this gap for the first time. Where the principal-agent–oriented SocialReasoning-Bench measures the protection of user interests, ConvApparel sits one layer below in the evaluation hierarchy in that it measures the fidelity of the "user role" itself used in that evaluation. Where [「User Preference Modeling for Conversational LLM Agents」(260321)](../context_memory/260321_User_Preference_Modeling_Conversational_LLM_Agents_Weak_Rewards_Retrieval_Augmented_Interaction.md) addresses user-preference modeling, ConvApparel addresses the inverse problem of simulating user behavior.

- **prev** [Evaluating Agents: Pattern-Specific Scorers](250122_Evaluating_Agents_Pattern_Specific_Scorers.md) · 250122
- **prev** [General Agent Evaluation](260226_General_Agent_Evaluation.md) · 260226
- **prev** [User Preference Modeling for Conversational LLM Agents: Weak Rewards from Retrieval-Augmented Interaction](../context_memory/260321_User_Preference_Modeling_Conversational_LLM_Agents_Weak_Rewards_Retrieval_Augmented_Interaction.md) · 260321
