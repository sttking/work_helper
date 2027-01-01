# Recursive Language Models

**Source** Prime Intellect · 2026-01-01 · [original](https://www.primeintellect.ai/blog/rlm) · Prime Intellect (Sebastian) — post title in full: **"Recursive Language Models: the paradigm of 2026"**, filed under Research
**Difficulty** L3 · **Verdict** CORE
- **Source idea**: Alex Zhang's Recursive Language Model — blog, Oct 2025; paper `arXiv:2512.24601`

## Summary
- Prime Intellect adopts Alex Zhang's Recursive Language Model as "the simplest, most flexible method for context folding" and makes it a major focus of its own research.
- RLM answers context rot by letting the model manage its own context from a persistent Python REPL — delegating tool-heavy work to sub-LLMs and refining an `answer` variable instead of a text reply.
- Its claimed differentiator against the alternatives it surveys (Context-Folding, AgentFold, ACE) is that it never summarizes: summarization loses information, whereas delegation does not.

## Progression
As the next step in the progression where [Harness Engineering](../agent_engineering/250801_Harness_Engineering.md) established the concept of the agent execution environment and 「Doubling Down on DeepAgents」 presented pluggable extension, this piece extends the harness into long-context recursion. The main model keeps only minimal context, and sub-LLM delegation + a persistent Python REPL perform "context folding," evolving from context management within a single inference pass to an externalized context store + dynamic delegation architecture.

- **prev** [Effective Harnesses for Long-Running Agents](../agent_engineering/251126_Effective_Harnesses_For_Long_Running_Agents.md) · 251126
- **prev** [Recursive Language Models](251231_Recursive_Language_Models.md) · 251231 — The original paper → Prime Intellect's third-party reproduction and extension (INTELLECT-3, Oolong)
- **prev** [Harness Engineering](../agent_engineering/250801_Harness_Engineering.md) · 250801
- **next** [Continual Learning for Long-Running Agents: Agents That Keep Getting Better](260630_Blog_Continual_Learning_For_Long_Running_Agents_Prime_Intellect.md) · 260630 — companion RLM blog whose 'mismanaged genius hypothesis' the talk invokes by name (models are capable but self-orchestrate poorly)
- **next** [Choosing the Right Multi-Agent Architecture](../agent_engineering/260114_Choosing_The_Right_Multi_Agent_Architecture.md) · 260114
