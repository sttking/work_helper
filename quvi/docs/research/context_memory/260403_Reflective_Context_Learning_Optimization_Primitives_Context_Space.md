# Reflective Context Learning: Studying the Optimization Primitives of Context Space

**Source** COLM 2026 (under review) · 2026-04-03 · [original](https://arxiv.org/abs/2604.03189) · Nikita Vassilyev, William Berrios, Ruowang Zhang, Bo Han, Douwe Kiela, Shikib Mehri (Contextual AI)
**Difficulty** L3 · **Verdict** CORE

## Abstract
A general-purpose agent must learn from experience in a way that generalizes across tasks and environments. The fundamental problems of learning — credit assignment, overfitting, forgetting, local optima, high-variance learning signal — exist equally whether in parameter space or context space, yet they have not been systematically explored in context space. RCL (Reflective Context Learning) is a unified framework for agents that learn through repeated interaction, reflection on behavior and failure modes, and iterative updates to context. Reflection converts the trajectory and current context into a directional update signal analogous to a gradient, and mutation applies this signal to improve future behavior in context space. By systematically introducing classical optimization primitives — batching, improved credit assignment, auxiliary loss, failure replay, grouped rollout — into context optimization, it achieves improvements over strong baselines on AppWorld, BrowseComp+, and RewardBench2.

## Progression
- **prev** [Agentic Context Engineering: Evolving Contexts for Self-Improving Language Models](251006_Paper_ACE_Agentic_Context_Engineering_Evolving_Contexts_Self_Improving.md) · 251006 — ACE is RCL's primary baseline; RCL adds optimization primitives (batching, credit assignment, momentum) on top of ACE's grow-and-refine
- **prev** [MemRL: Self-Evolving Agents via Runtime RL on Episodic Memory](260103_MemRL_Self_Evolving_Agents_Via_Runtime_RL.md) · 260103
- **prev** [Live-Evo: Online Evolution of Agentic Memory from Continuous Feedback](260202_Live_Evo_Online_Evolution_Of_Agentic_Memory.md) · 260202
- **prev** [System Prompt Optimization with Meta-Learning](250514_Paper_MetaSPO_System_Prompt_Optimization_Meta_Learning.md) · 250514
- **next** [From Context to Skills: Can Language Models Learn from Context Skillfully?](260430_Ctx2Skill_From_Context_to_Skills_Self_Evolving_Skill_Discovery.md) · 260430
- **rival** [Textual Gradients are a Flawed Metaphor for Automatic Prompt Optimization](251215_Paper_Textual_Gradients_Flawed_Metaphor_Automatic_Prompt_Optimization.md) · 251215 — Challenges the gradient analogy that RCL builds upon — if textual gradients are flawed, RCL's reflection=gradient may need reinterpretation
- **peer** [TextReg: Mitigating Prompt Distributional Overfitting via Regularized Text-Space Optimization](260520_Paper_TextReg_Mitigating_Prompt_Distributional_Overfitting_Regularized_Text_Space.md) · 260520 · [Contexting as Recommendation: Evolutionary Collaborative Filtering for Context Engineering](260515_Contexting_As_Recommendation_Evolutionary_Collaborative_Filtering_Context_Engineering.md) · 260515
