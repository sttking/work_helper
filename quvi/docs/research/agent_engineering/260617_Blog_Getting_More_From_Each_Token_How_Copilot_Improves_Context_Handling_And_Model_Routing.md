# Getting more from each token: How Copilot improves context handling and model routing

**Source** GitHub · 2026-06-17 · [original](https://github.blog/ai-and-ml/github-copilot/getting-more-from-each-token-how-copilot-improves-context-handling-and-model-routing/) · Joe Binder (VP of Product, GitHub) — contributors Nhu Do, Aashna Garg
**Difficulty** L3 · **Verdict** KEEP

## Summary

- Copilot chases more value per token along two axes: narrowing context (prompt caching, on-demand tool search) and routing each request to the model that fits the task.
- Routing runs on HyDRA, a learned router reading task signals — reasoning depth, code complexity, debugging difficulty, tool-orchestration need — alongside live model health.
- The binding constraint is the cache, not the per-token price: a mid-conversation switch breaks the prefix and can cost more than routing saves, so Auto switches only at cache boundaries.

## Progression
This post extends GitHub's token-efficiency lineage into the *economics of model selection*. [Improving token efficiency in GitHub Agentic Workflows](260507_Blog_improving_token_efficiency_github_agentic_workflows.md) was the same GitHub team's path of **reducing the context input itself** via MCP tool pruning·Effective Tokens observation, and this piece's tool search (loading tool schemas only when needed) is its continuation. But this piece's new axis is *which model to send to* — where 「Why Model Neutrality Matters More Than Cloud Neutrality」 discussed multi-model routing as a *strategy* for avoiding vendor lock-in, HyDRA concretizes that routing as a **learned task-aware decision** and shows a quality-cost frontier with SWEBench numbers. And the insight that routing's binding constraint is the cache is exactly the same insight that [Session-Aware Agentic Routing: Continuity-Aware Model Selection for Long-Horizon LLM Agents](260602_Blog_Session_Aware_Agentic_Routing_Continuity_Aware_Model_Selection.md) formalized as the cost of switching models = preserving the prefix cache, but operated at the *product harness* layer rather than the serving layer. The mechanism of that cache economics itself rests on the strict-prefix reuse covered by [How Prompt Caching Works: Paged Attention and Automatic Prefix Caching](../context_memory/251130_How_Prompt_Caching_Works.md).

- **prev** [Improving token efficiency in GitHub Agentic Workflows](260507_Blog_improving_token_efficiency_github_agentic_workflows.md) · 260507 — The immediate predecessor in the progression
- **next** [Making Fable Cheaper Than Opus](260713_Blog_Making_Fable_Cheaper_Than_Opus.md) · 260713 — context handling and model routing as the cost lever; this locates cost in lead trajectory length instead
- **peer** [Session-Aware Agentic Routing: Continuity-Aware Model Selection for Long-Horizon LLM Agents](260602_Blog_Session_Aware_Agentic_Routing_Continuity_Aware_Model_Selection.md) · 260602
- **see also** [How Prompt Caching Works: Paged Attention and Automatic Prefix Caching](../context_memory/251130_How_Prompt_Caching_Works.md) · 251130 · [Continually improving our agent harness](260430_blog_cursor_continually_improving_agent_harness.md) · 260430
