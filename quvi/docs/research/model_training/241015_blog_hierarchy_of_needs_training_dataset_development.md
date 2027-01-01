# The Hierarchy of Needs for Training Dataset Development — Chang She & Noah Shpak

**Source** AI Engineer · 2024-10-15 · [original](https://www.youtube.com/watch?v=i2vBaFzCEJw) · **Chang She** — CEO/co-founder of LanceDB, and **one of the co-authors of the pandas library**, with ~two decades in data tooling, big-data systems and recommender systems; **Noah Shpak** — leads the **AI data platform** at Character.AI ("one of the leading *personalized* AI platforms"), focused on **data research** and **research acceleration**. Character.AI both trains its own foundation models and runs a direct-to-consumer platform, so it optimizes against academic benchmarks *and* A/B tests for engagement. AI Engineer World's Fair
**Difficulty** L2 · **Verdict** CORE

## Summary
- Training-dataset work has a hierarchy: clean data first, evals as the compass, then dataset management, analytics and selection, with quality scoring, synthetic data and human labeling on top.
- Its upper half is language models improving language models, but the biggest single win is still reading the data by hand — the automation only encodes what manual inspection already found.
- AI data poses its own CAP problem — fast scan, fast random access and large binary blobs at once — which existing formats satisfy two of at best.

## Progression
**Cross-link to MT(paper)-4 · "context engineering still comes first".** The practical hierarchy of training-data construction (clean data → evaluations → synthetic data → human labeling) shows on what infrastructure the data-selection/generation techniques of MT(paper)-4 (synthetic-data efficiency: Self-Instruct → LESS → Magpie) are realized. The insight that "data quality > quantity" resonates with the "context engineering still comes first" message of [Is Fine-Tuning Still Valuable? (240327)](240327_Is_Fine_Tuning_Still_Valuable.md) and [10 Foot Guns in Fine-Tuning (250122)](250122_10_Foot_Guns_In_Fine_Tuning_And_Few_Shots.md).

- **prev** [LESS: Selecting Influential Data for Targeted Instruction Tuning](240206_LESS_Selecting_Influential_Data_For_Targeted_Instruction_Tuning.md) · 240206
- **prev** [Is Fine-Tuning Still Valuable?](240327_Is_Fine_Tuning_Still_Valuable.md) · 240327
- **next** [What's the deal with mid-training?](250102_What_Is_Mid_Training.md) · 250102
- **next** [10 Foot Guns in Fine-Tuning and Few-Shots](250122_10_Foot_Guns_In_Fine_Tuning_And_Few_Shots.md) · 250122
- **next** [Data and Environment Curation for Post-Training LLMs — Mahesh Sathiamoorthy, Bespoke Labs](260731_Blog_Data_And_Environment_Curation_For_Post_Training_LLMs_Mahesh_Sathiamoorthy.md) · 260731 — evaluations-beneath-synthesis ordering that makes an ablation-driven curation recipe possible
- **next** [Data Quality Is the Compute Multiplier — Ari Morcos, DatologyAI](260731_Blog_Data_Quality_Is_The_Compute_Multiplier_Ari_Morcos.md) · 260731 — the dataset-development hierarchy this four-C's pipeline instantiates at pre-training scale
- **peer** [Lessons From the Leaderboard: What 5,000+ Kagglers Taught Us About Improving AI Reasoning](260714_Blog_Lessons_From_The_Leaderboard_What_5000_Kagglers_Taught_Us_About_Improving_Ai_Reasoning.md) · 260714
