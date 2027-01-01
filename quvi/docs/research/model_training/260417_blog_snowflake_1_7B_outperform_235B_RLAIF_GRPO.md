# 1.7B > 235B: Training a David to Outperform a Goliath with Reinforcement Learning

**Source** Snowflake AI Research · 2026-04-17 · [original](https://www.snowflake.com/en/engineering-blog/reinforcement-learning-ai-feedback-small-models/) · Thong Nguyen (Snowflake AI Research)
**Difficulty** L3 · **Verdict** CORE

## Summary

- Snowflake post-trained a 1.7B model with RLAIF (GRPO) to match or surpass a 235B baseline on clinical SOAP note generation — a 140x size difference on a well-defined structured task.
- The reward is the design: a deterministic JSON-format gate that short-circuits on failure, plus a frozen 8B judge scoring content only when the format passes.
- Read it as an existence proof of the recipe, not the quality claim — the authors themselves decline to treat their judge's scores as ground truth.

## Progression
This post sits on the **agent builders' post-training cost curve** progression of the model_training collection. If [AutoAdapt: Automated domain adaptation (260422)](260422_blog_autoadapt_automated_domain_adaptation_microsoft.md) is the high-level view of domain-specialization automation, this piece shows a concrete production recipe of **GRPO + RLAIF + judge-as-reward + explicit format reward** and the end-to-end down to 1-GPU serving. Together with 「TRN-R1-Zero: Text-rich Network Reasoning via LLMs with Reinforcement Learning Only (260421)」, it forms the viability line of "agent-builder-scale RL".

- **next** [AutoAdapt: Automated Domain Adaptation for Large Language Models](260422_blog_autoadapt_automated_domain_adaptation_microsoft.md) · 260422
- **peer** [Building a 100x Cheaper Trace Judge with Fireworks](../agent_evaluation/260615_Blog_Building_A_100x_Cheaper_Trace_Judge_With_Fireworks.md) · 260615 · [Reinforcement Learning for LLM-based Event Forecasting](260614_Paper_Reinforcement_Learning_For_LLM_Based_Event_Forecasting.md) · 260614 · [Building a Snowflake-Native SQL Autocomplete Model](260806_Blog_Building_A_Snowflake_Native_SQL_Autocomplete_Model.md) · 260806
