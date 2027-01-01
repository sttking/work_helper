# LLM-as-Code Agentic Programming for Agent Harness

**Source** arXiv preprint · 2026-06-14 · [original](https://arxiv.org/abs/2606.15874) · Junjia Qi, Zichuan Fu, Jingtong Gao, Wenlin Zhang, Hanyu Yan, Xiangyu Zhao — **City University of Hong Kong**; Xian Wu — **Tencent Jarvis Lab**
**Difficulty** L2 · **Verdict** KEEP

## Abstract

Nearly every major LLM agent framework casts the LLM in the role of **orchestrator** — the model decides what to do next, when to call a tool, and when to stop. This paper argues that token explosion, control-flow hallucination, and unreliable completion are not *implementation bugs* but **architectural consequences of offloading deterministic work — looping·branching·sequencing — onto a probabilistic system**. Neither better prompts nor stronger models guarantee the reliability of an LLM agent. The authors therefore propose **Agentic Programming** — all control flow is governed by the *program*, and the LLM is invoked as an adaptive component called **LLM-as-Code**, a part of that program, *only at the points where reasoning·generation is required*. Within each call the model has complete freedom, but it cannot alter the program's execution path. When control lives in the program, the LLM's context is built from the call tree of the execution history, forming a **directed acyclic graph (DAG)**, and the context length of each call is determined not by accumulated steps but by *call depth*. A computer-use agent case study shows that this design is not merely a theoretical stance but practical, substantially improving the stability of long visual operation sequences.

## Progression
- **rival** [Natural-Language Agent Harnesses](260326_Natural_Language_Agent_Harnesses.md) · 260326 — Describing the harness in natural language vs program code; flexibility vs determinism
- **rival** [In-Context Prompting Obsoletes Agent Orchestration for Procedural Tasks](260430_In_Context_Prompting_Obsoletes_Agent_Orchestration_Procedural_Tasks.md) · 260430 — Procedures as prompts vs as program code — opposite prescriptions
