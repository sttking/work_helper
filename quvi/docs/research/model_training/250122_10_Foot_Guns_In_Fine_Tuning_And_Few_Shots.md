# 10 Foot Guns in Fine-Tuning and Few-Shots

**Source** Jason Liu · 2025-01-22 · [original](https://jxnl.co/writing/2025/01/22/10-foot-guns-in-fine-tuning-and-few-shots/) · Jason Liu (jxnl), with Cyrus and Amir of Zenbase
**Difficulty** L2 · **Verdict** CORE

## Summary
- Ten recurring ways fine-tuning and few-shot work goes wrong — offered as anecdotal field notes from consulting engagements, with no benchmark, dataset or measurement behind any item.
- The common root is that the experimental discipline traditional ML takes for granted went missing when software engineers took over AI work.
- Several of the ten argue against fine-tuning at all at small scale: at a few dozen examples prompt caching may win, and a smaller model may fine-tune better than a larger one.

## Progression
Where [「Is Fine-Tuning Still Valuable?」](240327_Is_Fine_Tuning_Still_Valuable.md) argued the *precondition* — that fine-tuning is worth doing only once an eval system exists, so the decision to adjust weights is gated on measurement — this piece takes that precondition as settled and moves to execution, cataloging the 10 concrete pitfalls that surface once a team is actually running fine-tuning and few-shot experiments. The advance is that it makes the eval prerequisite falsifiable rather than aspirational: pitfalls #1 (an LLM-as-Judge never validated against human preference) and #5 (98% accuracy read as learning rather than memorization) are the specific ways an eval system that nominally exists still fails, and #3·#6·#7 add the cost and experiment-management failure modes 「Is Fine-Tuning Still Valuable?」 left outside its scope.

- **prev** [Is Fine-Tuning Still Valuable?](240327_Is_Fine_Tuning_Still_Valuable.md) · 240327
- **prev** [The Hierarchy of Needs for Training Dataset Development](241015_blog_hierarchy_of_needs_training_dataset_development.md) · 241015
- **next** [LLM Evals: Everything You Need to Know](../agent_evaluation/260115_LLM_Evals_Everything_You_Need_To_Know.md) · 260115
- **next** [Fine-Tuning Embedding Models for Enterprise RAG](250306_Fine_Tuning_Embedding_Models_Enterprise_RAG.md) · 250306
- **next** [RFT, DPO, SFT: Fine-tuning with OpenAI](250623_blog_rft_dpo_sft_finetuning_with_openai.md) · 250623
- **next** [Stuffing Context is not Memory, Updating Weights is](251229_stuffing_context_not_memory_updating_weights.md) · 251229
