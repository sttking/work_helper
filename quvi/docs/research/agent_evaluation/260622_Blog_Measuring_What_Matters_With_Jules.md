# Measuring What Matters with Jules

**Source** Google · 2026-06-22 · [original](https://developers.googleblog.com/measuring-what-matters-with-jules/) · Nghi Bui, Georgios Evangelopoulos, Zack Elliott (Google)
**Difficulty** L3 · **Verdict** CORE
- **Companion paper**: 「Agentic Coding Needs Proactivity, Not Just Autonomy (260507)」 — same authors, 6 weeks earlier. Not a summary of it: the paper is a position piece that *defines* proactivity (3-level taxonomy, IDQ/CGS/Learning Lift) and carries no benchmark; this post is the measurement side (production-derived ground truth, Hit@K, exploration budget). The two share no content

## Summary
- Google shifts how it measures its coding agent Jules from SWE-Bench-style bug-fix completion to insight policy: deciding what matters, what evidence supports it, and when to stay silent.
- Ground truth is auto-derived from production — 705 internal bugs across 1,178 changes, clustered into higher-level goals, with the codebase reverted to its state just before the human fix.
- Scored by LLM 1-5 rating and Hit@K under a capped exploration budget, raising investigation rounds from two to three moved Hit@5 from 33% to 57%.

## Progression
This post continues the eval progression on "*by what* should we measure an agent," but moves the measurement target from *task completion* to *insight/diagnosis*. [How We Build Evals for Deep Agents](260326_blog_langchain_how_we_build_evals_deep_agents.md) established how to *design* agent eval with ideal trajectory·efficiency metrics. This post advances that flow in two ways — first, it critiques SWE-Bench's "fixed bug-fix answer" paradigm and takes the proactive axis of *insight policy* (when to say what, when to stay silent) as the evaluation target. Second, it *auto-derives* the ground truth from production bug clusters + revert-to-pre-fix rather than human labels, bypassing the labeling bottleneck of the curated test sets the predecessors relied on.

- **prev** [How We Build Evals for Deep Agents](260326_blog_langchain_how_we_build_evals_deep_agents.md) · 260326 — agent eval design (trajectory/efficiency) predecessor
- **prev** [Human judgment in the agent improvement loop](260409_blog_human_judgment_agent_improvement_loop.md) · 260409
