# Validating agentic behavior when "correct" isn't deterministic

**Source** GitHub Engineering · 2026-05-06 · [original](https://github.blog/ai-and-ml/generative-ai/validating-agentic-behavior-when-correct-isnt-deterministic/) · Gaurav Mittal, Reshabh Kumar Sharma (GitHub / Microsoft Code | AI)
**Difficulty** L4 · **Verdict** CORE

## Summary
- GitHub built a Trust Layer for validating agents whose correct behavior is multi-path, where environmental variation otherwise produces false negatives.
- A prefix tree acceptor compresses 2-10 successful traces into a state graph, and a three-tier semantic equivalence test merges states that only look different.
- Dominator analysis borrowed from compiler theory then keeps only the milestones that mathematically dominate completion, beating agent self-assessment with no spec or training.

## Progression
This post addresses the production engineering side of agent evaluation. Where [ReasoningBank: Enabling agents to learn from experience](../context_memory/260421_blog_google_reasoningbank_agents_learn_from_experience.md) covered agent **memory**-based self-improvement, this post is a formal methodological approach that brings compiler theory's dominator analysis to agent **behavior validation**. Where [Agent observability needs feedback to power learning](260505_blog_agent_observability_needs_feedback_langchain.md) was a conceptual framing of the trace + feedback combination, this post presents a specific implementation of that framing — a quantitative validation layer that compresses traces into a PTA and extracts essential milestones via dominator analysis.

- **prev** [Agent observability needs feedback to power learning](260505_blog_agent_observability_needs_feedback_langchain.md) · 260505
- **prev** [ReasoningBank: Enabling agents to learn from experience](../context_memory/260421_blog_google_reasoningbank_agents_learn_from_experience.md) · 260421
- **next** [Improving token efficiency in GitHub Agentic Workflows](../agent_engineering/260507_Blog_improving_token_efficiency_github_agentic_workflows.md) · 260507
- **peer** [How to evaluate LLMs before production](260825_Blog_How_To_Evaluate_LLMs_Before_Production.md) · 260825
