# The Third Restructuring of Software Form: From the Three-Tier Architecture to Storage, Models, and Agents

**Source** arXiv preprint · 2026-08-20 · [original](https://arxiv.org/abs/2608.20201) · Wei Lin, Tao Zhou, Zhaofei Xie, Changgui Hong — **Nanjing Liancheng Intelligent Technology Group**, Nanjing, China
**Difficulty** L3 · **Verdict** CORE
- **Index terms**: software form, large language models, agents, database, Software 3.0, LLM OS, agentic computing

## Abstract

Software form has shifted twice — **Software 1.0**, where instructions determine behavior, and **Software 2.0**, where data does. This paper argues a third shift is underway (**Software 3.0**, where *context and reasoning* determine behavior) and makes a specific, falsifiable prediction about its terminal form: **a generalized database** (the unified abstraction of all persistent state and memory), **a large model** (the reasoning core), and **an agent** (the execution loop connecting them). The three-tier architecture collapses: the UI layer is absorbed by on-demand model generation, the business-logic layer is re-partitioned along **"expressibility × criticality"** into model reasoning and storage constraints with residual deterministic logic surviving as tools, and only the data layer is elevated — into the *sole* persistent infrastructure. The paper formalizes the thesis, gives a minimal reference architecture, reports evidence from prototypes and a live model, and delimits where it fails: determinism, cost, security, and verifiability.

## Progression
- **prev** [Software 2.0](171111_blog_software_2_0_andrej_karpathy.md) · 171111 — the Software 1.0/2.0 framing this paper extends into a third shift
- **prev** [An Alternate Agentic AI Architecture (It's About the Data)](../ontology/260423_RUBICON_Alternate_Agentic_AI_Architecture_Data.md) · 260423
- **rival** [Software Is Changing (Again)](250617_andrej_karpathy_software_is_changing_again.md) · 250617 — inverts the primacy: storage rather than the model is the unified abstraction, and names the three-tier architecture as the casualty
- **peer** [MemGPT: Towards LLMs as Operating Systems](../context_memory/231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
