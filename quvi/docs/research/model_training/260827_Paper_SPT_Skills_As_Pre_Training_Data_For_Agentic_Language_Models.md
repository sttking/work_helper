# SPT: Skills as Pre-Training Data for Agentic Language Models

**Source** arXiv preprint · 2026-08-27 · [original](https://arxiv.org/abs/2608.26563) · Yufei Sun, Yudong Li, Yiming Cheng (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Agentic (tool-using) language models are mainly trained on tool-call traces and agent trajectories during post-training. These data provide direct behavioral supervision, but producing them requires task environments, execution, and verification, making broad tool and task coverage expensive. Publicly available skills offer another source of training data: they encode reusable tool semantics and workflows but are typically used only as inference-time context. We introduce Skill Pre-Training (SPT), a mid-training method that applies causal language modeling to SkillCorpus, a collection of public multi-file skill packages, optionally mixed with general data. To preserve relations among files within each package, we also introduce Reference Insert, a reference-aware assembly strategy that places supporting files near their mentions in the primary instruction. Experiments across multiple model scales and post-training recipes show that SPT consistently improves agentic performance over mid-training on general or trajectory data, while largely preserving general performance. Data mixture experiments show additional benefits from combining skill data with general annealing corpora. These results indicate that skill packages are a valuable data source for pre-training agentic language models.

## Progression
- **prev** [MidTool: Mid-training Data Synthesis for Agentic Tool Use](260820_Paper_MidTool_Mid_Training_Data_Synthesis_For_Agentic_Tool_Use.md) · 260820 — Same mid-training stage for agentic tool use; SPT replaces a synthesized tool corpus with existing public skill packages
- **prev** [Internalizing Tool Knowledge in Small Language Models via QLoRA Fine-Tuning](260518_Internalizing_Tool_Knowledge_Small_Language_Models_QLoRA.md) · 260518 — Both move tool knowledge from context into weights; SPT does it at mid-training over open skill corpora instead of QLoRA on one fixed catalog
- **next** [Agentic Continual Pre-training for Data Science Agents](261212_Paper_Agentic_Continual_Pre_Training_For_Data_Science_Agents.md) · 261212 — plain next-token training on existing skill packages; here on analysis code paired with its data, admitted only after a check against that data
