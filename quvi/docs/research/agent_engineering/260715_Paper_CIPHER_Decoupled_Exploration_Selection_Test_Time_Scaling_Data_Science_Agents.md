# CIPHER: A Decoupled Exploration-Selection Framework for Test-Time Scaling of Data Science Agents

**Source** arXiv preprint · 2026-07-15 · [original](https://arxiv.org/abs/2607.14386) · Maxime Heuillet, Sharadind Peddiraju (affiliations not stated on the arXiv page)
**Difficulty** L3 · **Verdict** KEEP

## Abstract
Data science tasks span from closed-ended information extraction to open-ended analysis, which makes them hard to automate. LLM-powered agents are promising here, but existing agents condition their *entire* execution on a **single initial state**, leaving them vulnerable to cascading errors seeded by one suboptimal start. CIPHER is an automated data-science agent that applies **test-time scaling (TTS)** by *generating and selecting multiple initial states for concurrent execution*. Its distinguishing move is to **explicitly decouple** the generation of candidate initial states from their strategic selection for parallel execution — the **Decoupled Exploration-Selection (DES)** framework. Evaluated on two benchmarks (closed-form and open-form tasks), CIPHER exceeds state-of-the-art in *matched-model* comparisons and stays competitive against *larger-model* baselines despite a substantially smaller base LM. The paper further characterizes the DES design space — quantifying how generation strategy, selection strategy, and aggregator-model capacity each contribute — and derives actionable recommendations.

## Progression
- **rival** [EvoDS: Self-Evolving Autonomous Data Science Agent with Skill Learning and Context Management](260602_EvoDS_Self_Evolving_Autonomous_Data_Science_Agent_Skill_Learning_Context_Management.md) · 260602 — same data-science-agent target: within-query inference-time TTS vs cross-task skill-learning self-evolution
