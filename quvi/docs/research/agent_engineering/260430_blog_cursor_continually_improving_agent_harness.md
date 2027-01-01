# Continually improving our agent harness

**Source** Cursor · 2026-04-30 · [original](https://cursor.com/blog/continually-improving-our-agent-harness) · Stefan Heule & Jediah Katz (Cursor / Anysphere)
**Difficulty** L3 · **Verdict** CORE

## Summary

- Improving an agent harness is a matter of obsessively stacking small optimizations rather than finding breakthroughs — Cursor's account of the work since launching the harness in late 2024.
- What makes the stacking possible is measurement: an offline bench plus online Keep Rate, semantic satisfaction and A/B tests, atop an error taxonomy where an unknown error is by definition a bug.
- The harness is per-model, not universal: tool formats are matched to each model's training distribution, and the harness itself shrank as models got better at choosing their own context.

## Progression
This is an operational-practice piece in the Cursor harness line. Where 「Building Towards Self-Driving Codebases with Long-Running, Asynchronous Agents」(260412) and 「Building your own software factory — Eric Zakariasson」(260428)」 covered the vision of a self-driving codebase and user-side factory operation, this post is a builder's-eye report, on top of that, of how to actually improve a production harness week by week. Where 「Harness Engineering Keynote — AI Engineer(260416)」 and [「Architectural Design Decisions for AI Agent Harnesses」(260420)](260420_Architectural_Design_Decisions_AI_Agent_Harnesses.md) generalized harness design principles·architecture, this piece reveals Cursor's own measurement stack (CursorBench, Keep Rate, semantic satisfaction) and model-specific operational details. Together with [「Effective harnesses for long-running apps」](251126_Effective_Harnesses_For_Long_Running_Agents.md) (Anthropic Engineering), it is a key primary source that enables a cross-comparison of vendor perspectives.

- **prev** [Effective Harnesses for Long-Running Agents](251126_Effective_Harnesses_For_Long_Running_Agents.md) · 251126
- **prev** [Architectural Design Decisions in AI Agent Harnesses](260420_Architectural_Design_Decisions_AI_Agent_Harnesses.md) · 260420
- **peer** 260513 · [Create a LangChain Deep Agents Harness Profile for NVIDIA Nemotron 3 Ultra to Improve Performance](260708_Blog_Create_LangChain_Deep_Agents_Harness_Profile_NVIDIA_Nemotron_3_Ultra.md) · 260708
- **see also** [Retrospective Harness Optimization: Improving LLM Agents via Self-Preference over Trajectory Rollouts](260604_Paper_Retrospective_Harness_Optimization_Improving_LLM_Agents_Self_Preference_Trajectory_Rollouts.md) · 260604 · [Getting more from each token: How Copilot improves context handling and model routing](260617_Blog_Getting_More_From_Each_Token_How_Copilot_Improves_Context_Handling_And_Model_Routing.md) · 260617
