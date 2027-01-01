# Continual Learning for Long-Running Agents: Agents That Keep Getting Better

**Source** NVIDIA Developer (Prime Intellect / Jack Min Ong) · 2026-06-30 · [original](https://youtu.be/SVWmuJx0hHM) · Jack Min Ong (founding research engineer, Prime Intellect) — NVIDIA Developer (GTC talk)
**Difficulty** L3 · **Verdict** CORE

## Summary
- The answer to every economic question about long-running agents — reliability, cost-efficiency, latency — is to train your own models with a continual-learning loop.
- The core failure being fixed is context rot: a 1M-token window is not 1M-token reasoning, and both MRCR and GraphWalks degrade sharply near the limit.
- Recursive Language Models address it by passing *references* rather than context, letting the agent reach its data programmatically instead of in-prompt.

## Progression
This is the practitioner-and-productization capstone of the collection's **recursive-harness / long-context line**, converting a research paradigm into a continual-learning program. Its entire architectural spine is [「Recursive Language Models」](251231_Recursive_Language_Models.md) (the paper: treat the long prompt as *external environment*, inspect/decompose it in a persistent Python REPL, and recursively self-call — processing 100× the context window, +26% over compaction, with RLM-Qwen3-8B surpassing its base by 28.3%) and its companion [「Recursive Language Models」](260101_Recursive_Language_Models.md) blog whose **"mismanaged genius hypothesis"** the talk invokes by name — Ong's contribution is to argue that the paper's *post-trained* RLM variant, not the zero-shot prompt, is the real unlock, and to wrap it in a deploy→harvest-traces→feedback→train loop. It takes a **rival_camp** stance to [「Two Experiments on AI Agent Compaction」](250830_Context_Engineering_Compaction.md), which defends compaction as a useful "momentum term that preserves the gradient direction that led to success" — the opposite prescription to Ong's "every compaction, the agent gets lost, so design to avoid it." And its continual-learning loop is the training-platform sibling of 「Self-Training Agents: Hugging Face's Open Agent Ecosystem」, which shows the same deploy→harvest-**traces**→fine-tune loop assembled from open-model tooling (HF Hub traces datasets + skills) — where that piece supplies the open-weights substrate, this one supplies the managed RL-training service and the harness-specificity argument for *why* the loop is necessary.

- **prev** [Recursive Language Models](251231_Recursive_Language_Models.md) · 251231 — the foundational RLM paradigm this talk operationalizes; RLM-Qwen3-8B (post-trained RLM) is the proof of the talk's 'train the harness in' thesis
- **prev** [Recursive Language Models](260101_Recursive_Language_Models.md) · 260101 — companion RLM blog whose 'mismanaged genius hypothesis' the talk invokes by name (models are capable but self-orchestrate poorly)
- **rival** [Two Experiments on AI Agent Compaction](250830_Context_Engineering_Compaction.md) · 250830 — opposite prescription on compaction: this paper defends compaction as a useful 'momentum term'; the talk says every compaction loses the agent, so design to avoid it (use RLM delegation)
- **see also** [The arrival of AGI — Shane Legg](../foundations/251211_Blog_The_Arrival_Of_AGI_Shane_Legg.md) · 251211
