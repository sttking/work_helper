# Unsupervised Identification and Removal of Spurious Correlations During Fine-Tuning

**Source** arXiv preprint · 2026-05-26 · [original](https://arxiv.org/abs/2605.27676) · Ciarán M. Gilligan-Lee (**Spotify** / **University College London**, corresponding), Joseph Egan (**UCL**, work done while at Spotify), Yuchen Zhu (**Spotify**), Michael O'Riordan (**Spotify**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Fine-tuning a pretrained LM on a curated dataset can create a spurious correlation between the fine-tuning task and **unintended latent factors** (misaligned persona, political bias, etc.).
**Whereas 「Guiding Post-Training Data Engineering with SAEs(260526)」 curated the data *before* training using internal-representation signals, this paper identifies unintended latent factors *after* training — from the LoRA weights themselves, without supervision — and removes them with GRASP (gradient projection), completely eliminating or reducing misalignment ~5x across three tasks (insecure code · harmful advice · political bias) while also raising task performance.** The authors prove that such factors are **identifiable from LoRA fine-tune weights without supervision**. They then propose **GRASP** (GRadient projection of Associated Spurious Patterns), which prevents the model from acquiring a new dependence on the identified latent factors while preserving pretrained content. Across three tasks (insecure code generation, harmful medical advice, and political bias in financial advice), one case completely eliminates misalignment, another reduces it ~5x, and political drift is reduced **by more than half**.

⚠️ **The claim is task *preservation*, not task improvement.** The abstract's phrasing is "beating all baselines in the trade-off between misalignment-reduction and **task-preservation**," and "improving financial task performance" applies to the **third domain only**. In Domain 1 GRASP's task score is 92.3 against the naive fine-tune's 93.9 (a slight *decrease*, retaining "98% of the naive fine-tune's task signal"); in Domain 2 adherence is **2.28, identical to naive's 2.28** — flat, and *below* the CAFT-time baseline's 2.85.

**The paper's central conceptual move, which the record omitted**: existing methods (activation steering) "remove identified factors from residual-stream activations," but "**we argue that the goal should be to remove the *spurious correlation*, not the latent factor itself, as the pretrained model may rely on it for genuine task signal**." GRASP therefore "prevents the model from acquiring **new** reliance on the identified latent factor **while preserving any pretrained content along it**." That asymmetry — block new dependence, keep old — is the whole design.

## Progression
- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617 — Diagnoses LoRA deltas as spurious
