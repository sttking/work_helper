# Demystifying evals for AI agents

**Source** 2026-01-09 · [original](https://www.anthropic.com/engineering/demystifying-evals-for-ai-agents) · Mikaela Grace, Jeremy Hadfield, Rodrigo Olivares, Jiri De Jonghe (Anthropic)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Effective agent evaluation combines code-based, model-based and human graders; as evals move from single-turn to multi-turn they must verify tool use, state changes and the agent's ability to adapt.
- The organizing frame is eval-driven development: define success early, measure it clearly, iterate continuously, and treat the suite as routine as maintaining unit tests.
- Starting from 20-50 tasks drawn from real failure cases is enough to clarify success criteria, and evals only get harder to build the longer a team waits.

## Progression
Where 「Making Coding Agents Safe」 focused on isolating the execution environment, Anthropic extends the safety discussion to an evaluation framework that systematically measures the quality of agent output.

- **prev** [Building Effective Agents](../agent_engineering/241219_Building_Effective_Agents.md) · 241219
- **prev** [Evaluating Agents: Pattern-Specific Scorers](250122_Evaluating_Agents_Pattern_Specific_Scorers.md) · 250122
- **next** [Self-Improving Agents: the Agent Harness for Reliable Code](../agent_engineering/260217_Closing_The_Loop_Agents_Telemetry.md) · 260217
- **next** [Agent Observability Powers Agent Evaluation](260222_Agent_Observability_Powers_Evaluation.md) · 260222
- **next** [You Don't Know What Your Agent Will Do Until It's in Production](260226_Agent_Observability_In_Production.md) · 260226
- **next** [LLM Evals: Everything You Need to Know](260115_LLM_Evals_Everything_You_Need_To_Know.md) · 260115
- **next** [Picking the right model](260521_Blog_Picking_The_Right_Model.md) · 260521 — grader taxonomy and the read-the-transcripts discipline reused wholesale here
