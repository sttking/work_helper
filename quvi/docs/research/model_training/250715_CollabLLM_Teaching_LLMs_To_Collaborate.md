# CollabLLM: Teaching LLMs to Collaborate with Users

**Source** Microsoft Research · 2025-07-15 · [original](https://www.microsoft.com/en-us/research/blog/collabllm-teaching-llms-to-collaborate-with-users/) · Microsoft Research — Shirley Wu (Research Intern, Stanford), Michel Galley, Baolin Peng, Swadheen Shukla, Jianfeng Gao
**Difficulty** L4 · **Verdict** CORE
- **Award**: ICML 2025 Outstanding Paper

## Summary
- CollabLLM trains for multi-turn conversational success rather than single-turn response quality, so asking a clarifying question becomes a learned policy instead of a prompt rule.
- Multi-turn-aware Rewards score a response by its contribution to the whole conversation trajectory, judged by an LLM over simulated-user rollouts and optimized with PPO or DPO.
- A 201-user document co-creation study found better documents, better interactions, and less user time — evidence that the seemingly inefficient clarifying question pays for itself.

## Progression
On the RL-agent-training line opened by [Actual LLM Agents Are Coming (250311)](250311_Actual_LLM_Agents_Are_Coming.md) — which argued that a real agent is *trained* (GRPO + a verifier, draft-level RL) rather than engineered through prompts and workflows, and named the missing environment/verifier as the bottleneck — this post supplies the multi-turn objective that line lacked: Multi-turn-aware Rewards score a response by its contribution to the *whole* conversation trajectory instead of one draft, and the verifier is an LLM-as-judge over simulated-user rollouts, so "when to ask a clarifying question" becomes a learned PPO/DPO policy rather than a prompt rule. Where [Multi-Agent Research System (250613)](../agent_engineering/250616_blog_read_vs_write_multi_agent_split_debate.md) covered collaboration among agents, this post presents a method for learning collaboration patterns between an agent and a human user — it focuses on agent-user interaction design rather than inter-agent orchestration.

- **prev** [Building Effective Agents](../agent_engineering/241219_Building_Effective_Agents.md) · 241219
- **prev** [Actual LLM Agents Are Coming](250311_Actual_LLM_Agents_Are_Coming.md) · 250311 — AA-3 line: CollabLLM supplies the multi-turn trajectory reward the RL-agent-training outlook lacked
- **prev** [Read vs Write: The Multi-Agent Split Debate (4-post arc, 2025-06)](../agent_engineering/250616_blog_read_vs_write_multi_agent_split_debate.md) · 250616
