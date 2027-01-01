# Reinforcement Learning for LLM-based Event Forecasting

**Source** arXiv preprint · 2026-06-14 · [original](https://arxiv.org/abs/2606.15917) · Amit Arnold Levy — no institutional affiliation stated; the document presents as an **Advanced Computer Science master's thesis dated 13 October 2025**
**Difficulty** L2 · **Verdict** KEEP

## Abstract
This paper fine-tunes language models in the 1.5B–14B parameter range with **Group Relative Policy Optimization (GRPO)**, a resource-efficient reinforcement learning technique, to learn the **event forecasting** (probability prediction of future events) task. Through a Wikipedia revision or news summary tool, the model accesses current information beyond its own training knowledge cutoff to predict real-world events that were unknown at training time. The authors analyze the scaling properties of forecasting and classify judgmental forecasting into a **verifiable / unverifiable taxonomy**, explicitly addressing the inherent uncertainty unique to predicting the future. The key result is that a **1.5B model (Qwen 2.5) trained with GRPO outperforms Claude Sonnet 3.5** on the same dataset, measured by cross-entropy against the market-agreed probability.

## Progression
- **peer** [1.7B > 235B: Training a David to Outperform a Goliath with Reinforcement Learning](260417_blog_snowflake_1_7B_outperform_235B_RLAIF_GRPO.md) · 260417 · [It Takes Two: Your GRPO Is Secretly DPO](251001_It_Takes_Two_GRPO_Is_Secretly_DPO.md) · 251001 · [Arctic-Text2SQL-R2: What It Takes to Beat Frontier Models on Enterprise SQL](../nl2sql/260527_Blog_Arctic_Text2SQL_R2_Beat_Frontier_Models_Enterprise_SQL.md) · 260527
- **see also** [Supervised Fine-Tuning versus Reinforcement Learning: A Study of Post-Training Methods for Large Language Models](260314_SFT_Vs_RL_Study_Post_Training_Methods.md) · 260314
