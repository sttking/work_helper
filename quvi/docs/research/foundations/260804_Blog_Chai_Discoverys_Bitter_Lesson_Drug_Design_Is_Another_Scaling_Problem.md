# Chai Discovery's Bitter Lesson: Drug Design Is Another Scaling Problem

**Source** Sequoia Capital (Chai Discovery) · 2026-08-04 · [original](https://www.youtube.com/watch?v=wv53mDmY-k0) · Sequoia Capital (guests: Josh and Matt, co-founders of Chai Discovery)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: auto-transcript only; several proper nouns are garbled in it (the company name is transcribed as "Character" in places, one pharma partner's name is indistinct), so names below are limited to what is unambiguous.

## Summary
- Antibody design turned out to be a scaling problem rather than a biology problem, and the founders run the Bitter Lesson as a live engineering constraint rather than a retrospective.
- The discipline is refusing "module 24": Chai-1's 23 submodules made scaling directions unfindable, so every special case is gated on incremental-or-compounding, not on the target it unlocks.
- Biology is claimed to verify better than code — binding and manufacturability are objective, just slow — but a ±5% wet-lab noise floor means only step changes count as progress.

## Progression
This is the clearest recent case of [The Bitter Lesson](190313_blog_the_bitter_lesson_rich_sutton.md) being adopted as an explicit *engineering constraint* rather than a retrospective observation, and it extends the collection's scaling line into a non-language modality. [The Scaling Hypothesis](200528_blog_the_scaling_hypothesis_gwern.md) argued that capability follows scale rather than architecture; [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) made that measurable for text; [Highly accurate protein structure prediction with AlphaFold](210715_Highly_Accurate_Protein_Structure_Prediction_With_AlphaFold.md) delivered the domain's step change but by way of a heavily engineered, biology-specific architecture; and [How to Build the Future: Demis Hassabis](260429_Blog_How_To_Build_The_Future_Demis_Hassabis.md) set out the protein → drug-discovery → virtual-cell roadmap from the incumbent lab's side, with Isomorphic Labs taking the full-stack path. What Chai adds is the inversion of AlphaFold's method: **simplicity is a precondition for finding scaling laws at all**, so submodule count is treated as a liability to be paid down rather than a place to encode biology. 「On Engineering AI Systems that Endure The Bitter Lesson」 made the same argument for agent scaffolds — build the thin layer that survives the next model — and this interview is its wet-lab counterpart, with the added twist that Chai also takes the *opposite* business bet from Isomorphic: sell the design engine to pharma rather than own the pipeline, on the explicit grounds that partnering is what stops you fooling yourself.

- **prev** [The Bitter Lesson](190313_blog_the_bitter_lesson_rich_sutton.md) · 190313 — adopts the bitter lesson as an explicit engineering constraint (submodule count as debt) in a non-language domain
- **prev** [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) · 200123 — made the scaling relationship measurable for text; Chai applies the same discipline in a non-language modality
- **rival** [Highly accurate protein structure prediction with AlphaFold](210715_Highly_Accurate_Protein_Structure_Prediction_With_AlphaFold.md) · 210715 — inverts AlphaFold's heavily engineered domain-specific architecture: simplicity as the precondition for scaling laws
- **peer** [How to Build the Future: Demis Hassabis](260429_Blog_How_To_Build_The_Future_Demis_Hassabis.md) · 260429
- **see also** [Evals Are Broken, Use Them Anyway](../agent_evaluation/260606_Blog_Evals_Are_Broken_Use_Them_Anyway_Cline.md) · 260606
- **theoretical_motivation** [The Scaling Hypothesis](200528_blog_the_scaling_hypothesis_gwern.md) · 200528
