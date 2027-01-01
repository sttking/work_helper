# GEPA: Reflective Prompt Evolution Can Outperform Reinforcement Learning

**Source** ICLR 2026 (Oral) · 2025-07-25 · [original](https://arxiv.org/abs/2507.19457) · Lakshya A Agrawal, Shangyin Tan, Dilara Soylu, Noah Ziems, Rishi Khare, Krista Opsahl-Ong, Arnav Singhvi, Herumb Shandilya, Michael J Ryan, Meng Jiang, Christopher Potts, Koushik Sen, Alexandros G. Dimakis, Ion Stoica, Dan Klein, Matei Zaharia, Omar Khattab (UC Berkeley, Stanford, Notre Dame, Databricks)
**Difficulty** L3 · **Verdict** CORE

## Abstract

RL methods (GRPO, etc.) that adapt an LLM to a downstream task require thousands of rollouts to learn a new task. The authors argue that **the interpretability of language is a far richer learning medium than a policy gradient derived from sparse scalar rewards**. To test this, they introduce **GEPA (Genetic-Pareto)** — a prompt optimizer that learns high-level rules from trial and error via natural-language reflection. It samples trajectories (reasoning, tool calls, tool outputs), reflects on them in natural language to diagnose problems, proposes and tests prompt edits, and combines complementary lessons from the **Pareto frontier**. It outperforms GRPO by an average of 6% (up to 20%) while using **up to 35× fewer rollouts**, and beats MIPROv2 by more than 10%.

## Progression
- **prev** [DSPy: Compiling Declarative Language Model Calls](../agent_engineering/231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005 — GEPA extends the DSPy lineage (shared authors Khattab, Zaharia, Potts); reflective prompt evolution as a DSPy-family optimizer
- **next** [Agentic Context Engineering: Evolving Contexts for Self-Improving Language Models](251006_Paper_ACE_Agentic_Context_Engineering_Evolving_Contexts_Self_Improving.md) · 251006 — ACE uses GEPA as primary baseline; ACE's itemized-bullet delta updates outperform GEPA's monolithic prompt evolution by +12.3pp on AppWorld
- **next** [Textual Gradients are a Flawed Metaphor for Automatic Prompt Optimization](251215_Paper_Textual_Gradients_Flawed_Metaphor_Automatic_Prompt_Optimization.md) · 251215
- **next** [AutoIndex: Learning Representation Programs for Retrieval](260721_Paper_AutoIndex_Learning_Representation_Programs_For_Retrieval.md) · 260721
- **next** [How Cortex AI Function Studio can help improve quality while reducing AI inference costs](../agent_engineering/260721_Blog_How_Cortex_AI_Function_Studio_Can_Help_Improve_Quality_While_Reducing_AI_Inference_Costs.md) · 260721 — GEPA extended from prompt-only search to joint prompt x model search
- **next** [Are Self-Evolving Agents Continual Learners?](261019_Paper_Are_Self_Evolving_Agents_Continual_Learners.md) · 261019 — one of the three methods tested: on drifting streams GEPA's global prompt edits interfere with unseen tasks and overwrite earlier knowledge
- **rival** [Compiling Agentic Workflows into LLM Weights: Near-Frontier Quality at Two Orders of Magnitude Less Cost](../model_training/260522_Paper_Compiling_Agentic_Workflows_Into_LLM_Weights.md) · 260522 — GEPA: reflection in prompt space beats RL; Compiling into Weights: bake procedure into weights instead — opposing answers to 'context vs weights'
- **rival** [SkillOpt: Agent Skills as Trainable Parameters](../agent_engineering/260630_Blog_SkillOpt_Agent_Skills_As_Trainable_Parameters.md) · 260630 — textual-gradient baseline it beats on 52 cells
- **see also** [Data and Environment Curation for Post-Training LLMs — Mahesh Sathiamoorthy, Bespoke Labs](../model_training/260731_Blog_Data_And_Environment_Curation_For_Post_Training_LLMs_Mahesh_Sathiamoorthy.md) · 260731 · [Everything Is a Rollout — Alex Shaw + Ryan Marten, Terminal-Bench, Harbor, Laude Institute](../agent_evaluation/260724_Blog_Everything_Is_A_Rollout_Harbor_Alex_Shaw.md) · 260724
