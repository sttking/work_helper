# Extending Context Window of Large Language Models via Positional Interpolation

**Source** arXiv · 2023-06-27 · [original](https://arxiv.org/abs/2306.15595) · Shouyuan Chen, Sherman Wong, Liangjian Chen, Yuandong Tian (Meta AI)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper proposes **Position Interpolation (PI)**, a technique that **extends the context window of a pretrained LLM (e.g., LLaMA) based on [RoPE (Rotary Position Embedding) (210420)](../foundations/210420_RoFormer_Enhanced_Transformer_Rotary_Position_Embedding.md) up to 32,768 tokens with minimal fine-tuning (within 1,000 steps)**. Existing approaches fail because extrapolating to positions never seen during training collapses the attention mechanism; PI does the opposite, using an **interpolation** scheme that **linearly downscales** the input position indices so they map back into the originally trained range. Theoretically the error bound of interpolation is about **600× or more smaller** than that of extrapolation, and experimentally it converges very fast and stays stable. A key advantage is that **the model architecture is unchanged**, so existing optimization techniques and serving infrastructure can be reused as-is. LLMA (202304) had demonstrated the practical value of in-context reference information through lossless inference acceleration exploiting the text overlap between reference document and output, but the limitation of the pretrained context-window size itself remained unsolved; this paper overcomes that fundamental constraint.

## Progression
- **prev** [Neural Tangent Kernel: Convergence and Generalization in Neural Networks](../foundations/180620_Neural_Tangent_Kernel.md) · 180620
- **prev** [RoFormer: Enhanced Transformer with Rotary Position Embedding](../foundations/210420_RoFormer_Enhanced_Transformer_Rotary_Position_Embedding.md) · 210420
- **next** [LongAgent: Scaling Language Models to 128k Context through Multi-Agent Collaboration](240218_LongAgent_Scaling_Language_Models_128k_Context_Multi_Agent_Collaboration.md) · 240218 — LongAgent scales effective context by replicating short-context agents instead of extending the window
- **next** [Chain of Agents: Large Language Models Collaborating on Long-Context Tasks](240604_Chain_Of_Agents_LLMs_Collaborating_On_Long_Context_Tasks.md) · 240604 — CoA is inference-time orchestration, no context-extension training, model-agnostic
- **next** [Context Rot: How Increasing Input Tokens Impacts LLM Performance](250714_context_rot.md) · 250714 — LLM-1 capacity->utilization: window extension assumes uniform usability; Context Rot falsifies it (diff-table row)
- **see also** [Lost in the Middle: How Language Models Use Long Contexts](230706_lost_in_the_middle.md) · 230706 · [Ring Attention with Blockwise Transformers for Near-Infinite Context](231003_Ring_Attention_Blockwise_Transformers_Near_Infinite_Context.md) · 231003
