# A Field Guide to Rapidly Improving AI Products

**Source** Hamel Husain (Parlance Labs) · 2025-03-24 · [original](https://hamel.dev/blog/posts/field-guide/index.html) · Hamel Husain (Parlance Labs)
**Difficulty** L2 · **Verdict** CORE

## Summary

- AI-product improvement is governed by measurement infrastructure and fast iteration rather than fancier architecture — the lesson from helping 30+ companies ship AI products.
- The engine is an error-analysis sprint over real traces: free-text notes first, LLM-clustered taxonomy after — at NurtureBoss three root causes explained 60%+ of failures.
- Sustaining it takes a custom annotation tool plus binary pass/fail judging with critiques, held to 90%+ judge-human alignment and rechecked as criteria drift.

## Progression
The **origin of Progression AA-Eval-Methodology**: the collection's earliest statement that AI-product improvement is governed by *error analysis over real traces* rather than by architecture, and the source of the vocabulary the whole line later runs on — error-analysis sprint, binary judgment + critique, judge–human alignment, criteria drift, capability funnel. Nothing here is measured against a baseline; everything that tests it comes later.

 [「Better Experiments with LLM Evals — A Funnel, Not a Fork」](260518_blog_spotify_llm_evals_funnel_not_fork.md) (260518) adds the outer loop this post lacks: "evals verify, experiments validate," calibrating the judge against *online* A/B outcomes rather than human labels alone. The same author's [「"It's Hard to Eval" Is a Product Smell」](260629_Blog_Its_Hard_To_Eval_Is_A_Product_Smell.md) (260629) refines the thesis into a design claim — build the verification surface so that verifying and collecting eval signal are one act. And [「Do Automated Evals Work?」](260711_Blog_Do_Automated_Evals_Work.md) (260711) finally *measures* this post's central premise, scoring automated eval agents against a human-labeled failure taxonomy on this very NurtureBoss corpus: applying criteria is ~80% automatable, originating them is not. Separately, the same author's [「Stop Saying RAG Is Dead」](../context_memory/250712_Stop_Saying_RAG_Is_Dead.md) (250712) is a same-author sibling on the retrieval axis rather than a member of this eval line.

- **next** ["It's Hard to Eval" Is a Product Smell](260629_Blog_Its_Hard_To_Eval_Is_A_Product_Smell.md) · 260629 — Same-author refinement: sharpens the design-for-the-eval-loop thesis into the product-smell metaphor
- **next** [Better Experiments with LLM Evals — A funnel, not a fork](260518_blog_spotify_llm_evals_funnel_not_fork.md) · 260518 — AA-Eval-Methodology: direction correction (260518 LATER; catalog had it as predecessor). Adds the online-outcome calibration loop the Field Guide lacks
- **next** [Do Automated Evals Work?](260711_Blog_Do_Automated_Evals_Work.md) · 260711 — same NurtureBoss dataset + criteria-drift concept; this measures the human error-analysis baseline that post merely assumed
- **next** [Picking the right model](260521_Blog_Picking_The_Right_Model.md) · 260521 — error analysis over real traces — reappears here as feeding production failures back into the eval set
- **see also** [Stop Saying RAG Is Dead](../context_memory/250712_Stop_Saying_RAG_Is_Dead.md) · 250712 · [Your Fine-Tuned Model Is Tech Debt: A 50x ROI House of Cards](../model_training/260820_Blog_Your_Fine_Tuned_Model_Is_Tech_Debt_A_50x_ROI_House_Of_Cards.md) · 260820
