# Evals Are Broken, Use Them Anyway

**Source** AI Engineer (Cline) · 2026-06-06 · [original](https://www.youtube.com/watch?v=QuuIywMG4s8) · Ara Khan (Cline) / AI Engineer conference
**Difficulty** L2 · **Verdict** CORE

## Summary
- Evals are neither the objective-metrics camp's ground truth nor the taste camp's illusion; the usable position is knowing what a given number can and cannot settle.
- Standard benchmarks have saturated, so Cline paid opt-in users for real coding data and built its own eval alongside Terminal-Bench, run on Harbor's isolated parallel VMs.
- Every run tests model, harness and problem quality at once — attribute failure traces with an agent, then hill-climb the per-model-family prompt gaps without overfitting the set.

## Progression
This talk brings the harness-vs-model confound down to *how a practitioner operates it*. The harness-vs-model separation directly embodies the Binding Constraint Thesis from 「Stop Comparing LLM Agents Without Disclosing the Harness」 (performance = f(model, harness), where the harness is the binding constraint) — Khan's observation that "Anthropic models work far better in Claude Code than in Cursor · Droid" is exactly that confound. On the operating-methodology side, ["Better Harness: A Recipe for Harness Hill-Climbing with Evals"](../agent_engineering/260408_blog_better_harness_hill_climbing_evals.md) (LangChain) established a 6-step recipe that train/test-splits the eval to prevent overfitting; this talk concretizes that hill-climbing with Cline's actual case (43% → improvement, CPU/memory/timeout/thinking tuning, 3-zone improvement taxonomy) and makes explicit the boundary "zone 3 = overfitting = cheating".

- **prev** [Building a better data agent benchmark](../nl2sql/260415_Blog_Building_A_Better_Data_Agent_Benchmark.md) · 260415
- **peer** [Better Harness: A Recipe for Harness Hill-Climbing with Evals](../agent_engineering/260408_blog_better_harness_hill_climbing_evals.md) · 260408 · [Do Automated Evals Work?](260711_Blog_Do_Automated_Evals_Work.md) · 260711
- **see also** [Stop Evaluating Models Like It's the 50s](260712_Blog_Stop_Evaluating_Models_Like_Its_The_50s_Psychometrics_IRT.md) · 260712 · [Chai Discovery's Bitter Lesson: Drug Design Is Another Scaling Problem](../foundations/260804_Blog_Chai_Discoverys_Bitter_Lesson_Drug_Design_Is_Another_Scaling_Problem.md) · 260804
