# The Art of Loop Engineering

**Source** LangChain · 2026-06-16 · [original](https://www.langchain.com/blog/the-art-of-loop-engineering) · Sydney Runkle (LangChain)
**Difficulty** L2 · **Verdict** KEEP

## Summary

- Agent execution decomposes into four nested loops — agent, verification, event-driven, hill-climbing — with a named LangChain primitive attached to each level.
- The hill-climbing loop's return arrow reaches inward rather than back to the top: a pattern seen across production traces becomes an issue that rewrites the offending prompt or tool.
- The loops differ by time scale, and the argument is that value now compounds in the outer two — the ones the field has spent the least time building.

## Progression
A line in LangChain's lineage of seeing the agent harness as *layered loops*. This piece formalizes the harness's loop part into **four nested loops** and attaches a named primitive to each. The verification loop absorbs, as the second loop, the `RubricMiddleware` introduced in 「Introducing Rubrics: Build Agents that Evaluate and Correct Their Work」 verbatim, and the hill-climbing loop is the form that elevates the trace→insight analysis covered in [From Traces to Insights: Understanding Agent Behavior at Scale](../agent_evaluation/260120_blog_from_traces_to_insights_langchain.md) into a loop that *closes all the way to automatic config improvement*. The runtime version of self-correction was covered by 「How My Agents Self-Heal in Production (260403)」 — that was self-heal in which the agent recovers from failure *within a single run*, whereas this piece's hill-climbing is a meta-loop one level up that looks at *patterns across multiple runs* and changes the harness configuration itself. That is, a progression where the time scale rises from self-heal (runtime recovery) → hill-climbing (design improvement).

- **prev** [From Traces to Insights: Understanding Agent Behavior at Scale](../agent_evaluation/260120_blog_from_traces_to_insights_langchain.md) · 260120 — Elevates trace → insight analysis into a hill-climbing loop that closes through to automatic config improvement
