# SynAE: A Framework for Measuring the Quality of Synthetic Data for Tool-Calling Agent Evaluations

**Source** arXiv preprint · 2026-05-22 · [original](https://arxiv.org/abs/2605.22564) · Shuaiqi Wang, Aadyaa Maddi, Giulia Fanti (**Carnegie Mellon University**); Zinan Lin (**Microsoft Research**)
**Difficulty** L3 · **Verdict** CORE
- **Artifacts**: live demo at `synae-2026-synae-demo.static.hf.space` · code at `github.com/wsqwsq/SynAE` · CC BY 4.0

## Abstract
Tool-calling agents are commonly evaluated and tested with a static dataset of execution traces containing input commands, agent responses, and tool-call records, but internal production datasets are often sensitive or sparse and hard to use as-is. As a result, cases of replacing or augmenting evaluation data with synthetic datasets are increasing, but quantifying how well synthetic data reflects real data is the core challenge. SynAE is a framework for evaluating how well a synthetic benchmark for multi-turn tool-calling agents replicates and augments the characteristics of real trajectories. It measures the 3 axes of validity, fidelity, and diversity over 4 metric categories: (i) task instruction and intermediate response, (ii) tool call, (iii) final output, (iv) downstream evaluation. It validates on recent agent benchmarks, detects common failure modes of synthetic data with a controlled generation scheme, and shows that a single metric is not sufficient.

## Progression
- **next** [From synthetic enterprise data evaluations to real Microsoft Copilot AI confidence](261030_Blog_From_Synthetic_Enterprise_Data_Evaluations_To_Real_Microsoft_Copilot_AI_Confidence.md) · 261030 — SynAE measures how well synthetic tool-calling data replicates real trajectories; Copilot's synthetic tenants report no comparison against real outcomes
- **peer** [ORBIT: Scalable and Verifiable Data Generation for Search Agents on a Tight Budget](../model_training/260401_ORBIT_Scalable_Verifiable_Data_Generation_Search_Agents.md) · 260401 · [ToolWeave: Structured Synthesis of Complex Multi-Turn Tool-Calling Dialogues](../model_training/260403_ToolWeave_Structured_Synthesis_Complex_Multi_Turn_Tool_Calling_Dialogues.md) · 260403 · [State-Grounded Multi-Agent Synthetic Data Generation for Tool-Augmented LLMs](../model_training/260615_Paper_State_Grounded_Multi_Agent_Synthetic_Data_Generation_For_Tool_Augmented_LLMs.md) · 260615
