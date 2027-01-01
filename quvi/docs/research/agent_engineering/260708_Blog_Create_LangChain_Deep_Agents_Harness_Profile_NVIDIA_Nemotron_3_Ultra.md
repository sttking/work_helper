# Create a LangChain Deep Agents Harness Profile for NVIDIA Nemotron 3 Ultra to Improve Performance

**Source** NVIDIA · 2026-07-08 · [original](https://developer.nvidia.com/blog/create-a-langchain-deep-agents-harness-profile-for-nvidia-nemotron-3-ultra-to-improve-performance/) · Sean Lopp, Matthew Penn, Sukrit Rao (NVIDIA)
**Difficulty** L3 · **Verdict** KEEP

## Summary
- NVIDIA closes the agentic-accuracy gap for the open Nemotron 3 Ultra by building a LangChain Deep Agents harness profile — behavior customization that never touches the weights.
- A profile exposes prompts, exclusions and additions against a model id; the worked example fixes a pagination failure with middleware that flags truncated reads as likely continuing.
- The novel contribution is the ralph loop: an agent-automated propose→verify→rollback→re-test cycle that discovers such profile changes itself, replacing the line's earlier manual trace reading.

## Progression
This post advances LangChain/NVIDIA's Deep Agents harness-engineering line by *automating* it. 「Tuning Deep Agents to Work Well with Different Models」 generalized the manual trace-driven loop (evaluate → read failure traces → make one targeted change → re-evaluate) into per-model harness *profiles* — this post is the concrete engineering counterpart that turns "profile" into a first-class registered extension point for one open model (Nemotron 3 Ultra) and shows the exact middleware/prompt levers. [「Continually improving our agent harness」](260430_blog_cursor_continually_improving_agent_harness.md) is the same trace-driven discipline from Cursor's production side. Where the earlier line had a human read traces and edit the harness, this post's ralph loop hands that loop to an agentic proposer with scoped write access and snapshot-based rollback — the step from manual tuning to a self-correcting optimization process.

- **peer** [Continually improving our agent harness](260430_blog_cursor_continually_improving_agent_harness.md) · 260430 · [Deep Agents v0.7](260729_Blog_Deep_Agents_v0_7.md) · 260729
