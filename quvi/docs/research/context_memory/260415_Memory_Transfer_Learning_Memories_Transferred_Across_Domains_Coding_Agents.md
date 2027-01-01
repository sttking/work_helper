# Memory Transfer Learning: How Memories are Transferred Across Domains in Coding Agents

**Source** arXiv preprint · 2026-04-15 · [original](https://arxiv.org/abs/2604.14004) · Kangsan Kim, Minki Kang, Taeil Kim, Yanlai Yang, Mengye Ren, Sung Ju Hwang — **KAIST**, **New York University**, **DeepAuto.ai**
**Difficulty** L3 · **Verdict** CORE
- **Project page**: https://memorytransfer.github.io/

## Abstract
Memory-based self-evolution has emerged as a promising paradigm for coding agents, but existing approaches exploit memory only within a homogeneous task domain, failing to leverage the shared infrastructure foundations — runtime environment, programming language, etc. — common to diverse real-world coding problems. To address this limitation, we propose **Memory Transfer Learning (MTL)**, which leverages a unified memory pool across heterogeneous domains. Evaluating 4 memory representations (from concrete traces to abstract insights) across 6 coding benchmarks, cross-domain memory achieved an average 3.7% performance improvement. The key finding is that meta-knowledge such as validation routines transfers more effectively than domain-specific implementations, and that the abstraction level determines transferability — high-level insights generalize well, whereas low-level traces induce negative transfer due to excessive specificity. We also show that the transfer effect scales with memory-pool size and that memory transfer is possible even across different models.

## Progression
- **next** [From Context to Skills: Can Language Models Learn from Context Skillfully?](260430_Ctx2Skill_From_Context_to_Skills_Self_Evolving_Skill_Discovery.md) · 260430
- **next** [Learning When to Remember: Risk-Sensitive Contextual Bandits for Abstention-Aware Memory Retrieval in LLM-Based Coding Agents](260430_Learning_When_to_Remember_Risk_Sensitive_Bandits_Memory_Coding_Agents.md) · 260430
- **see also** [Training Composer for longer horizons](260317_blog_cursor_self_summarization.md) · 260317
