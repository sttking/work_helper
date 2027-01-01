# CEDAR: Context Engineering for Agentic Data Science

**Source** arXiv · 2026-01-10 · [original](https://arxiv.org/abs/2601.06606) · Rishiraj Saha Roy, Chris Hinze, Luzian Hahn, Fabian Küch (**Department of Generative AI, Fraunhofer IIS**, Erlangen, Bavaria; funded by the Free State of Bavaria, DSgenAI project)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Introduces **CEDAR** — **C**ontext **E**ngineering for **D**ata science with **A**gent **R**outing — an agentic system for automating data science tasks. Data science workflows carry unique challenges such as task complexity, large-scale data, compute limits, and context constraints. CEDAR addresses these through a structured initial prompt with domain-specific input fields, interleaved plan-code block generation by separate LLM agents, and smart history management. Function calls for generating the intermediate texts and the corresponding Python code "ensure that **data stays local**, and only **aggregate statistics** and associated instructions are injected into LLM prompts". Fault tolerance and context management come from **iterative code generation** plus smart history rendering. Viability is demonstrated on canonical Kaggle challenges.

⚠️ **"Data locality principle" is our label, not the paper's** — the string `locality` does not occur anywhere in the paper. The substance is real but its status is lower: "data stays local" is presented in §2.5 as **one advantage of delegating computation to code** (alongside freeing the system from the LLM's math ability), not as a named architectural principle. The stronger and previously unrecorded privacy claim is the next sentence: "We support **on-premise LLMs**, so that **even such data digests need not leave the user's system** (in case working with sensitive data)."

⚠️ **This is a demo paper** (ECIR 2026 demonstration track, per the arXiv comments field). There is no evaluation section, no baseline, and no measured comparison against any other system.

## Progression
- **prev** [DSPy: Compiling Declarative Language Model Calls](../agent_engineering/231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005
- **next** [MCE: Meta Context Engineering via Agentic Skill Evolution](260121_MCE_Meta_Context_Engineering_Via_Agentic_Skill_Evolution.md) · 260121
