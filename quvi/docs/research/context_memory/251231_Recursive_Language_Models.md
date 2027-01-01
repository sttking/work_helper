# Recursive Language Models

**Source** arXiv preprint · 2025-12-31 · [original](https://arxiv.org/abs/2512.24601) · Alex L. Zhang, Tim Kraska, Omar Khattab (**MIT CSAIL** — confirmed in the paper body; the arXiv abstract page lists no affiliation)
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/alexzhang13/rlm

## Abstract
A paper that treats arbitrary-length prompt processing through the lens of inference-time scaling. **Extending the lineage in which [「MemGPT: Towards LLMs as Operating Systems (231012)」](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) manages context with a human-designed OS-style memory hierarchy, this paper moves the agent of that management away from external design and onto the LM's own code execution and recursion.** The **Recursive Language Model (RLM)** is a general-purpose inference paradigm that treats a long prompt not as model input but as **part of the external environment**: the LLM programmatically inspects and decomposes the prompt inside a persistent Python REPL and **recursively sub-calls itself** on those fragments. RLM processes inputs up to 100× (2 orders of magnitude) the model's context window, and even on short prompts it achieves — by the median across 4 long-context benchmarks with GPT-5 — +26% over compaction, +130% over CodeAct with sub-calls, and +13% over Claude Code, at comparable cost. Moreover, **RLM-Qwen3-8B**, the first model post-trained around RLM, surpasses the base Qwen3-8B by an average of 28.3% and approaches vanilla GPT-5 on 3 long-context tasks.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012 — An explicit memory hierarchy (human-designed) → implicit management by the LM's own code execution and recursion
- **next** [Recursive Language Models](260101_Recursive_Language_Models.md) · 260101 — The original paper → Prime Intellect's third-party reproduction and extension (INTELLECT-3, Oolong)
- **next** [Continual Learning for Long-Running Agents: Agents That Keep Getting Better](260630_Blog_Continual_Learning_For_Long_Running_Agents_Prime_Intellect.md) · 260630 — the foundational RLM paradigm this talk operationalizes; RLM-Qwen3-8B (post-trained RLM) is the proof of the talk's 'train the harness in' thesis
- **rival** [Two Experiments on AI Agent Compaction](250830_Context_Engineering_Compaction.md) · 250830 — Lossy compression (compaction) vs a lossless symbolic approach
- **rival** [Self-Compacting Language Model Agents](260622_Paper_Self_Compacting_Language_Model_Agents.md) · 260622 — lossless REPL recursion vs timed lossy compaction
- **empirical_backup** [Claude for Long-Horizon Tasks — Lance Martin, Anthropic](../agent_engineering/260722_Blog_Claude_For_Long_Horizon_Tasks_Lance_Martin_Anthropic.md) · 260722
- **peer** [ReContext: Recursive Evidence Replay as LLM Harness for Long-Context Reasoning](260702_Paper_ReContext_Recursive_Evidence_Replay_LLM_Harness_Long_Context_Reasoning.md) · 260702
