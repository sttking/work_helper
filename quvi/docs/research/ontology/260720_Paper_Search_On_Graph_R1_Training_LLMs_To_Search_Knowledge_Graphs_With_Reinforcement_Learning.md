# Search-on-Graph-R1: Training Large Language Models to Search Knowledge Graphs with Reinforcement Learning

**Source** arXiv preprint · 2026-07-20 · [original](https://arxiv.org/abs/2607.18481) · Jia Ao Sun, Yu Hao, Fengran Mo, Zhan Su, Yuchen Hui, Bang Liu, Jian-Yun Nie — **Université de Montréal · Mila (Québec AI Institute) · McGill · Halmstad University College · Canada CIFAR AI Chair**
**Difficulty** L3 · **Verdict** KEEP

## Abstract
KGQA requires navigating from topic entities to an answer several relations away; recent methods prompt a **frontier** LLM to explore the graph via a retrieval tool, but their reliance on frontier-scale inference makes them costly to deploy. **Search-on-Graph-R1** internalizes navigation into a **compact 8B model** through **SFT then RL**. The central idea: **scaffold a frontier teacher with each question's gold SPARQL query**, so the teacher traverses a *known answer-bearing path* with a live `Search` tool rather than having to discover it — and because every call executes against a live Freebase server, the distilled trajectories are **grounded in the KG by construction**. On WebQSP, CWQ, and GrailQA, the 8B model **surpasses every frozen frontier-LLM system** compared and posts the strongest CWQ results, using **no auxiliary module at inference and no LLM judge during training**. Ablation shows SFT and RL contribute complementary gains, the approach transfers across model families, and RL learns to reach answers in **fewer Search calls** than its SFT initialization.

## Progression
- **prev** [KG-Hopper: Empowering Compact Open LLMs with Knowledge Graph Reasoning via Reinforcement Learning](260322_KG_Hopper_Compact_Open_LLMs_Knowledge_Graph_Reasoning_RL.md) · 260322
- **prev** [KG-Reasoner: A Reinforced Model for End-to-End Multi-Hop Knowledge Graph Reasoning](260414_KG_Reasoner_Reinforced_End_to_End_Multi_Hop_Knowledge_Graph_Reasoning.md) · 260414
- **peer** [DeLIVeR: Decomposed Learning for Information-grounded Veracity Recognition via Reinforced Knowledge Graph Exploration](260720_Paper_DeLIVeR_Decomposed_Learning_Information_Grounded_Veracity_Recognition_Reinforced_Knowledge_Graph_Exploration.md) · 260720
