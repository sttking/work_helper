# Toolformer: Language Models Can Teach Themselves to Use Tools

**Source** arXiv · 2023-02-09 · [original](https://arxiv.org/abs/2302.04761) · Timo Schick, Jane Dwivedi-Yu, Roberto Dessi, Roberta Raileanu, Maria Lomeli, Luke Zettlemoyer, Nicola Cancedda, Thomas Scialom (Meta AI Research)
**Difficulty** L4 · **Verdict** STAR

## Abstract

**[ReAct(221006)](221006_ReAct_Reasoning_And_Acting.md) proposed the interleaved reasoning-acting paradigm, but it lacked a mechanism to automatically learn tool use itself.**

Language models excel at few-shot learning but still struggle with basic functions such as arithmetic and fact retrieval. To resolve this paradox, Toolformer proposes a method by which a language model **learns, via self-supervised learning, which API to call, when to call it, what arguments to pass, and how to use the results — all on its own**. It integrates five external tools — a calculator, a QA system, a search engine, a translation system, and a calendar — and requires only a few demonstrations for each API. Built on GPT-J 6.7B, Toolformer achieves zero-shot performance competitive with — and on math and factual-lookup tasks well beyond — models more than 10× larger (OPT 66B, GPT-3 175B) across a variety of downstream tasks, **without sacrificing its core language modeling ability** (perplexity is unchanged versus the same model fine-tuned on the same corpus without API calls). It remains behind GPT-3 175B on open-domain QA, where the simple BM25 search tool is the bottleneck.

## Progression
- **prev** [ReAct: Synergizing Reasoning and Acting in Language Models](221006_ReAct_Reasoning_And_Acting.md) · 221006
- **next** [Voyager: An Open-Ended Embodied Agent with LLMs](230525_Voyager_Open_Ended_Embodied_Agent.md) · 230525
- **next** [DSPy: Compiling Declarative Language Model Calls](231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005
- **next** [Information Fidelity in Tool-Using LLM Agents: A Martingale Analysis of MCP](260210_Information_Fidelity_Tool_Using_LLM_Agents.md) · 260210
- **next** [AgentTuning: Enabling Generalized Agent Abilities for LLMs](../model_training/231019_AgentTuning_Enabling_Generalized_Agent_Abilities.md) · 231019 — AgentTuning differentiates: composite agent behavior across 6 envs vs Toolformer single-tool
