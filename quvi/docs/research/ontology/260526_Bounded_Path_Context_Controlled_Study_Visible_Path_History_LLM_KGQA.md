# Bounded Path Context: A Controlled Study of Visible Path History in LLM-Based Knowledge Graph Question Answering

**Source** arXiv preprint · 2026-05-26 · [original](https://arxiv.org/abs/2605.26645) · Xihang Shan (School of Mathematical Sciences, Xiamen University), Ye Luo (School of Informatics, Xiamen University; corresponding author)
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/AndyShan11/Bounded-Path-Context (MIT)

## Abstract

In LLM-based knowledge graph question answering (KGQA), this paper uses a controlled experiment to ask whether, each time the graph-traversing LLM controller selects a relation, the *entire path history walked so far* must be placed in the prompt in full. **Where 「Peak-Then-Collapse (260525)」 diagnosed that signal differences in the KG tool interface induce RL collapse, this paper isolates *path serialization* among the interface variables and quantifies it via a controlled experiment — separating symbolic path storage from prompt visibility (BPC) and varying only the number of visible hops K, it shows on WebQSP/CWQ that bounded history matches or exceeds full-history while reducing input tokens.** The authors propose Bounded Path Context (BPC), whose core is to separate symbolic path storage from prompt visibility — the full path is kept in memory as-is, but at each relation-selection decision the number of previous hops the LLM *sees* is limited to K. Holding graph neighborhood, beam budget, search depth, decoding, and answer extraction all fixed, only the number of visible hops K is varied to isolate its effect. On WebQSP/CWQ, bounded history is shown to match or exceed full-history prompting while reducing input tokens **at the 9B scale** (⚠️ at 4B only K=1 does — full history beats K=0 there; see Key Results). The message is that path serialization should be treated not as a fixed default but as an *adjustable interface variable*.

## Progression
- **next** [Code-on-Graph: Iterative Programmatic Reasoning via Large Language Models on Knowledge Graphs](260602_Code_on_Graph_Iterative_Programmatic_Reasoning_LLMs_Knowledge_Graphs.md) · 260602
- **peer** 「PathISE: Learning Informative Path Supervision for Knowledge Graph Question Answering」 · 260511 · [KARMA: Knowledge graph-based Automated Reasoning Materialization and Alignment](../model_training/260703_Paper_KARMA_Knowledge_Graph_Based_Automated_Reasoning_Materialization_Alignment.md) · 260703
- **see also** [KG-Hopper: Empowering Compact Open LLMs with Knowledge Graph Reasoning via Reinforcement Learning](260322_KG_Hopper_Compact_Open_LLMs_Knowledge_Graph_Reasoning_RL.md) · 260322
