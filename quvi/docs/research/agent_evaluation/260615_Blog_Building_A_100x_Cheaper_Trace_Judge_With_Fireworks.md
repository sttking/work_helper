# Building a 100x Cheaper Trace Judge with Fireworks

**Source** LangChain · 2026-06-15 · [original](https://www.langchain.com/blog/building-a-100x-cheaper-trace-judge-with-fireworks) · LangChain Labs (in partnership with Fireworks)
**Difficulty** L3 · **Verdict** KEEP

## Summary

- LangChain and Fireworks distilled a small open model into *the judge itself* with SFT+LoRA, rather than prompt-tuning a frontier judge or training a cheap model to predict its scores.
- What it learns is "perceived error" — whether the user behaved as though the assistant got it wrong — a gold-free signal, so silent regression is catchable where no answer set exists.
- Trained on one production domain only, it beat both frontier judges on a held-out second domain at 10–100x lower cost, though in-domain the frontier judge still leads.

## Progression
The lineage of making an LLM-judge *cheap* splits into two branches. [「RPRA: Predicting an LLM-Judge for Efficient but Performant Inference」](260414_RPRA_Predicting_LLM_Judge_Efficient_Inference.md) was the path of a small model **predicting the judge's score** to skip (escalation) expensive judge calls. [「1.7B > 235B: Training a David to Outperform a Goliath with Reinforcement Learning」](../model_training/260417_blog_snowflake_1_7B_outperform_235B_RLAIF_GRPO.md) **trained a small judge model with RLAIF/GRPO** to outperform a giant model. This post is a third move distinct from both — not score prediction (RPRA), and instead of RL it **runs SFT+LoRA on production-trace labels to distill a small open model into the judge itself**. It does what Snowflake did with RL via *production-grounded SFT*, more simply — and it differs in that the evaluation target is not single-shot output quality but the **perceived error of the entire multi-turn agent trace**.

- **rival** [RPRA: Predicting an LLM-Judge for Efficient but Performant Inference](260414_RPRA_Predicting_LLM_Judge_Efficient_Inference.md) · 260414 — Predicting judge scores / escalation vs distilling the judge itself
- **peer** [1.7B > 235B: Training a David to Outperform a Goliath with Reinforcement Learning](../model_training/260417_blog_snowflake_1_7B_outperform_235B_RLAIF_GRPO.md) · 260417
- **see also** [Catching One in Five: LLM-as-Judge Blind Spots in Production Multi-Turn Transaction Agents](260609_Paper_Catching_One_In_Five_LLM_As_Judge_Blind_Spots_Production_Multi_Turn_Transaction_Agents.md) · 260609
