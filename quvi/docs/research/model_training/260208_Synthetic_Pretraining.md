# Synthetic Pretraining

**Source** Vintage Data · 2026-02-08 · [original](https://vintagedata.org/blog/posts/synthetic-pretraining) · Pierre-Carl Langlais (Vintage Data)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Synthetic data has moved from a late fix to the core of pretraining: "data design is not just a late adjustment but a fundamental axis of model development."
- The pipeline runs in three stages — Memorization, Logical Hardwiring, System Simulations — and synthesizing agent trajectories from real MCP servers is the current frontier.
- Generating it needs no frontier model: returns flatten past a 3B rephraser, and document sampling plus specialist distillation do the rest — though the author calls the recipe unsettled.

## Progression
Where [「What's the deal with mid-training?」](250102_What_Is_Mid_Training.md) introduced synthetic data as a core technique of mid-training and forecast that "mid-training will be absorbed into standard training," this piece elevates synthetic data itself to the core of pretraining, presents the three-stage Memory-Logic-Simulation pipeline, and shows that small generators suffice and that agent-trajectory synthesis is the frontier.

- **prev** [Is Fine-Tuning Still Valuable?](240327_Is_Fine_Tuning_Still_Valuable.md) · 240327
- **prev** [What's the deal with mid-training?](250102_What_Is_Mid_Training.md) · 250102
- **prev** [Stuffing Context is not Memory, Updating Weights is](251229_stuffing_context_not_memory_updating_weights.md) · 251229
- **prev** [Textbooks Are All You Need](../foundations/230620_Textbooks_Are_All_You_Need.md) · 230620
- **next** [Everything I Learned Training Frontier Small Models — Maxime Labonne, Liquid AI](260429_blog_lfm25_training_frontier_small_models_maxime_labonne.md) · 260429
- **peer** [Introducing TabFM: A zero-shot foundation model for tabular data](260630_Blog_Introducing_TabFM_Zero_Shot_Foundation_Model_Tabular_Data.md) · 260630 · [Training as we know it might end](../foundations/260208_Training_As_We_Know_It_Will_End.md) · 260208
- **see also** [Memory and Continual Learning: Engram's Dan Biderman and Jessy Lin](../context_memory/260624_Blog_Memory_And_Continual_Learning_Engram_Dan_Biderman_Jessy_Lin.md) · 260624
