# Improving Multi-turn Dialogue Consistency with Self-Recall Thinking

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.15102) · Renning Pang, Tian Lan, Leyuan Liu, Xiaoming Huang, Piao Tong, Xiaosong Zhang (**University of Electronic Science and Technology of China**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLM-based multi-turn dialogue systems suffer from (1) **long-range contextual dependency** (information from a distant turn is needed for the current answer, but is lost when compressed into the prompt) and (2) **sparse informative signal** (only a few of dozens of turns are meaningful). This paper proposes **Self-Recall Thinking (SRT)** — a framework that internalizes selective historical turn retrieval into the model's reasoning step rather than the prompt. It consists of three components: (a) **dependency construction** to generate a recall chain, (b) **capability initialization** to learn recall-token reasoning, and (c) **reasoning improvement based on verifiable reward**. SRT improves F1 by 4.7% over prior methods and reduces end-to-end latency by 14.7%.

⚠️ **The recall mechanism is not a turn index.** Each recall action emits a **`<HIS>`** tag that **verbatim-copies a selected historical utterance** into the reasoning trace — the text still enters the context window, just selectively and under the model's own control. (`<recall>turn_idx</recall>` as previously recorded appears nowhere.) The paper's own framing of why this works, from the attention analysis: "**This verbatim copying action forces the attention mechanism to focus on the recalled fact, bypassing the issues of dilution and interference** for that piece of information."

**The per-turn cycle is five steps**, not a single recall call: `analyze → recall → cite → reason → answer`.

⚠️ **The two headline numbers do not appear as single entries in the results table.** Against the strongest baseline (Coconut) the F1 margins are **+3.4 (SRQA), +0.9 (CoQA), +3.6 (SimpleQA)**; the quoted comparisons in the text are "+2.5% over RQ-RAG", "+3.6% over Coconut", "+5.3% over LD-Agent". Absolute latencies are **8.7–9.1 s for SRT against 9.9–14.8 s for baselines** — the 14.7% is relative to the slower end, and no system here is fast in absolute terms.

## Progression
- **prev** [MemReread: Enhancing Agentic Long-Context Reasoning via Memory-Guided Rereading](260511_MemReread_Memory_Guided_Rereading_Agentic_Long_Context_Reasoning.md) · 260511
