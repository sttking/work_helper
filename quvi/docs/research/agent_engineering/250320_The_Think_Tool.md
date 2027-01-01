# The 'think' tool: Enabling Claude to stop and think in complex tool use situations

**Source** Anthropic · 2025-03-20 · [original](https://www.anthropic.com/engineering/claude-think-tool) · Anthropic Engineering
**Difficulty** L3 · **Verdict** CORE

## Summary
- The `think` tool is a non-functional scratchpad Claude calls mid-task to digest tool results and re-check policy — distinct from extended thinking, which happens before the response begins.
- It pays off in policy-heavy, sequential tool chains: the τ-Bench airline domain improves 54% relative, while SWE-bench gains are small but statistically solid.
- Prompt optimization is what unlocks it in complex domains, whereas simple domains gain from the bare tool — so the tool and its guidance are one design decision, not two.

## Progression
Following [「Building Effective Agents」](241219_Building_Effective_Agents.md), which established Anthropic's five workflow patterns, the augmented LLM, and the ACI principle, this post narrows from pattern vocabulary to **one concrete, measurable tool primitive** — a non-functional `think` tool reported with its own τ-Bench and SWE-bench numbers — making it the starting point of the tool-design thread inside the AA-4 Anthropic agent-building line. Later, 「Writing effective tools for agents — with agents」 generalizes the one primitive into a repeatable authoring discipline (prototyping → evaluation → analysis → iteration), and [「Effective Harnesses for Long-Running Agents」](251126_Effective_Harnesses_For_Long_Running_Agents.md) develops the same mid-task self-check into the harness pattern for long-running agents. It is also the declared precursor to the CA(blog)-3 Claude Code utilization line, which begins at 「Claude Code Best Practices」 and carries the technique into practical use.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219 — AA-4: think tool narrows the 5-pattern/ACI foundation to one measurable tool primitive
- **next** [Effective Harnesses for Long-Running Agents](251126_Effective_Harnesses_For_Long_Running_Agents.md) · 251126 — AA-4/AA-1: mid-task self-check developed into the long-running harness pattern
