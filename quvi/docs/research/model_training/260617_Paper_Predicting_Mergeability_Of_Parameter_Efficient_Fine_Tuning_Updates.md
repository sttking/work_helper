# Predicting Mergeability of Parameter-Efficient Fine-Tuning Updates

**Source** arXiv preprint · 2026-06-17 · [original](https://arxiv.org/abs/2606.19549) · Lin Tang, Wei Zhang, Jing Li, Hongyu Chen (**Sichuan University**, Chengdu); Ming Zhao, Yuxuan Wang (**University of Electronic Science and Technology of China**, Chengdu)
**Difficulty** L2 · **Verdict** CORE

## Abstract

LoRA has made it cheap to train many domain·task-specific adapters, but whether two adapters are *mergeable* is usually known only *after* both have been fully trained and evaluated — and this late feedback is expensive. This is because adapters that are strong individually can still cause destructive interference once their updates are combined. This paper asks whether this outcome *can be predicted before training*. It formalizes mergeability as **how well an adapter preserves its own single-task utility after merging**, and shows that this can be forecast from signals measured in the first few % of training — chiefly the alignment of low-rank updates and gradients across tasks, and how much they disturb the shared representation. It bundles these signals into a lightweight predictor called **MergeProbe** to estimate pairwise·set-level retention, and converts that estimate into one concrete decision among *merge directly / reweight / prune / route*. On the MERGE-PEFT benchmark spanning 5 domains (math·code·science·instruction following·safety), it achieved the best average·worst-case retention versus interference-aware merge baselines while incurring far less deployment overhead than full task routing.

⚠️ **Every reported number comes from a simulator, and the paper says so.** "Reported numbers come from our **controlled adapter-bank simulator and pilot runs** (Appendix B); they **illustrate the expected ordering and are not yet large-scale production results**." Table 1's caption repeats it. So the retention figures below are the *expected ordering* of methods under the authors' model of interference, not measured outcomes of real merges. The framing contribution — mergeability as an anticipatory measurement problem — stands on its own; the empirical ranking does not yet.

**The "first few percent" is concretely ρ = 10%** of each new adapter's training (useful from **5%**, saturating around **10–15%**).

## Progression
- **peer** [Compress then Merge: From Multiple LoRAs into One Low-Rank Adapter](260602_Compress_Then_Merge_From_Multiple_LoRAs_Into_One_Low_Rank_Adapter.md) · 260602 · [Enough is as good as a feast: A Comprehensive Analysis of How Reinforcement Learning Mitigates Task Conflicts in LLMs](260724_Paper_Enough_Is_As_Good_As_A_Feast_How_Reinforcement_Learning_Mitigates_Task_Conflicts_In_LLMs.md) · 260724
