# Long-Document QA with Chain-of-Structured-Thought and Fine-Tuned SLMs

**Source** arXiv preprint · 2026-03-31 · [original](https://arxiv.org/abs/2603.29232) · Zhuowen Liang, Xiaotian Lin, Zhengxuan Zhang, Yuyu Luo, Haixun Wang, Nan Tang
**Difficulty** L3 · **Verdict** CORE

## Abstract
In LLM-based document analysis, direct reasoning over long, noisy documents is fragile and error-prone. LiteCoST is a 2-pillar framework that integrates dispersed evidence into structured outputs (tables, graphs, chunks) to achieve trustworthy and verifiable QA. Pillar 1 (Chain-of-Structured-Thought, CoST) uses schema-aware instruction to guide a strong LLM to generate a step-by-step CoST trace and structured output. Pillar 2 is SLM fine-tuning, performing two-stage training of SFT (structural alignment) + GRPO (a triple reward of answer/format quality + process consistency). With 3B/7B SLMs it achieves LLM-level quality while showing 2-4x lower latency than GPT-4o and DeepSeek-R1 (671B).
