# Do Automated Evals Work?

**Source** Parlance Labs · 2026-07-11 · [original](https://parlance-labs.com/blog/posts/auto-evals/index.html) · Antaripa Saha, Hamel Husain (Parlance Labs) (the shorter `auto-evals.html` is a JS redirect stub — fetchers that don't execute JS get an empty "Redirect" page)
**Difficulty** L3 · **Verdict** KEEP

## Summary

- The first quantitative head-to-head of automated error analysis: six systems run blind on 100 production traces against a domain expert's 39 labeled failures.
- Dedicated eval platforms and generic coding agents landed in the same narrow band, so what a platform actually buys is workflow infrastructure, not better error-finding.
- The answer is a qualified no, because all six shared one blind spot — failures whose evidence is not in the transcript at all — which is why humans must still originate the criteria.

## Progression
The fifth installment of the same-author error-analysis line, and the one that finally makes it *measurable*. [「A Field Guide to Rapidly Improving AI Products」](250324_blog_hamel_field_guide_rapidly_improving_ai_products.md) built the playbook on **this same Nurture Boss case** — the error-analysis sprint, the finding that three root causes cover 60% of failures, the custom annotation tool, binary-judge calibration, and the naming of *criteria drift* — but the human doing the analysis was a premise, never a measured baseline. [「The Revenge of the Data Scientist」](260326_blog_hamel_revenge_of_data_scientist.md) argued the playbook's thesis as a *labor* claim — that examining traces is the highest-ROI activity and **over-automation** is one of the five pitfalls. This post is the empirical audit of that claim: it hands the trace-examination job to the machines and measures exactly how far they get (~80%) and precisely where they stop (everything that is not in the transcript). So the thesis is not new — the *evidence* is, and it is the first number this line has ever had for "how much of error analysis is automatable." It also revises the author's own 「Selecting The Right AI Evals Tool」, which compared the same three platforms on workflow DX and human-in-the-loop affordances: the new result is that **on detection quality the platform buys you nothing over a generic coding agent** — the differentiator collapses to workflow infrastructure, which sharpens rather than reverses that post's original advice (use the tool as a data store, keep the workflow yours). Read alongside [「Evals Are Broken, Use Them Anyway」](260606_Blog_Evals_Are_Broken_Use_Them_Anyway_Cline.md), it is the constructive twin: that post argued a flawed eval still has use, this one bounds *which part* of the eval-construction loop a machine may be handed.

- **prev** [A Field Guide to Rapidly Improving AI Products](250324_blog_hamel_field_guide_rapidly_improving_ai_products.md) · 250324 — same NurtureBoss dataset + criteria-drift concept; this measures the human error-analysis baseline that post merely assumed
- **prev** [The Revenge of the Data Scientist](260326_blog_hamel_revenge_of_data_scientist.md) · 260326 — empirical audit of its over-automation pitfall: ~80% recall ceiling, criteria origination not automatable from traces
- **next** [Stop Evaluating Models Like It's the 50s](260712_Blog_Stop_Evaluating_Models_Like_Its_The_50s_Psychometrics_IRT.md) · 260712 — complementary half a day later: IRT grades the criteria (items) a human already wrote, where this shows a machine cannot originate them
- **next** [How to evaluate LLMs before production](260825_Blog_How_To_Evaluate_LLMs_Before_Production.md) · 260825 — automated-eval reliability prior cited in the body
- **see also** [General Agent Evaluation](260226_General_Agent_Evaluation.md) · 260226
