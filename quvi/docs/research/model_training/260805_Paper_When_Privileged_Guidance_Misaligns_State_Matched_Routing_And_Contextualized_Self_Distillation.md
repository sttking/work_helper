# When Privileged Guidance Misaligns: State-Matched Routing and Contextualized Self-Distillation for Multi-Turn Agents

**Source** arXiv preprint · 2026-08-05 · [original](https://arxiv.org/abs/2608.05219) · Junzhuo Liu, Weiwei Li, Jun Ling, Peng Wang (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** KEEP
- **Source access**: arXiv abstract page only; the state-matching predicate, the routing threshold, and the ablation tables are unverified.

## Abstract

"Privileged on-policy distillation provides dense supervision," but "the student's preceding actions continually change the execution state," so a teacher synchronized to a reference trajectory ends up scoring turns the student never reaches — guidance that is dense but misaligned. The paper (SMRC-SD) reframes this as a **state**-mismatch problem rather than a scheduling problem and fixes it with two mechanisms. **State-Matched Routing** decides "whether the student's current execution state matches a supported state along the reference trajectory," activating distillation only when it does and dropping incompatible turns. **Contextualized Self-Distillation** then, for matched states, "constructs state-conditioned teacher context from the successful trajectory," so the supervision is grounded in the situation the student is actually in. On ALFWorld and WebShop with Qwen3-1.7B: success **0.746 → 0.865** and **0.574 → 0.693**.

## Progression
- **prev** [Why Does Feedback-Augmented Self-Distillation Fail to Improve Retrieval-Interleaved Search Agents?](260720_Paper_Why_Does_Feedback_Augmented_Self_Distillation_Fail_Retrieval_Interleaved_Search_Agents.md) · 260720 — turns the diagnosed prompt/state drift into a positive routing mechanism
- **peer** [Scaling up Continual Learning — Ronak Malde, Trajectory](260812_Blog_Scaling_Up_Continual_Learning_Ronak_Malde_Trajectory.md) · 260812 · [Bringing Continual Learning into Enterprises — Samuel Denton, Applied Compute](260812_Blog_Bringing_Continual_Learning_Into_Enterprises_Samuel_Denton_Applied_Compute.md) · 260812
