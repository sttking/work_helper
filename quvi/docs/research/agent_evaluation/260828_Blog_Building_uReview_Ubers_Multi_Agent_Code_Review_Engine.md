# Building uReview, Uber's Multi-Agent Code Review Engine — Will Bond & Ameya Ketkar, Uber

**Source** AI Engineer (Will Bond & Ameya Ketkar, Uber) · 2026-08-28 · [original](https://www.youtube.com/watch?v=EL123UNokkI) · Will Bond & Ameya Ketkar (Uber) — AI Engineer conference talk
**Difficulty** L3 · **Verdict** CORE
- **Source access**: auto-generated captions only; charts are described but not readable. ASR corrections applied: "Fabricator" → Phabricator, "U Review" → uReview, "Agentech" → agentic. The captions introduce the second speaker as "Amir" while the title gives Ameya Ketkar; the title spelling is used. All results are self-reported first-party figures.

## Summary

- Code review became the bottleneck: first-time-to-review went from about 3 hours in 2024 to 9 in 2026 as PR volume and size both grew.
- What made it work was measurement — cost alone left quality-to-cost scattered, so they added reply sentiment, addressal rate and agent trajectory.
- Humans leaving the loop removes the very feedback that tuned the system, so the argument is to expand the outer loop rather than kill it.

## Progression
This attaches to **AA-5** (agent observability) as its **production code-review instance**, and it is the closest thing the line has to a worked answer to [「Agent Observability Needs Feedback to Power Learning」](260505_blog_agent_observability_needs_feedback_langchain.md), which named the missing half — a trace says *what happened*, only feedback says *whether it was good*. uReview supplies a four-rung ladder for manufacturing that feedback in production, and the rungs are ordered by how much they cost to collect: cost → reply sentiment → addressal rate → agent trajectory. [「Agent Observability in Production」](260226_Agent_Observability_In_Production.md) argued that dev-environment testing cannot predict production; this is that argument with the instrument list attached.

On the code-review task it is the scale counterpart to 「Cursor's Bugbot at PlanetScale」 — a bought reviewer run in production versus a built one at ~25,000 comments a week — and it is the field complement to 「「Evaluating Code Review Agents with ReviewBench」」, which measures review agents offline where this measures them by what developers did next. The relationship to 「c-CRAB (260324)」 is the interesting one: c-CRAB's contribution was an *oracle construction* — score a critique by applying it and re-running the tests — and Uber, lacking that oracle in production, substitutes **downstream human action** as the grading signal instead.

It is also the deep-dive companion to 「Agentic SDLC at Uber — Uday Kiran Medisetty & Adam Huda」 (260821, not held in the archive), delivered in the immediately following slot and referring back to it from the stage: that talk covers the six shared chokepoints, this one opens the code-review chokepoint. Read together they are one organization's account, so treat the framing claims as a single source rather than two.

Register caveat: a first-party vendor-of-itself talk. Every number is Uber's own, the −60% cost / +70% accuracy figures are measured against their own naive first implementation rather than any external baseline, and no methodology is given for the accuracy claim.

- **prev** [You Don't Know What Your Agent Will Do Until It's in Production](260226_Agent_Observability_In_Production.md) · 260226 — AA-5 production-monitoring member; this supplies the four-rung ladder for manufacturing the feedback half
- **empirical_backup** [Agent observability needs feedback to power learning](260505_blog_agent_observability_needs_feedback_langchain.md) · 260505
