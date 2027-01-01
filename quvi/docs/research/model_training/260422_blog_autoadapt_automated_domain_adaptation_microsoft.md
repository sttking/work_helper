# AutoAdapt: Automated Domain Adaptation for Large Language Models

**Source** Microsoft Research · 2026-04-22 · [original](https://www.microsoft.com/en-us/research/blog/autoadapt-automated-domain-adaptation-for-large-language-models/) · Sidharth Sinha, Anson Bastos, Xuchao Zhang, Akshay Nambi, Rujia Wang, Chetan Bansal (Microsoft Research)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Adapting an LLM to a high-stakes domain is slow, manual and hard to reproduce, so AutoAdapt automates the pipeline choice itself rather than the training step alone.
- Three parts do it: an Adaptation Configuration Graph structures the pipeline space, an agentic planner proposes and iterates strategies, and AutoRefine tunes hyperparameters within budget.
- It selects among RAG, SFT, LoRA and alignment under latency, hardware, privacy and cost constraints, adding ~30 minutes and ~$4 for consistent gains across five task families.

## Progression
This post sits on the post-training accessibility progression. It directly answers the model training category's core question — "from an agent builder's perspective, is the cost of post-training genuinely getting lighter?" Where 「Easy Samples Are All You Need: Self-Evolving LLMs via Data-Efficient Reinforcement Learning (260419)」 offered an efficiency gain on the data axis, this piece offers an **operations-side efficiency gain** that lowers adaptation cost to the 30-min/$4 level through **automation of pipeline selection and hyperparameter tuning**. What sets it apart is that, unlike conventional AutoML, the agentic planner uses an LLM-driven iterative structure of "consult best practices → propose strategy → evaluate against user constraints → iterate".

- **prev** [1.7B > 235B: Training a David to Outperform a Goliath with Reinforcement Learning](260417_blog_snowflake_1_7B_outperform_235B_RLAIF_GRPO.md) · 260417
- **next** [Can LLM Agents Be Forward-Deployed Engineers? Requirement Discovery and Delivery for Enterprise Text-to-SQL](../nl2sql/261102_Paper_Can_LLM_Agents_Be_Forward_Deployed_Engineers_Requirement_Discovery_Delivery_Enterprise_Text_to_SQL.md) · 261102 — AutoAdapt has an agentic planner choose the adaptation pipeline under hardware and privacy constraints; here coding agents must first discover those constraints, and only 25% of delivery runs pass all acceptance criteria
