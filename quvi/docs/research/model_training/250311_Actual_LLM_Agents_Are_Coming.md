# Actual LLM Agents Are Coming

**Source** Vintage Data · 2025-03-11 · [original](https://vintagedata.org/blog/posts/designing-llm-agents) · Pierre-Carl Langlais (Vintage Data / Pleias)
**Difficulty** L3 · **Verdict** CORE

## Summary
- A real LLM agent is trained, not engineered: the piece recasts agent design from an architecture problem into a training problem and applies the Bitter Lesson directly to it.
- Workflows cannot plan, cannot remember past 5-10 minutes, and compound errors — limits of the paradigm itself rather than fixable design flaws.
- The recipe is GRPO plus a verifier over draft-level rollouts inside an emulated environment; the binding constraint is missing agentic data, hence the call to open-source verifiers and pipelines.

## Progression
If the five workflow patterns of [「Building Effective Agents」](../agent_engineering/241219_Building_Effective_Agents.md) established the basic vocabulary of agent design, this piece points out the fundamental limits of the workflow-based approach and argues for a shift to "true" agents grounded in RL training. That reframing makes it the **opening entry of the AA-3 RL-agent-training line**: what it sketches here only as an outlook — GRPO + verifier + a multi-phase SFT-RL pipeline — later members turn into running systems, [「Agent Lightning」](251211_Agent_Lightning_RL_Without_Code_Rewrites.md) delivering the same training loop as middleware requiring no code modification to the agent.

- **prev** [Building Effective Agents](../agent_engineering/241219_Building_Effective_Agents.md) · 241219 — AA-3 opening builds on Building Effective Agents' workflow vocabulary, then rejects the workflow paradigm
- **next** [Training as we know it might end](../foundations/260208_Training_As_We_Know_It_Will_End.md) · 260208
- **next** [Agent Lightning: RL Without Code Rewrites](251211_Agent_Lightning_RL_Without_Code_Rewrites.md) · 251211 — AA-3: RL middleware with no code rewrite realizes 250311's GRPO+verifier recipe
- **next** [Information Fidelity in Tool-Using LLM Agents: A Martingale Analysis of MCP](../agent_engineering/260210_Information_Fidelity_Tool_Using_LLM_Agents.md) · 260210
- **next** [Demystifying Reinforcement Learning for Long-Horizon Tool-Using Agents: A Comprehensive Recipe](260323_Demystifying_RL_Long_Horizon_Tool_Using_Agents.md) · 260323
- **next** [CollabLLM: Teaching LLMs to Collaborate](250715_CollabLLM_Teaching_LLMs_To_Collaborate.md) · 250715 — AA-3 line: CollabLLM supplies the multi-turn trajectory reward the RL-agent-training outlook lacked
