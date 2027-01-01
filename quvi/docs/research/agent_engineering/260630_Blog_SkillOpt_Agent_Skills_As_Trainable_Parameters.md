# SkillOpt: Agent Skills as Trainable Parameters

**Source** Microsoft Research · 2026-06-30 · [original](https://www.microsoft.com/en-us/research/blog/skillopt-agent-skills-as-trainable-parameters/) · Yifan Yang, Xuemei Gao, Qi Dai, Bei Liu, Kai Qiu, Dongdong Chen, Chong Luo (Microsoft Research)
**Difficulty** L4 · **Verdict** CORE

## Summary
- SkillOpt treats an agent's natural-language skill file as a trainable parameter outside a frozen LLM, optimized by a forward–backward–update loop run entirely in text space.
- Two controls keep it stable: a validation gate that adopts a candidate skill only if it beats the incumbent on held-out data, and a rejected-edit buffer fed back as negative feedback.
- It is best or tied for best on all 52 benchmark × model × mode cells, and trained skills transfer across harnesses while staying compact and human-readable.

## Progression
This bridges two lines. On the **skill-acquisition / self-evolving** side it follows 「「MUSE-Autoskill: Self-Evolving Agents via Skill Creation, Memory, Management, and Evaluation」」 and [「SkillBrew: Multi-Objective Curation of Skill Banks for LLM Agents」](260528_SkillBrew_Multi_Objective_Curation_Skill_Banks_LLM_Agents.md), which create and curate skills as lifecycle artifacts. On the **prompt-optimization** side it inherits the code-augmented agentic-optimizer framing of [「SPEAR: Code-Augmented Agentic Prompt Optimization」](../agent_evaluation/260525_SPEAR_Code_Augmented_Agentic_Prompt_Optimization.md) and takes as direct baselines the textual-gradient lineage — [「GEPA: Reflective Prompt Evolution Can Outperform Reinforcement Learning」](../context_memory/250725_Paper_GEPA_Reflective_Prompt_Evolution_Outperform_RL.md) and the metaphor it critiques in [「Textual Gradients are a Flawed Metaphor for Automatic Prompt Optimization」](../context_memory/251215_Paper_Textual_Gradients_Flawed_Metaphor_Automatic_Prompt_Optimization.md). Delta = treating the *skill file itself* as a gradient-descent-style trainable parameter — full forward/backward/update with a textual learning rate, validation gate, and rejected-edit buffer — rather than curating skills or optimizing a system prompt, giving reusable no-weight artifacts that beat GEPA/TextGrad/EvoSkill on every eval cell.

- **prev** [SkillBrew: Multi-Objective Curation of Skill Banks for LLM Agents](260528_SkillBrew_Multi_Objective_Curation_Skill_Banks_LLM_Agents.md) · 260528 — skill-bank curation as lifecycle artifacts
- **prev** [SPEAR: Code-Augmented Agentic Prompt Optimization](../agent_evaluation/260525_SPEAR_Code_Augmented_Agentic_Prompt_Optimization.md) · 260525 — code-augmented agentic-optimizer framing
- **rival** [GEPA: Reflective Prompt Evolution Can Outperform Reinforcement Learning](../context_memory/250725_Paper_GEPA_Reflective_Prompt_Evolution_Outperform_RL.md) · 250725 — textual-gradient baseline it beats on 52 cells
- **peer** [Agentic Context Engineering: Evolving Contexts for Self-Improving Language Models](../context_memory/251006_Paper_ACE_Agentic_Context_Engineering_Evolving_Contexts_Self_Improving.md) · 251006
- **see also** [Textual Gradients are a Flawed Metaphor for Automatic Prompt Optimization](../context_memory/251215_Paper_Textual_Gradients_Flawed_Metaphor_Automatic_Prompt_Optimization.md) · 251215
