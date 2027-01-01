# Is Grep All You Need? How Agent Harnesses Reshape Agentic Search

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.15184) · Sahil Sen, Akhil Kasturi, Elias Lumer, Anmol Gulati, Vamse Kumar Subbiah (all **PricewaterhouseCoopers, U.S.**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

An empirical study that systematically compares, in agentic search systems, the interaction between retrieval strategy (grep vs vector retrieval) and the agent harness · tool-calling paradigm. Two experiments are run on a 116-question sample of LongMemEval. Experiment 1 compares grep and vector retrieval across a custom harness, Chronos, and provider-native CLI harnesses (Claude Code, Codex, Gemini CLI), and evaluates two ways of delivering tool output — passing it inline versus separating it out in a file-based manner. Experiment 2 progressively mixes unrelated conversation history into grep-only · vector-only retrieval to increase the proportion of distracting material. Ultimately it confirms that while grep generally shows higher accuracy than vector retrieval, the overall score varies substantially with which harness and tool-calling style is used, even on the same underlying data.

## Progression
- **prev** [RAG is dead, long live agentic retrieval](../context_memory/250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) · 250529
- **see also** [A Unified Framework for the Evaluation of LLM Agentic Capabilities](../agent_evaluation/260527_A_Unified_Framework_For_The_Evaluation_Of_LLM_Agentic_Capabilities.md) · 260527
