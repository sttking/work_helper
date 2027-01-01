# InfoSFT: Learn More and Forget Less with Information-Aware Token Weighting

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.14967) · Mahdi Sabbaghi (UPenn), George Pappas (UPenn), Adel Javanmard (University of Southern California), Hamed Hassani (UPenn)
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/Helloworld10011/InfoSFT

## Abstract
Standard supervised fine-tuning (SFT) trains every token with equal weight, overfitting low-likelihood data and damaging prior capability.
**Whereas [Mechanistic Investigation of SFT(260512)](260512_Paper_Mechanistic_Investigation_Supervised_Fine_Tuning.md) stopped at *diagnosing* SFT's representation deformation with an SAE, this paper presents the prescription — information-aware token weighting (InfoSFT) that concentrates the signal on maximally informative, medium-confidence tokens — and with a one-line modification to the standard loss, improves generalization over vanilla SFT and the likelihood-weighted DFT baseline on math and code while better preserving prior capability (on CoT it needs a two-stage SFT→InfoSFT schedule).**
Existing mitigations (likelihood weighting — concretely **DFT**, which weights each token by its own likelihood) have the side effect of suppressing even novel behavior the model has not yet learned; the paper measures this as DFT's entropy collapsing to near-zero (mode collapse, Fig. 2). This paper proposes **InfoSFT**. It applies *principled token weighting* to the SFT objective to concentrate the learning signal on maximally informative, medium-confidence tokens — where "informative" is defined by a **logit gap to an assumed expert probability p̄**, not by the predictive entropy. Only a *one-line modification* to the standard token-wise loss is needed, and on math and code it improves generalization over vanilla SFT and over DFT while better preserving prior capability. **On CoT it does not** — on tasks demanding an entirely new output format InfoSFT alone underperforms vanilla SFT, and the paper falls back to a two-stage recipe (SFT epoch 1 → InfoSFT epoch 2).

## Progression
- **prev** [RFT, DPO, SFT: Fine-tuning with OpenAI](250623_blog_rft_dpo_sft_finetuning_with_openai.md) · 250623
- **prev** [A Mechanistic Investigation of Supervised Fine Tuning](260512_Paper_Mechanistic_Investigation_Supervised_Fine_Tuning.md) · 260512
