# LLM Performance Predictors: Learning When to Escalate in Hybrid Human-AI Moderation Systems

**Source** AAMAS 2026 · 2026-01-11 · [original](https://arxiv.org/abs/2601.07006) · Or Bachar, Or Levi, Sardhendu Mishra, Adi Levi, Manpreet Singh Minhas, Justin Miller, Omer Ben-Porat, Eilon Sheetrit, Jonathan Morra (Zefr; Reichman University; Technion)
**Difficulty** L2 · **Verdict** KEEP

## Abstract

When integrating an LLM into a human-in-the-loop content moderation system, the central challenge is deciding when the LLM output can be trusted and when it must be escalated to human review. This paper proposes a **cost-aware selective classification** framework that learns a meta-model called the **LLM Performance Predictor (LPP)** from LLM outputs (log-probability, entropy, a novel uncertainty attribution indicator), escalating high-risk cases to human review while automating the rest. It experiments on multimodal·multilingual moderation tasks across recent LLMs — including off-the-shelf models such as Gemini and GPT and open-source models such as Llama and Qwen — and shows a meaningful improvement in the accuracy-cost trade-off over existing uncertainty estimators. The LPP also strengthens explainability by providing new insight into failure conditions (e.g., ambiguous content vs. insufficient policy).

## Progression
- **see also** [Multi-round, Chain-of-thought Post-editing for Unfaithful Summaries](250120_Paper_Multi_Round_Chain_Of_Thought_Post_Editing_For_Unfaithful_Summaries.md) · 250120 · [MiniCheck: Efficient Fact-Checking of LLMs on Grounding Documents](240416_Paper_MiniCheck_Efficient_Fact_Checking_LLMs_On_Grounding_Documents.md) · 240416
