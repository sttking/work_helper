# Memory is Reconstructed, Not Retrieved: Graph Memory for LLM Agents

**Source** arXiv preprint · 2026-06-05 · [original](https://arxiv.org/abs/2606.06036) · Shuo Ji, Yibo Li (corresponding), Bryan Hooi — all National University of Singapore
**Difficulty** L3 · **Verdict** CORE
---

## Abstract

When an LLM agent reasons over a lengthening interaction history, the common approach is **retrieve-then-reason** — a pipeline that first statically pulls top-k from a memory store and then reasons on top of it. Borrowing the view that human memory is not *retrieving a fixed item* but *reconstructing from cues*, this paper proposes **MRAgent**. MRAgent represents memory as a **Cue–Tag–Content graph** and, at inference time, embeds LLM reasoning directly inside the memory-access path, dynamically reconstructing the retrieval path by **iteratively exploring and pruning** it according to accumulated evidence. Unlike static top-k search, which memory is accessed varies with the question and context. On LoCoMo and LongMemEval it shows up to a **23%** improvement over baselines while cutting token consumption to 118k (vs. Mem0 245k, A-Mem 632k). A Theorem 4.1 shows the active hypothesis class strictly contains the passive one for any retrieval budget T≥2. Note the runtime claim is weaker than the token claim — 586.11 s vs Mem0's 533.29 s.

---

## Progression
- **rival** [Storage Is Not Memory: A Retrieval-Centered Architecture for Agent Recall](260506_Storage_Is_Not_Memory_Retrieval_Centered_Architecture_For_Agent_Recall.md) · 260506 — Storage ≠ memory; shares the LoCoMo and LongMemEval benchmarks
- **rival** [Contextual Agentic Memory is a Memo, Not True Memory](260430_Contextual_Agentic_Memory_is_Memo_Not_True_Memory.md) · 260430 — Memory is not lookup (a memo vs true memory)
