# "It's Hard to Eval" Is a Product Smell

**Source** Hamel Husain · 2026-06-29 · [original](https://hamel.dev/blog/posts/eval-smell/) · Hamel Husain
**Difficulty** L2 · **Verdict** KEEP

## Summary

- Hamel Husain reframes "our AI product is hard to eval" as a product smell pointing at product design, not eval machinery: artifacts hard for you to verify are hard for users too.
- The fix is to design outputs to be verifiable the way a domain expert validates work — provenance, progressive disclosure, small accept/edit/reject units — not to bolt on a metric.
- When verification is native, eval signal comes free; grounded in three redesigns and a four-question checklist, this is a reframing rather than a new method or dataset.

## Progression
This post is the same-author refinement of [「A Field Guide to Rapidly Improving AI Products」](250324_blog_hamel_field_guide_rapidly_improving_ai_products.md), where Hamel argued that product design should be shaped around the eval feedback loop so that annotation becomes cheap and the improvement loop stays fast. "It's Hard to Eval Is a Product Smell" sharpens that thesis into a diagnostic metaphor: eval *difficulty* is not an inherent property of the task but a **design flaw** — build the product for verification and the eval problem shrinks. Its contribution is upstream of the broader eval-methodology cluster: it argues that the *product surface* is where verifiability (and therefore eval signal) is won or lost, before any scorer or tool is chosen. The delta is a metaphor/refinement, not new data or method.

- **prev** [A Field Guide to Rapidly Improving AI Products](250324_blog_hamel_field_guide_rapidly_improving_ai_products.md) · 250324 — Same-author refinement: sharpens the design-for-the-eval-loop thesis into the product-smell metaphor
- **peer** [Agent Observability Powers Agent Evaluation](260222_Agent_Observability_Powers_Evaluation.md) · 260222
