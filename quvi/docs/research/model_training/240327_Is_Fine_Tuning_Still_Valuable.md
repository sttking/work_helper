# Is Fine-Tuning Still Valuable?

**Source** Hamel Husain · 2024-03-27 · [original](https://hamel.dev/blog/posts/fine_tuning_valuable.html) · Hamel Husain
**Difficulty** L2 · **Verdict** CORE

## Summary
- Fine-tuning skepticism is a vantage-point artifact: the loudest skeptics build developer tools, foundation models, or unscoped assistants — three settings that all lack a bounded domain.
- A separate second leg: "it's impossible to fine-tune effectively without an eval system", so many reported fine-tuning failures are really evaluation failures.
- The split is about volatility — fine-tuning owns syntax, style and rules, RAG owns context and up-to-date facts; Honeycomb and ReChat are the existence proofs, both without numbers.

## Progression
This piece is the chronological starting point of the model_training category, clearly defining the value and limits of fine-tuning. Later, [mid-training(250102)](250102_What_Is_Mid_Training.md) and [synthetic pretraining(260208)](260208_Synthetic_Pretraining.md) further subdivide the training pipeline, and the paradigm expands to synthetic-data-based training.

- **next** [LLM Evals: Everything You Need to Know](../agent_evaluation/260115_LLM_Evals_Everything_You_Need_To_Know.md) · 260115
- **next** [The Hierarchy of Needs for Training Dataset Development](241015_blog_hierarchy_of_needs_training_dataset_development.md) · 241015
- **next** [What's the deal with mid-training?](250102_What_Is_Mid_Training.md) · 250102
- **next** [10 Foot Guns in Fine-Tuning and Few-Shots](250122_10_Foot_Guns_In_Fine_Tuning_And_Few_Shots.md) · 250122
- **next** [Fine-Tuning Embedding Models for Enterprise RAG](250306_Fine_Tuning_Embedding_Models_Enterprise_RAG.md) · 250306
- **next** [RFT, DPO, SFT: Fine-tuning with OpenAI](250623_blog_rft_dpo_sft_finetuning_with_openai.md) · 250623
- **next** [Stuffing Context is not Memory, Updating Weights is](251229_stuffing_context_not_memory_updating_weights.md) · 251229
- **next** [Synthetic Pretraining](260208_Synthetic_Pretraining.md) · 260208
- **rival** [Your Fine-Tuned Model Is Tech Debt: A 50x ROI House of Cards](260820_Blog_Your_Fine_Tuned_Model_Is_Tech_Debt_A_50x_ROI_House_Of_Cards.md) · 260820 — the counter-case on that argument's strongest ground: a bounded domain with a real eval pipeline — the setting it says skeptics lack — that worked, made money, and still became tech debt
