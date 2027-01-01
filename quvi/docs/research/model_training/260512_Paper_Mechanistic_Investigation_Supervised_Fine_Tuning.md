# A Mechanistic Investigation of Supervised Fine Tuning

**Source** arXiv preprint · 2026-05-12 · [original](https://arxiv.org/abs/2605.11426) · Ruhaan Chopra (**Independent Researcher**) — code, scripts and analysis files at `github.com/ruhzi/sae-investigation`
**Difficulty** L2 · **Verdict** CORE

## Abstract

An LLM's hidden-activation cosine similarity before vs. after SFT stays very high.
**Whereas 「Diversity Under SFT(260430)」 measured and mitigated SFT's diversity collapse at the behavior level, this paper goes one step inward to the representation level: by projecting activations with a pretrained SAE, it reveals the sparse latent divergence that cosine similarity hides, and identifies the task- and layer-specific semantic feature distributions that SFT deforms as well as the update profile unique to safety alignment.**
On the surface, SFT appears to barely touch the activation geometry. However, when both activation sets are projected with a **Sparse Autoencoder (SAE)** pretrained on the base model, the underlying sparse latents diverge significantly. This paper introduces a new investigative pipeline that uses the pretrained SAE as a high-resolution diagnostic to examine the mechanistic driver of representational divergence. As a result, it discovers task-specific and layer-specific semantic feature distributions that are systematically deformed during SFT, and identifies a layer-wise update profile unique to safety alignment.

**The concrete gap**: raw activation cosine stays **> 0.960** at every layer and task, while SAE latent cosine falls as low as **0.557** (MultiNLI, Layer 22). And the paper's blunt closing finding, absent from this record before: **"fine-tuning may not be fully surgical: we observe unrelated features consistently disrupted across diverse objectives."** Code features are the single largest disrupted cluster at Layer 22 in *both* GSM8K (25.0%) and MultiNLI (40.0%) — **neither task involves code**.

## Progression
- **prev** [Why Supervised Fine-Tuning Fails to Learn: A Systematic Study of Incomplete Learning in Large Language Models](260411_Why_SFT_Fails_To_Learn_Incomplete_Learning.md) · 260411
- **next** [InfoSFT: Learn More and Forget Less with Information-Aware Token Weighting](260514_Paper_InfoSFT_Learn_More_Forget_Less_Information_Aware_Token_Weighting.md) · 260514
- **peer** [A Close Look At World Model Recovery In Supervised Fine-Tuned LLM Planners](260602_A_Close_Look_At_World_Model_Recovery_In_Supervised_Fine_Tuned_LLM_Planners.md) · 260602 · [Towards Mechanistically Understanding Why Memorized Knowledge Fails to Generalize in Large Language Model Finetuning](260709_Paper_Towards_Mechanistically_Understanding_Why_Memorized_Knowledge_Fails_To_Generalize_In_Large_Language_Model_Finetuning.md) · 260709
