# Schema-Agnostic Graph Reasoning Agent for Hybrid Knowledge Graphs

**Source** arXiv preprint · 2026-08-16 · [original](https://arxiv.org/abs/2608.15834) · Marius Dragic, Ruben Ifrah, Alexandre Rio (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The seven tools' exact signatures, the hybrid graph's construction, the full-context baseline's configuration, and the graph-free control's design are reconstructed from the abstract and are **unverified**.

## Abstract

The observation the paper builds on is an analogy: a tool-calling agent navigates an unfamiliar codebase with a handful of **generic primitives** — `ls`, `cat`, `grep` — and a knowledge graph admits the same interface, since **listing neighbours, reading node content and searching descriptions are the same operations on a different substrate**. **GRA** (Graph Reasoning Agent) explores **hybrid** knowledge graphs — nodes are either **textual concepts or relational tables** — with **seven generic tools**, discovering everything domain-specific **at run time**. On **UFK-M** (Unified Factory Knowledge Model), an industrial benchmark of **258 analytical questions** whose gold answers come from executing validated SQL programs, GRA beats a **full-context agent by 5.1 pp (88.4% vs. 83.3%)** while reading **under a third of its input tokens**. A **graph-free control** shows the gain comes **chiefly from selective agentic access rather than from graph topology**, and that the effect depends on a model able to drive tools reliably. The paper's own summary: *seeing less, the agent answers better.*

## Progression
- **rival** [Code-on-Graph: Iterative Programmatic Reasoning via Large Language Models on Knowledge Graphs](260602_Code_on_Graph_Iterative_Programmatic_Reasoning_LLMs_Knowledge_Graphs.md) · 260602 — code channel vs tool channel for LLM access to a knowledge graph
