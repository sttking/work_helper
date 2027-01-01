# MeMo: Memory as a Model

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.15156) · Ryan Wei Heng Quek, Sanghyuk Lee, Alfred Wei Lun Leong, Arun Verma, Alok Prakash, Nancy F. Chen, Bryan Kian Hsiang Low, Daniela Rus, Armando Solar-Lezama — **NUS** (Institute of Data Science / CS / NUSGS), **A\*STAR**, **University of Tokyo**, **Liquid AI**, **MIT CSAIL**, **AI Singapore**, **Singapore-MIT Alliance for Research and Technology (SMART)**
**Difficulty** L3 · **Verdict** CORE

## Abstract

Injecting new/specialized knowledge into a large LLM typically uses fine-tuning or RAG, but both have limits. Fine-tuning touches model parameters and risks corrupting existing knowledge, while RAG is vulnerable to retrieval errors and struggles to trace multi-hop relationships. This paper proposes **MeMo (Memory as a Model)** — a modular framework that adds a separate **memory model** without touching LLM parameters. MeMo (1) can handle intricate relationships spanning multiple documents, (2) is robust to retrieval errors, (3) causes no corruption of the original model's knowledge, (4) works without access to model weights·probability outputs, and (5) keeps retrieval performance constant regardless of dataset scale. It showed competitive results against existing approaches on three benchmarks: BrowseComp-Plus, NarrativeQA, and MuSiQue.

**The naming matters and is worth adopting**: the frozen LLM is the **Executive model** (`ℳ_θ`), the trained store is the **Memory model** (`ℳ_φ`), and a third **Generator model** (`ℳ_gen`) builds the training data. All three are distinct roles in the paper, and the Memory model is deliberately *smaller* than the Executive.

## Progression
- **prev** [Storage Is Not Memory: A Retrieval-Centered Architecture for Agent Recall](260506_Storage_Is_Not_Memory_Retrieval_Centered_Architecture_For_Agent_Recall.md) · 260506
- **rival** [Memory and Continual Learning: Engram's Dan Biderman and Jessy Lin](260624_Blog_Memory_And_Continual_Learning_Engram_Dan_Biderman_Jessy_Lin.md) · 260624 — both 'memory as a model' but MeMo keeps it a SEPARATE module untouching weights (to avoid corruption) — the exact hazard Engram bets it can beat by training into weights
