# Towards Scalable Customization and Deployment of Multi-Agent Systems for Enterprise Applications

**Source** arXiv preprint · 2026-06-16 · [original](https://arxiv.org/abs/2606.18502) · Paresh Dashore, Shreyas Kulkarni, Uttam Gurram, Nadia Bathaee, Kartik Balasubramaniam, Genta Indra Winata, Sambit Sahu, Shi-Xiong Zhang — **AI Foundations, Capital One** (Paresh Dashore corresponding; first three are co-first authors)
**Difficulty** L3 · **Verdict** KEEP

## Abstract
LLM-based multi-agent systems show strong performance on complex reasoning and task execution, giving them broad enterprise applicability, but **production deployment remains hard because of (a) the demand for domain-specific customization and (b) the high latency and inference cost of agentic workflows**. This paper proposes a unified framework that binds two stages into one. The first stage, **Agentic Model Customization**, combines continual pretraining + supervised fine-tuning + preference optimization to fit a compact model to a specific domain while retaining its agentic capability. The second stage, **Inference Optimization**, integrates speculative decoding and FP8 quantization (with targeted calibration) to enable cost-efficient serving while minimizing quality loss. Across enterprise workloads, it achieves rapid domain adaptation and, while maintaining performance, demonstrates a **4.48x throughput speedup** and improved robustness in long-tail scenarios.

⚠️ **The 4.48× is measured against the 70B *teacher*, not against the customized model.** Table 1 makes the decomposition explicit: the customized 10B student in BF16 is already **2.33×** faster than Llama 3 70B purely by being smaller; FP8 alone takes it to 2.50×; adding EAGLE speculative decoding reaches 4.48×. **The inference-optimization stage itself contributes 1.92×** ("runs 1.92× faster than π_BF16 and 4.48× faster than π_T"). The record attributed the whole 4.48× to Stage 2.

**This is a production system, not a study**: the paper describes "our deployed, production-ready Multi-Agent System" in the **automotive retail domain**, and the MAS itself is a six-role pipeline — **Understander → Planner → Evaluator → (Safe? yes/no, replan) → Executor → Explainer**.

## Progression
