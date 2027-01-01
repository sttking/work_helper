# AgenticAI-DialogGen: Topic-Guided Conversation Generation for Fine-Tuning and Evaluating Short- and Long-Term Memories of LLMs

**Source** arXiv preprint · 2026-04-14 · [original](https://arxiv.org/abs/2604.12179) · Manoj Madushanka Perera, Adnan Mahmood, Kasun Eranda Wijethilake, Quan Z. Sheng — **School of Computing, Macquarie University, Sydney**
**Difficulty** L2 · **Verdict** CORE

## Abstract

Despite improvements in LLMs' ability to handle extended conversational context, fine-tuning and evaluation remain difficult due to the absence of datasets that encode short-term and long-term memory simultaneously. Existing conversational datasets either lack memory grounding, ignore topic continuity, or rely on costly human annotation. To address this problem, the authors propose AgenticAI-DialogGen, a modular agent-based framework that generates persona-grounded and topic-guided conversations without human supervision. LLM agents perform knowledge graph extraction, topic identification, speaker persona construction, and topic-guided conversation simulation, while a QA module generates memory-grounded QA pairs from short-term and long-term conversation history. In the resulting TopicGuidedChat (TGC) dataset, long-term memory is encoded as a speaker-specific knowledge graph and short-term memory as the newly generated topic-guided conversations. Evaluation shows that AgenticAI-DialogGen yields high conversation quality, and an LLM fine-tuned on the TGC dataset achieves improved performance on memory-grounded QA tasks.

## Progression
- **prev** [Self-Instruct: Aligning Language Models with Self-Generated Instructions](221220_Self_Instruct_Aligning_LMs_With_Self_Generated_Instructions.md) · 221220
- **prev** [AgentTuning: Enabling Generalized Agent Abilities for LLMs](231019_AgentTuning_Enabling_Generalized_Agent_Abilities.md) · 231019
- **prev** [Magpie: Alignment Data Synthesis from Scratch](240612_Magpie_Alignment_Data_Synthesis_From_Scratch.md) · 240612
- **prev** [Optimsyn: Influence-Guided Rubrics Optimization for Synthetic Data Generation](260401_Optimsyn_Influence_Guided_Rubrics_Optimization_Synthetic_Data_Generation.md) · 260401
