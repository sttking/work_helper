# Beyond Reasoning: Reinforcement Learning Unlocks Parametric Knowledge in LLMs

**Source** arXiv preprint · 2026-05-08 · [original](https://arxiv.org/abs/2605.07153) · Wanli Yang, Hongyu Zang, Junwei Zhang, Wenjie Shi, Du Su, Jingang Wang, Xueqi Cheng, Fei Sun — State Key Laboratory of AI Safety, Institute of Computing Technology (CAS) · University of Chinese Academy of Sciences
**Difficulty** L3 · **Verdict** CORE

## Abstract

RL has succeeded at boosting LLM reasoning performance, but its ability to strengthen **direct retrieval of parametric knowledge** is unexplored. This paper builds a controlled setting with zero-shot, one-hop, closed-book QA without chain-of-thought, and uses fact-level train-test deduplication to separate the *recall-strengthening* effect from reasoning and memorization. Across 3 model families × 4 factual QA benchmarks, it achieves an **average ~27% relative gain**, surpassing both training- and inference-time baselines. Mechanism analysis shows that RL **does not acquire new facts** but redistributes the probability mass of prior knowledge, lifting correct answers from low-probability into dependable greedy generation. Data attribution: the hardest examples carry the most value — cases where the correct answer never appeared in 128 pre-RL samples (~18% of the training data) account for **about 83% of the gain**.

## Progression
- **next** [Large Language Models for Sequential Decision-Making: Improving In-Context Learning via Supervised Fine-Tuning](260509_LLMs_Sequential_Decision_Making_SFT_In_Context_Learning.md) · 260509
- **rival** [Thinking to recall: How reasoning unlocks parametric knowledge in LLMs](../foundations/260624_Blog_Thinking_To_Recall_How_Reasoning_Unlocks_Parametric_Knowledge_In_LLMs.md) · 260624 — The same 'unlocking latent parametric knowledge' — reasoning (inference time) vs RL (redistributing probability mass at training time)
- **peer** [Empty shelves or lost keys? Recall is the bottleneck for parametric factuality](../context_memory/260812_Blog_Empty_Shelves_Or_Lost_Keys_Recall_Is_The_Bottleneck_For_Parametric_Factuality.md) · 260812
