# Local-Splitter: A Measurement Study of Seven Tactics for Reducing Cloud LLM Token Usage on Coding-Agent Workloads

**Source** arXiv preprint · 2026-04-14 · [original](https://arxiv.org/abs/2604.12301) · Justice Owusu Agyemang, Jerry John Kponyo, Elliot Amponsah, Godfred Manu Addo Boakye, Kwame Opuni-Boachie Obour Agyekum — **Sperix Labs**; **VIA Cybersecurity Lab, KNUST**; **Quantum and Assistive Technologies Lab, KNUST** (Ghana)
**Difficulty** L2 · **Verdict** CORE
- **Code**: `github.com/jayluxferro/local-splitter` — source, workloads and evaluation harness released (CC BY 4.0)

## Abstract
Presents a systematic measurement study of seven tactics for reducing token usage by placing a small local model as a triage layer in front of a cloud LLM. The seven tactics are (1) local routing, (2) prompt compression, (3) semantic caching, (4) local drafting with cloud review, (5) minimal-diff edits, (6) structured intent extraction, (7) batching with vendor prompt caching. All tactics are implemented as an open-source shim supporting both an MCP and an OpenAI-compatible HTTP surface, and it supports both Ollama-based local models and cloud models behind OpenAI-compatible endpoints. It performs individual, pairwise, and greedy-additive subset evaluations across four coding-agent workload classes (edit-heavy, explanation-heavy, general chat, RAG-heavy). The key finding is that the T1 (local routing) + T2 (prompt compression) combination achieves 45-79% cloud-token savings on edit-heavy and explanation-heavy workloads, while RAG-heavy workloads achieve 51% savings with the full tactic set including T4 (draft-review). That the optimal tactic combination varies by workload is the most actionable finding for practitioners.

⚠️ **Three scope conditions that govern every number below and were absent from this summary.**
1. **There is no frontier model in the evaluation.** "To eliminate network variance, the cloud model is **also served locally via Ollama**: **Gemma 3 4B** acts as a stronger 'cloud' model relative to the **Llama 3.2 3B** local model." The measured setup is a 3B model triaging for a 4B model. The authors argue token savings are model-pair-agnostic, but list "we evaluate a single model pair… tactic rankings may differ with other pairings" as their first limitation.
2. **10 synthetic samples per workload class**, two runs, ~96 runs total. Per-tactic variance is ±2–7 pp for T1–T4 and **±3–14 pp for T5–T7**.
3. **Quality got *worse*, and it was measured.** §6.5 reports the baseline winning **15 of the consistent verdicts against the treatment's 5** (T1) and **15 vs 6** (T1+T2) over 40 judged pairs each. The savings are not free.

## Progression
