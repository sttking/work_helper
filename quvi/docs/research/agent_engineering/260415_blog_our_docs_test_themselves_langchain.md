# How We Made Our Docs Test Themselves

**Source** LangChain · 2026-04-15 · [original](https://www.langchain.com/blog/our-docs-test-themselves) · Naomi Pentrel (LangChain)
**Difficulty** L2 · **Verdict** CORE

## Summary
- LangChain solved the stale code sample problem by making its docs test themselves, combining the Deep Agents CLI, a SKILL.md, and GitHub Actions.
- A five-stage pipeline extracts inline code into standalone runnable files, tags them, lints and actually executes them, then re-injects them into the docs.
- The reusable asset is the skill file rather than the prompt: the user just asks to migrate a doc, and CI files a ticket whenever a sample breaks.

## Progression
This post sits on LangChain's docs-as-code agent progression line. On top of 「Doubling Down on DeepAgents」 emphasizing Deep Agents' pluggable backend, LangSmith CLI & Skills (260304) showed the result of raising a coding agent's understanding of external tools from 17%→92% with the progressive disclosure skill pattern, and this post is a dogfooding case applying that same SKILL.md pattern to **maintaining its own docs**. It also touches the dogfooding / CI/CD integration philosophy of [How We Build Evals for Deep Agents](../agent_evaluation/260326_blog_langchain_how_we_build_evals_deep_agents.md). It parallels Anthropic's Agent Skills trend, but LangChain is distinctive in writing a single skill deeply for the very narrow domain of docs verification.

- **prev** [How We Build Evals for Deep Agents](../agent_evaluation/260326_blog_langchain_how_we_build_evals_deep_agents.md) · 260326
