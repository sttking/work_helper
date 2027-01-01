# Meta Context Engineering via Agentic Skill Evolution

**Source** arXiv · 2026-01-21 · [original](https://arxiv.org/abs/2601.21557) · Haoran Ye, Xuning He, Vincent Arak, Haonan Dong, Guojie Song (State Key Laboratory of General Artificial Intelligence, School of Intelligence Science and Technology, Peking University; School of EECS, Peking University) — code: https://github.com/metaevo-ai/meta-context-engineering
**Difficulty** L3 · **Verdict** CORE

## Abstract
While LLM performance depends heavily on inference-time context optimization, existing context engineering (CE) methods rely on manually designed workflows. MCE proposes a bi-level framework in which a **meta-level agent** evolves the CE skill itself through agentic crossover, and a **base-level agent** executes the evolved skill to optimize context into files and code. It achieves a 5.6–53.8% (average 16.9%) relative improvement over SOTA agentic CE across five domains, and also shows advantages in context adaptability, transferability, and efficiency.

## Progression
- **prev** [CEDAR: Context Engineering for Agentic Data Science](260110_CEDAR_Context_Engineering_Agentic_Data_Science.md) · 260110
- **prev** [Agentic Context Engineering: Evolving Contexts for Self-Improving Language Models](251006_Paper_ACE_Agentic_Context_Engineering_Evolving_Contexts_Self_Improving.md) · 251006 — MCE improves ACE (prior SOTA): 13.6x faster / 4.8x fewer rollouts via meta-base separation
- **prev** [DSPy: Compiling Declarative Language Model Calls](../agent_engineering/231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005 — MCE extends DSPy's compiler paradigm from prompts to files/code plus self-improving optimization strategy
- **next** [Information Fidelity in Tool-Using LLM Agents: A Martingale Analysis of MCP](../agent_engineering/260210_Information_Fidelity_Tool_Using_LLM_Agents.md) · 260210
- **next** [SkillRAE: Agent Skill-Based Context Compilation for Retrieval-Augmented Execution](260511_SkillRAE_Agent_Skill_Based_Context_Compilation_Retrieval_Augmented_Execution.md) · 260511
