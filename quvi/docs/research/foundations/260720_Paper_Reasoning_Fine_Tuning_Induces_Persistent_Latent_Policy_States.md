# Reasoning Fine-Tuning Induces Persistent Latent Policy States

**Source** arXiv preprint · 2026-07-20 · [original](https://arxiv.org/abs/2607.18532) · Abir Harrasse, Michael Lan, Hunar Batra, Fateme Hashemi Chaleshtori, Chaithanya Bandi
**Difficulty** L3 · **Verdict** CORE

## Abstract
Reasoning-specialized LLMs beat base models, but *what internal change* is responsible is unclear: does reasoning fine-tuning improve **local token-level competence** or **globally reorganize how models structure inference over time**? The paper models Chain-of-Thought as a **switching dynamical system (SDS)** whose internal representations evolve under **discrete latent policy states**, combining **time-aware contrastive representation learning** with **discrete regime discovery** to recover latent policies from activation trajectories. Across four benchmarks and 1.5B–32B models, reasoning-fine-tuned models show **richer latent-policy organization** — more differentiated transition structure, model-dependent changes in state utilization/persistence/mixing. The recovered regimes are **functionally specialized** to reasoning stages, and controls confirm the structure is not explained by correctness or modeling priors. Causal interventions clinch it: state-swap ablations reduce one-step predictive fit, and **transplanting reasoning dynamics into base models improves hard-problem performance**; SDS-guided pruning of failure-prone prefixes **beats self-consistency in 11/12 settings** (up to +12.5pp).

## Progression
- **prev** [Loop, Think, & Generalize: Implicit Reasoning in Recurrent-Depth Transformers](260409_Loop_Think_Generalize_Implicit_Reasoning_Recurrent_Depth_Transformers.md) · 260409
- **prev** [Thinking to recall: How reasoning unlocks parametric knowledge in LLMs](260624_Blog_Thinking_To_Recall_How_Reasoning_Unlocks_Parametric_Knowledge_In_LLMs.md) · 260624
- **prev** [On the Role of Reasoning Patterns in the Generalization Discrepancy of Long Chain-of-Thought Supervised Fine-Tuning](../model_training/260402_Reasoning_Patterns_Long_CoT_SFT_Generalization.md) · 260402
