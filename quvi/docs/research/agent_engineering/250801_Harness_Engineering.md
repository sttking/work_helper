# Harness Engineering

**Source** OpenAI · 2025-08-01 · [original](https://openai.com/index/harness-engineering/) · Ryan Lopopolo (Member of Technical Staff, OpenAI)
**Difficulty** L3 · **Verdict** CORE
- **Title (full)**: Harness engineering: leveraging Codex in an agent-first world

## Summary
- Harness engineering makes the execution environment the deliverable: humans steer and agents execute, so designing context, constraints, and feedback loops replaces authoring code.
- A team shipped ~1M lines and ~1,500 PRs in five months with zero manually-written code, which they estimate at roughly a tenth of the hand-written timeline.
- The harness rests on three pillars — context engineering, mechanically enforced architectural constraints, and entropy management — and every agent failure is read as a missing harness piece.

## Progression
This post is the starting point of the AA-1 progression. It defines the concept of the agent execution environment (the harness) and systematizes how important the execution environment is for an agent to operate correctly. Subsequently, 「Doubling Down On DeepAgents」 proposes a pluggable harness, and [Effective Harnesses For Long Running Agents](251126_Effective_Harnesses_For_Long_Running_Agents.md) deepens long-running patterns.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **next** [Effective Harnesses for Long-Running Agents](251126_Effective_Harnesses_For_Long_Running_Agents.md) · 251126
- **next** [Inside Our In-House Data Agent](../nl2sql/251001_Inside_Our_In_House_Data_Agent.md) · 251001
- **next** [Scaling Managed Agents: Decoupling the brain from the hands](260204_blog_scaling_managed_agents_anthropic.md) · 260204
- **next** [Harness design for long-running application development](260324_blog_harness_design_long_running_apps_anthropic.md) · 260324
- **next** [Better Harness: A Recipe for Harness Hill-Climbing with Evals](260408_blog_better_harness_hill_climbing_evals.md) · 260408
- **next** [Adapting the Interface, Not the Model: Runtime Harness Adaptation for Deterministic LLM Agents](260521_Paper_Life_Harness_Runtime_Harness_Adaptation.md) · 260521
- **next** [From Token Streams to Agent Streams](260521_blog_langchain_token_streams_to_agent_streams.md) · 260521
- **next** [Recursive Language Models](../context_memory/260101_Recursive_Language_Models.md) · 260101
- **next** [Continual learning for AI agents](../context_memory/260405_blog_langchain_continual_learning_ai_agents.md) · 260405
- **next** [Your harness, your memory](../context_memory/260411_blog_langchain_your_harness_your_memory.md) · 260411
