# Train a Reasoning-Capable LLM in One Weekend with NVIDIA NeMo

**Source** NVIDIA Developer Blog · 2025-07-23 · [original](https://developer.nvidia.com/blog/train-a-reasoning-capable-llm-in-one-weekend-with-nvidia-nemo/)
**Difficulty** L2 · **Verdict** CORE

## Summary
- An empirical answer to "can an agent builder even afford post-training?" — train a reasoning-capable small LLM within 48 hours on a single **H100 80GB**.
- A three-stage recipe: curate the 32M-sample dataset down to ~1.7M, LoRA fine-tune Llama 3.1 8B Instruct, then evaluate and deploy.
- Consistent reasoning behaviour emerges after roughly **13 hours**, at 100K–130K samples stepped through.

## Progression
- **peer** [Mastering Agentic Techniques: AI Agent Reinforcement Learning](260701_Blog_Mastering_Agentic_Techniques_Ai_Agent_Reinforcement_Learning.md) · 260701
