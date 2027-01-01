# Training Composer for longer horizons

**Source** Cursor · 2026-03-17 · [original](https://cursor.com/blog/self-summarization) · Federico Cassano & Sasha Rush (Cursor)
**Difficulty** L4 · **Verdict** CORE

## Summary
- Cursor trains Composer to compact its own context: at a fixed token length the model summarizes its trajectory and resumes, making compaction a training target rather than an external prompt.
- The mechanism is cheaper than it sounds — the final task reward is applied to every token in the chain, so a summary is credited implicitly by whether the trajectory it enabled succeeded.
- Against a tuned prompted baseline it halves compaction errors and cuts summary tokens fivefold, demonstrated on a 170-turn Terminal-Bench 2.0 doom task.

## Progression
「Building Cursor Composer」 (251202) introduced Cursor's own MoE model and RL training pipeline, and "Scaling long-running autonomous coding" (260114; external — not in this collection) covered the multi-agent coordination pattern of long-running autonomous coding via the Planners & Workers pipeline. 「How we compare model quality in Cursor」 (260311) established a model-quality evaluation framework with CursorBench. This post pivots toward **the model itself learning context compaction**, solving the long-horizon problem through RL-based internalization rather than external scaffolding. Whereas Codex's prompted compaction ("Unrolling the Codex agent loop", 260123; external — not in this collection) and OPENDEV's adaptive compaction (「Building AI Coding Agents for the Terminal」, 260305) were external rule-based approaches, Cursor's self-summarization is fundamentally different in making compaction itself a training target.

- **peer** [Codex, Behind the Harness — Dominik Kundel, OpenAI](../agent_engineering/260810_Blog_Codex_Behind_The_Harness_Dominik_Kundel_OpenAI.md) · 260810
- **see also** [Memory Transfer Learning: How Memories are Transferred Across Domains in Coding Agents](260415_Memory_Transfer_Learning_Memories_Transferred_Across_Domains_Coding_Agents.md) · 260415
