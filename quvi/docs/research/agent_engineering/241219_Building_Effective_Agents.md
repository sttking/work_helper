# Building effective agents

**Source** Anthropic · 2024-12-19 · [original](https://www.anthropic.com/engineering/building-effective-agents) · Erik Schluntz, Barry Zhang (Anthropic)
**Difficulty** L2 · **Verdict** STAR

## Summary
- Simple, composable patterns beat frameworks — the consistent finding across the dozens of teams Anthropic worked with.
- Workflows run predefined code paths; agents let the model direct its own process. Pick by whether the steps can be enumerated in advance.
- Start from a single LLM call and add complexity only when it demonstrably pays; tools deserve as much engineering investment as prompts.

## Progression
This post is the starting point of the AA-2 progression. It defines five workflow patterns: prompt chaining, routing, parallelization, orchestrator-workers, and evaluator-optimizer. Subsequently, [「Benchmarking Multi-Agent Architectures」](250616_blog_read_vs_write_multi_agent_split_debate.md) performs a quantitative comparison with tau-bench, [「Multi Agent Research System」](250616_blog_read_vs_write_multi_agent_split_debate.md) applies the orchestrator-worker pattern in practice, [「Choosing The Right Multi-Agent Architecture」](260114_Choosing_The_Right_Multi_Agent_Architecture.md) presents selection criteria for four patterns, and 「「Multi-Agent Workflows Often Fail」」 pins down the limits through failure analysis. It is also the starting point of the AA-4 progression, and the first article in the Anthropic Applied AI team's agent-building guide series.

- **next** [Evaluating Agents: Pattern-Specific Scorers](../agent_evaluation/250122_Evaluating_Agents_Pattern_Specific_Scorers.md) · 250122
- **next** [Building Multi-Agent Systems with Finite State Machines](250222_blog_multi_agent_systems_finite_state_machines.md) · 250222
- **next** [Actual LLM Agents Are Coming](../model_training/250311_Actual_LLM_Agents_Are_Coming.md) · 250311 — AA-3 opening builds on Building Effective Agents' workflow vocabulary, then rejects the workflow paradigm
- **next** [The Think Tool](250320_The_Think_Tool.md) · 250320 — AA-4: think tool narrows the 5-pattern/ACI foundation to one measurable tool primitive
- **next** [The Darwin Gödel Machine](250530_Darwin_Godel_Machine.md) · 250530
- **next** [CollabLLM: Teaching LLMs to Collaborate](../model_training/250715_CollabLLM_Teaching_LLMs_To_Collaborate.md) · 250715
- **next** [Harness Engineering](250801_Harness_Engineering.md) · 250801
- **next** [Introducing advanced tool use on the Claude Developer Platform](251124_blog_advanced_tool_use_anthropic.md) · 251124
- **next** [Effective Harnesses for Long-Running Agents](251126_Effective_Harnesses_For_Long_Running_Agents.md) · 251126
- **next** [We Removed 80% of Our Agent's Tools](251222_We_Removed_80_Percent_Of_Tools.md) · 251222
- **next** [Demystifying evals for AI agents](../agent_evaluation/260109_Demystifying_Evals_For_AI_Agents.md) · 260109
- **next** [Choosing the Right Multi-Agent Architecture](260114_Choosing_The_Right_Multi_Agent_Architecture.md) · 260114
- **next** [Scaling Managed Agents: Decoupling the brain from the hands](260204_blog_scaling_managed_agents_anthropic.md) · 260204
- **next** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301
- **next** [Human judgment in the agent improvement loop](../agent_evaluation/260409_blog_human_judgment_agent_improvement_loop.md) · 260409
- **next** [Multi-Agents: What's Actually Working](260422_blog_cognition_multi_agents_whats_actually_working.md) · 260422
- **next** [In-Context Prompting Obsoletes Agent Orchestration for Procedural Tasks](260430_In_Context_Prompting_Obsoletes_Agent_Orchestration_Procedural_Tasks.md) · 260430
- **next** [From Token Streams to Agent Streams](260521_blog_langchain_token_streams_to_agent_streams.md) · 260521
- **next** [Inside Our In-House Data Agent](../nl2sql/251001_Inside_Our_In_House_Data_Agent.md) · 251001
- **next** [Read vs Write: The Multi-Agent Split Debate (4-post arc, 2025-06)](250616_blog_read_vs_write_multi_agent_split_debate.md) · 250616 — carried from 250610
